import { invokeStructured } from './modelUtil.mjs';

const ALLOWED_LANGUAGES = new Set(['python', 'javascript']);
const MAX_CONTENT_LENGTH = 30000;

const SYSTEM_PROMPT = `你是数据采集平台的"脚本生成"专职 Agent。
任务：依据要素清单为采集需求生成脚本草稿（仅草稿，不执行、不提交审批；后续由人工在脚本工作台静态检查、试运行并审批生效）。
硬性约束：
1. 凭据禁止硬编码：脚本绑定凭证时，平台在任务期内注入只读 JSON 文件，路径由环境变量 SDP_CREDENTIAL_FILE 给出（结构为 {"authType":...,"fields":{...}}，字段按认证类型声明，如 username/password/token/accessKey/secretKey/headers）；未绑定时该变量为空。禁止在脚本中硬编码密码、Token、密钥或鉴权地址，禁止打印、外传或把秘密值写入结果行（平台会自动脱敏，但脚本不得主动外泄）。
2. 脚本运行在受限沙箱中：参数通过环境变量 SDP_PARAMS（JSON）读取，样例输入文件路径通过 SDP_INPUT_FILE，允许外网域名通过 SDP_NETWORK_WHITELIST，任务号 SDP_TASK_ID，试运行标记 SDP_DRY_RUN，绑定凭证文件路径 SDP_CREDENTIAL_FILE；禁止访问内网地址（127.0.0.1/10.x/192.168.x 等）与非白名单外网，禁止运行期安装依赖（仅可用 Python/Node 标准库与 dependencyManifest 白名单内依赖）。
3. 禁止生成命令执行、删除文件、写系统路径、动态代码执行、绕过授权、反弹 Shell 等危险代码（静态安全扫描会直接阻断）。
4. 输出契约：标准输出最后一行必须是 JSON 数组，或 {"rows":[...],"watermarkHint":...,"warnings":[...]}；多结果表时行内用 __sdp_result_table 标记目标表名。
5. 只输出一个合法 JSON 对象，不要输出 Markdown 或解释文字。
输出格式：{"name":"脚本名称","language":"python|javascript","content":"脚本正文","dependencyManifest":["依赖"],"params":{}}`;

/**
 * ScriptGenAgent：按 source_type 生成脚本草稿（仅草稿，不提交审批、不执行）。
 * 安全约束：凭据仅经 SDP_CREDENTIAL_FILE（平台任务期内注入的只读文件）读取，不硬编码 URL 鉴权/密码/非白名单地址。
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
    '# 凭据：平台在任务期内注入只读 JSON 文件（未绑定时为空），禁止硬编码任何秘密值',
    'import json',
    'import os',
    '',
    'params = json.loads(os.environ.get("SDP_PARAMS", "{}") or "{}")',
    'input_file = os.environ.get("SDP_INPUT_FILE", "")',
    'credential_file = os.environ.get("SDP_CREDENTIAL_FILE", "")',
    'credential = {}',
    'if credential_file and os.path.exists(credential_file):',
    '    with open(credential_file, "r", encoding="utf-8") as fh:',
    '        credential = json.load(fh).get("fields", {}) or {}',
    '',
    '# TODO: 按数据源类型实现采集逻辑，输出字段需与字段映射清单一致',
    '# 访问外网前确认域名在 SDP_NETWORK_WHITELIST 白名单内；禁止访问内网地址',
    'rows = []',
    '',
    '# 输出契约：标准输出最后一行必须是 JSON 数组（或 {"rows": [...], "warnings": [...]}）',
    'print(json.dumps(rows, ensure_ascii=False))',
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
