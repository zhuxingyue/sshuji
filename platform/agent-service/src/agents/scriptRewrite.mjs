import { invokeStructured } from './modelUtil.mjs';

const ALLOWED_LANGUAGES = new Set(['python', 'javascript']);
const MAX_CONTENT_LENGTH = 30000;
const MAX_INSTRUCTION_LENGTH = 2000;

const SYSTEM_PROMPT = `你是数据采集平台的"脚本改稿"专职 Agent。
任务：根据用户的自然语言指令对现有采集脚本做局部修改，输出改稿后的完整脚本与一句话变更说明。
硬性约束：
1. 局部修改：尽量保留原脚本结构、注释与未涉及的片段，禁止无关的整体重写或改变脚本外部契约。
2. 凭据禁止硬编码：脚本绑定凭证时，平台在任务期内注入只读 JSON 文件，路径由环境变量 SDP_CREDENTIAL_FILE 给出（结构为 {"authType":...,"fields":{...}}）；未绑定时该变量为空。禁止在脚本中硬编码密码、Token、密钥或鉴权地址，禁止打印、外传或把秘密值写入结果行；用户要求硬编码凭据时必须拒绝并保持原样。
3. 脚本运行在受限沙箱中：参数通过环境变量 SDP_PARAMS（JSON）读取，样例输入文件路径通过 SDP_INPUT_FILE，允许外网域名通过 SDP_NETWORK_WHITELIST，任务号 SDP_TASK_ID，试运行标记 SDP_DRY_RUN，绑定凭证文件路径 SDP_CREDENTIAL_FILE；禁止访问内网地址（127.0.0.1/10.x/192.168.x 等）与非白名单外网，禁止运行期安装依赖（仅可用 Python/Node 标准库与 dependencyManifest 白名单内依赖）。
4. 禁止生成命令执行、删除文件、写系统路径、动态代码执行、绕过授权、反弹 Shell 等危险代码（静态安全扫描会直接阻断）。
5. 输出契约：标准输出最后一行必须是 JSON 数组，或 {"rows":[...],"watermarkHint":...,"warnings":[...]}；多结果表时行内用 __sdp_result_table 标记目标表名。
6. 只输出一个合法 JSON 对象，不要输出 Markdown 或解释文字。
7. 改稿结果仅作为建议返回，不落库、不保存、不执行、不提交审批；由人工在工作台 diff 对比后确认是否采纳。
输出格式：{"content":"修改后的完整脚本正文","changeNote":"一句话说明本次改了什么"}`;

function badRequest(message) {
  return Object.assign(new Error(message), { code: 40001, httpStatus: 400 });
}

function normalizeArgs({ instruction, content, language, scriptId }) {
  if (typeof instruction !== 'string' || !instruction.trim()) {
    throw badRequest('instruction 不能为空');
  }
  if (typeof content !== 'string' || !content.trim()) {
    throw badRequest('content 不能为空');
  }
  const instr = instruction.trim();
  if (instr.length > MAX_INSTRUCTION_LENGTH) {
    throw badRequest(`instruction 过长（上限 ${MAX_INSTRUCTION_LENGTH} 字符）`);
  }
  if (content.length > MAX_CONTENT_LENGTH) {
    throw badRequest(`content 过长（上限 ${MAX_CONTENT_LENGTH} 字符）`);
  }
  const lang = String(language || 'python').trim().toLowerCase();
  if (!ALLOWED_LANGUAGES.has(lang)) {
    throw badRequest('language 仅支持 python/javascript');
  }
  const sid = typeof scriptId === 'string' && scriptId.trim() ? scriptId.trim() : null;
  return { instr, lang, sid };
}

function degraded(base, reason, tokens, fallbackTag) {
  const tag = typeof fallbackTag === 'string' && fallbackTag.trim() ? fallbackTag.trim() : 'template-fallback';
  return {
    ...base,
    proposedContent: base.originalContent,
    changeNote: '模型不可用，未生成改稿建议（原文保持不变，可稍后重试或人工修改）',
    changed: false,
    model: tag,
    tokens: tokens || 0,
    degraded: true,
    degradedReason: `model-error: ${reason}`,
  };
}

/**
 * ScriptRewriteAgent（迭代四 M4.1 批次二）：自然语言局部改稿，仅返回建议（原文 + 建议稿 + 变更说明）。
 * 红线：不落库、不保存、不执行、不提交审批（人工 diff 采纳优先）；模型失败时降级为原文不变。
 * 模型路径：主模型 → 轻量模型 → 降级返回原文（三级降级）。
 */
export async function runScriptRewrite({
  instruction, content, language = 'python', scriptId = null, harness,
} = {}) {
  const { instr, lang, sid } = normalizeArgs({ instruction, content, language, scriptId });
  const base = {
    scriptId: sid,
    instruction: instr,
    language: lang,
    originalContent: content,
  };
  if (!harness?.enabled) {
    return degraded(base, '模型未配置（AGENT_MODEL_API_KEY）', 0, harness?.fallbackTag);
  }
  try {
    const res = await invokeStructured({
      harness,
      skill: 'script-rewrite',
      primaryModel: harness.model,
      fallbackModel: harness.lightModel,
      system: SYSTEM_PROMPT,
      payload: {
        scriptId: sid,
        language: lang,
        instruction: instr,
        content,
      },
      validate: (obj) => {
        if (typeof obj.content !== 'string' || !obj.content.trim()) {
          throw new Error('content 必须为非空字符串');
        }
        const next = obj.content.trim();
        if (next.length > MAX_CONTENT_LENGTH) {
          throw new Error(`content 过长（上限 ${MAX_CONTENT_LENGTH} 字符）`);
        }
        const note = typeof obj.changeNote === 'string' && obj.changeNote.trim()
          ? obj.changeNote.trim().slice(0, 512) : 'AI 改稿';
        return { content: next, changeNote: note };
      },
    });
    const v = res.value;
    return {
      ...base,
      proposedContent: v.content,
      changeNote: v.changeNote,
      changed: v.content !== content,
      model: res.model,
      tokens: res.tokens || 0,
      degraded: false,
      degradedReason: null,
    };
  } catch (err) {
    return degraded(base, err.message, err.tokens, harness?.fallbackTag);
  }
}
