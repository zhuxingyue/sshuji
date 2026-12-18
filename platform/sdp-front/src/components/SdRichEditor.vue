<template>
  <div class="sd-rich-editor" :class="{ 'is-readonly': readonly }">
    <Toolbar
      v-if="!readonly"
      :editor="editorRef"
      :default-config="toolbarConfig"
      mode="default"
      class="editor-toolbar"
    />
    <Editor
      v-model="valueHtml"
      :default-config="editorConfig"
      :style="{ height: height ? height + 'px' : undefined, minHeight: minHeight + 'px' }"
      mode="default"
      class="editor-body"
      @on-created="handleCreated"
      @on-change="handleChange"
    />
  </div>
</template>

<script setup lang="ts">
import '@wangeditor/editor/dist/css/style.css'
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { Editor, Toolbar } from '@wangeditor/editor-for-vue'
import type { IDomEditor, IEditorConfig, IToolbarConfig } from '@wangeditor/editor'
import { http } from '@/utils/request'

const props = withDefaults(
  defineProps<{
    modelValue?: string
    placeholder?: string
    height?: number
    minHeight?: number
    readonly?: boolean
    /** 图片上传归属：新建需求传 draftKey，编辑传 demandId */
    imageScope?: { demandId?: string; draftKey?: string }
  }>(),
  {
    modelValue: '',
    placeholder: '请输入内容…',
    minHeight: 180,
    readonly: false,
    imageScope: () => ({})
  }
)

const emit = defineEmits<{ (e: 'update:modelValue', v: string): void }>()

const editorRef = shallowRef<IDomEditor>()
const valueHtml = ref(props.modelValue || '')

const toolbarConfig: Partial<IToolbarConfig> = {
  // 图片走本站上传接口（存 MinIO 并返回签名地址）；视频与表情暂不开放
  excludeKeys: ['group-video', 'fullScreen', 'emotion']
}

/** 图片上传：图片与需求绑定，正文只存签名的相对地址，环境切换不失效 */
async function uploadImage(file: File, insertFn: (url: string, alt: string, href: string) => void) {
  const data = new FormData()
  data.append('file', file)
  if (props.imageScope?.demandId) {
    data.append('demandId', props.imageScope.demandId)
  }
  if (props.imageScope?.draftKey) {
    data.append('draftKey', props.imageScope.draftKey)
  }
  const res = await http.post<any>('/demands/attachments/image', data)
  insertFn(res.url, res.fileName || '图片', '')
}

const editorConfig: Partial<IEditorConfig> = {
  placeholder: props.placeholder,
  readOnly: props.readonly,
  MENU_CONF: {
    uploadImage: {
      customUpload: uploadImage,
      maxFileSize: 5 * 1024 * 1024,
      maxNumberOfFiles: 10,
      allowedFileTypes: ['image/png', 'image/jpeg', 'image/gif', 'image/webp', 'image/bmp']
    }
  }
}

function handleCreated(editor: IDomEditor) {
  editorRef.value = editor
}

function handleChange(editor: IDomEditor) {
  emit('update:modelValue', editor.isEmpty() ? '' : editor.getHtml())
}

watch(
  () => props.modelValue,
  (val) => {
    const next = val || ''
    if (next !== valueHtml.value) {
      valueHtml.value = next
    }
  }
)

onBeforeUnmount(() => {
  editorRef.value?.destroy()
})
</script>

<style scoped>
.sd-rich-editor {
  width: 100%;
  border: 1px solid var(--el-border-color);
  border-radius: var(--el-border-radius-base);
  overflow: hidden;
  background: var(--el-bg-color);
  transition: border-color 0.2s;
}

.sd-rich-editor:focus-within {
  border-color: var(--el-color-primary);
}

.editor-toolbar {
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.editor-body {
  overflow-y: auto;
}

.sd-rich-editor.is-readonly {
  border: none;
}

.sd-rich-editor :deep(.w-e-text-container) {
  background: transparent;
}

.sd-rich-editor :deep(.w-e-text-placeholder) {
  font-style: normal;
  color: var(--el-text-color-placeholder);
}
</style>
