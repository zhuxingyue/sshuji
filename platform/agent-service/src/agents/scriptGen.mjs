import { invokeStructured } from './modelUtil.mjs';

const ALLOWED_LANGUAGES = new Set(['python', 'javascript']);
const MAX_CONTENT_LENGTH = 30000;

const SYSTEM_PROMPT = `你是数据采集平台的"脚本生成"专职 Agent。
任务：依据要素清单为采集需求生成脚本草稿（仅草稿，不执行、不提交审批）。
硬性约束：
1. 凭据只能通过 ctx.get("credential_ref") 占位获取，禁止在脚本中硬编码密码、Token、密钥或鉴权地址。
2. 禁止生成访问非白名单地址、绕过授权、命令执行、删除文件、反弹 Shell 等危险代码。
3. 只输出一个合法 JSON 对象，不要输出 Markdown 或解释文字。
输出格式：{"name":"脚本名称","language":"python|javascript","content":"脚本正文","dependencyManifest":["依赖"],"params":{}}`;

/**
 * ScriptGenAgent：按 source_type 生成脚本草稿（仅草稿，不提交审批、不执行）。
 * 安全约束：凭据只以 credential_ref 占位，不硬编码 URL 鉴权/密码/非白名单地址。
 * 模型失败时先切轻量模型，仍失败降级为确定性模板（三级降级）。
 */
export async function runScriptGen({ elements, harness }) {
  if (harness?.enabled) {
    try {
      const res = await invokeStructured({
        harness,
        skill: 'script-gen',
        primaryModel: harness.model,
        fallbackModel: harness.lightModel,
        system: SYSTEM_PROMPT,
        payload: {
          elements: {
            demandId: elements.demandId,
            demandName: elements.demandName,
            sourceId: elements.sourceId,
            sourceType: elements.sourceType,
            resultTableName: elements.resultTableName,
            fields: elements.fields,
            schemaFields: elements.schemaFields,
            mappings: elements.mappings,
          },
        },
        validate: (obj) => {
          const language = typeof obj.language === 'string' && obj.language.trim()
            ? obj.language.trim().toLowerCase() : 'python';
          if (!ALLOWED_LANGUAGES.has(language)) {
            throw new Error('language 仅支持 python/javascript');
          }
          if (typeof obj.content !== 'string' || !obj.content.trim()) {
            throw new Error('content 必须为非空字符串');
          }
          const content = obj.content.trim();
          if (content.length > MAX_CONTENT_LENGTH) {
            throw new Error(`content 过长（上限 ${MAX_CONTENT_LENGTH} 字符）`);
          }
          const dependencyManifest = Array.isArray(obj.dependencyManifest)
            ? obj.dependencyManifest.filter((x) => typeof x === 'string' && x.trim())
              .map((x) => x.trim()).slice(0, 20)
            : [];
          const params = obj.params && typeof obj.params === 'object' && !Array.isArray(obj.params)
            ? obj.params : {};
          const name = typeof obj.name === 'string' && obj.name.trim()
            ? obj.name.trim().slice(0, 128) : null;
          return { name, language, content, dependencyManifest, params };
        },
      });
      const v = res.value;
      return {
        demandId: elements.demandId,
        name: v.name || `${elements.demandName || elements.demandId} 采集脚本`,
        language: v.language,
        content: v.content,
        dependencyManifest: v.dependencyManifest,
        params: {
          ...v.params,
          demandId: elements.demandId,
          sourceId: elements.sourceId,
          sourceType: elements.sourceType,
        },
        generatedBy: res.model,
        model: res.model,
        tokens: res.tokens,
        degraded: false,
      };
    } catch (err) {
      const fallback = buildTemplate(elements, harness.fallbackTag);
      return {
        ...fallback,
        tokens: err.tokens || 0,
        degraded: true,
        degradeReason: `model-error: ${err.message}`,
      };
    }
  }
  return buildTemplate(elements, harness?.fallbackTag);
}

function buildTemplate(elements, fallbackTag = 'template-fallback') {
  const demandName = elements.demandName || elements.demandId;
  const fieldLines = elements.fields?.length > 0 ? elements.fields.join(', ') : '（待补充字段映射）';
  const content = [
    '# 由 Agent 模板降级生成（模型不可用时的占位模板，需人工确认与调试后使用）',
    `# 需求: ${demandName} (${elements.demandId})`,
    `# 数据源类型: ${elements.sourceType || 'UNKNOWN'}，目标结果表: ${elements.resultTableName || 'UNKNOWN'}`,
    `# 目标字段: ${fieldLines}`,
    '# 凭据通过 credential_ref 注入，禁止在脚本中硬编码密码、Token 或鉴权地址',
    '',
    'def collect(ctx):',
    '    credential_ref = ctx.get("credential_ref") or "credential_ref"',
    '    # TODO: 按数据源类型实现采集逻辑，输出字段需与字段映射清单一致',
    '    rows = []',
    '    return {"credential_ref": credential_ref, "rows": rows}',
    '',
  ].join('\n');

  return {
    demandId: elements.demandId,
    name: `${demandName} 采集脚本`,
    language: 'python',
    content,
    dependencyManifest: [],
    params: {
      demandId: elements.demandId,
      sourceId: elements.sourceId,
      sourceType: elements.sourceType,
    },
    generatedBy: fallbackTag,
    model: fallbackTag,
    tokens: 0,
    degraded: true,
    degradeReason: fallbackTag,
  };
}
