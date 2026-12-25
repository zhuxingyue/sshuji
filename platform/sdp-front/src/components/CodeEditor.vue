<template>
  <div class="code-editor" :style="{ height }">
    <div v-if="loadError" class="editor-fallback">
      <el-alert type="warning" :closable="false" :title="`编辑器加载失败：${loadError}`" />
      <textarea
        class="fallback-textarea mono"
        :value="modelValue"
        :readonly="readonly"
        spellcheck="false"
        @input="onFallbackInput"
      />
    </div>
    <div v-show="!loadError" ref="containerRef" class="editor-container" />
  </div>
</template>

<script setup lang="ts">
/**
 * Monaco 代码编辑器（按需加载）：仅在脚本工作台挂载时异步载入，
 * 只引入 editor.api + editor.all + basic-languages（python/javascript），无需语言服务 worker。
 */
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'

type MonacoModule = typeof import('monaco-editor')
type EditorInstance = import('monaco-editor').editor.IStandaloneCodeEditor

const props = withDefaults(
  defineProps<{
    modelValue: string
    language?: string
    readonly?: boolean
    height?: string
  }>(),
  { language: 'python', readonly: false, height: '480px' }
)

const emit = defineEmits<{ (e: 'update:modelValue', value: string): void }>()

const containerRef = ref<HTMLElement | null>(null)
const loadError = ref('')
let editor: EditorInstance | null = null
let monacoRef: MonacoModule | null = null
let disposed = false
let applyingExternal = false

let monacoPromise: Promise<MonacoModule> | null = null

async function loadMonaco(): Promise<MonacoModule> {
  if (!monacoPromise) {
    monacoPromise = (async () => {
      const [monacoModule, workerModule] = await Promise.all([
        (async () => {
          const api = await import('monaco-editor/esm/vs/editor/editor.api')
          await import('monaco-editor/esm/vs/editor/editor.all.js')
          await import('monaco-editor/esm/vs/basic-languages/python/python.contribution.js')
          await import('monaco-editor/esm/vs/basic-languages/javascript/javascript.contribution.js')
          return api as unknown as MonacoModule
        })(),
        import('monaco-editor/esm/vs/editor/editor.worker?worker')
      ])
      const EditorWorker = workerModule.default
      ;(self as any).MonacoEnvironment = {
        getWorker: () => new EditorWorker()
      }
      return monacoModule
    })()
  }
  return monacoPromise
}

function createEditor(monaco: MonacoModule) {
  if (!containerRef.value || editor) return
  editor = monaco.editor.create(containerRef.value, {
    value: props.modelValue || '',
    language: props.language,
    theme: 'vs',
    readOnly: props.readonly,
    automaticLayout: true,
    fontSize: 13,
    lineHeight: 21,
    tabSize: 4,
    minimap: { enabled: false },
    scrollBeyondLastLine: false,
    renderLineHighlight: 'all',
    fixedOverflowWidgets: true,
    padding: { top: 10, bottom: 10 },
    scrollbar: { verticalScrollbarSize: 8, horizontalScrollbarSize: 8 },
    wordWrap: 'on'
  })
  editor.onDidChangeModelContent(() => {
    if (applyingExternal || !editor) return
    const value = editor.getValue()
    if (value !== props.modelValue) emit('update:modelValue', value)
  })
  monaco.editor.setTheme('vs')
}

function onFallbackInput(e: Event) {
  emit('update:modelValue', (e.target as HTMLTextAreaElement).value)
}

function revealLine(line?: number, col?: number) {
  if (!editor || !line || line < 1) return
  const position = { lineNumber: Math.max(1, line), column: Math.max(1, col || 1) }
  editor.setPosition(position)
  editor.revealPositionInCenter(position)
  editor.focus()
}

function focus() {
  editor?.focus()
}

defineExpose({ revealLine, focus })

watch(
  () => props.modelValue,
  (value) => {
    if (!editor) return
    const next = value ?? ''
    if (editor.getValue() !== next) {
      applyingExternal = true
      editor.setValue(next)
      applyingExternal = false
    }
  }
)

watch(
  () => props.language,
  (lang) => {
    if (!editor || !monacoRef) return
    const model = editor.getModel()
    if (model) monacoRef.editor.setModelLanguage(model, lang)
  }
)

watch(
  () => props.readonly,
  (ro) => {
    editor?.updateOptions({ readOnly: !!ro })
  }
)

onMounted(async () => {
  try {
    const monaco = await loadMonaco()
    if (disposed) return
    monacoRef = monaco
    createEditor(monaco)
  } catch (e: any) {
    loadError.value = e?.message || '未知错误'
  }
})

onBeforeUnmount(() => {
  disposed = true
  editor?.dispose()
  editor = null
})
</script>

<style scoped>
.code-editor {
  position: relative;
  width: 100%;
  min-height: 200px;
  border-radius: 10px;
  overflow: hidden;
  border: 1px solid var(--sdp-border);
  background: #fff;
}
.editor-container {
  width: 100%;
  height: 100%;
}
.editor-fallback {
  height: 100%;
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 10px;
  box-sizing: border-box;
}
.fallback-textarea {
  flex: 1;
  width: 100%;
  resize: none;
  border: 1px solid var(--sdp-border);
  border-radius: 8px;
  padding: 8px;
  font-size: 13px;
  line-height: 1.6;
  outline: none;
}
</style>
