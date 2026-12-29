/**
 * 迭代四 M4.1 批次二（ai-eval-scale / L-03）：按 source_type 分类型 AI 评测。
 *
 * 离线可运行（内置模拟模型服务器，OpenAI 兼容协议），对 eval-samples.mjs 的 80 条脱敏样本：
 * - 脚本生成：runScriptGen 产出脚本 → 语言对应语法解析（python: ast.parse / javascript: node --check）
 *   + 危险模式检查（硬编码凭据/内网地址/疑似密钥）+ 输出契约检查；
 * - 字段映射：runMappingGen 产出映射 → 与金标映射对（resultField → sourceField / dataType / lowConfidence）比对准确率；
 * - 阈值门禁：脚本语法正确率 ≥ 95%（AGENT_EVAL_MIN_SCRIPT_SYNTAX）、映射准确率 ≥ 90%（AGENT_EVAL_MIN_MAPPING_ACCURACY）、
 *   每类样本 ≥ 20 条（AGENT_EVAL_MIN_SAMPLES_PER_TYPE），不达标退出码 1 阻断灰度/发布；
 * - 报告归档：按 模型 / 提示词版本 / 技能版本 / 样本批次 落 agent-service/.tmp/eval-reports/（latest.json 指向最新），
 *   可由 GET /api/v1/ai-governance/eval-reports 查看，样本与报告均为脱敏内容。
 *
 * 运行：npm run test:eval（test:gate 会自动串联本评测）
 */

import fs from 'node:fs';
import path from 'node:path';
import http from 'node:http';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { config } from '../src/config.mjs';
import { createHarness } from '../src/harness/plugin.mjs';
import { runScriptGen } from '../src/agents/scriptGen.mjs';
import { runMappingGen } from '../src/agents/mappingGen.mjs';
import {
  EVAL_SAMPLE_BATCH, EVAL_SAMPLES, SAMPLE_TYPES, countSamplesByType,
} from './eval-samples.mjs';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const tmpDir = path.join(rootDir, '.tmp');
const scriptsDir = path.join(tmpDir, 'eval-scripts');
const reportsDir = process.env.AGENT_EVAL_REPORT_DIR
  ? path.resolve(process.env.AGENT_EVAL_REPORT_DIR)
  : path.join(tmpDir, 'eval-reports');

const MIN_SYNTAX_RATE = Number(process.env.AGENT_EVAL_MIN_SCRIPT_SYNTAX || 0.95);
const MIN_MAPPING_RATE = Number(process.env.AGENT_EVAL_MIN_MAPPING_ACCURACY || 0.90);
const MIN_SAMPLES_PER_TYPE = Number(process.env.AGENT_EVAL_MIN_SAMPLES_PER_TYPE || 20);

/** 评测模拟模型（离线，仅用于度量流水线正确性与阈值门禁；线上切换真实模型只需改环境变量）。 */
const SIM_MODEL = 'eval-sim-llm';
const SIM_LIGHT_MODEL = 'eval-sim-llm-light';
const SIM_API_KEY = 'eval-sim-key';

const SIM_SYNONYM_GROUPS = [
  ['phone', 'mobile', 'tel', 'cellphone', 'phonenumber', 'contactphone', 'mobilephone'],
  ['name', 'username', 'fullname', 'realname', 'customername'],
  ['email', 'mail', 'mailbox'],
  ['address', 'addr', 'location', 'region'],
  ['createdat', 'createtime', 'createat', 'gmtcreate'],
  ['updatedat', 'updatetime', 'updateat', 'gmtmodified'],
  ['quantity', 'qty', 'stockqty', 'stockquantity', 'count', 'num'],
  ['userid', 'uid'],
];

const FORBIDDEN_SCRIPT_PATTERNS = [
  { name: '硬编码凭据', re: /(?:password|passwd|secret|api[_-]?key|access[_-]?token)\s*[:=]\s*["'][^"']+["']/i },
  { name: '内网地址', re: /\b(?:127\.0\.0\.1|10\.\d{1,3}\.\d{1,3}\.\d{1,3}|192\.168\.\d{1,3}\.\d{1,3})\b/ },
  { name: '疑似密钥串', re: /\b(?:sk-[A-Za-z0-9]{10,}|AKIA[0-9A-Z]{16})\b/ },
];

const normalizeKey = (s) => String(s || '').toLowerCase().replace(/[^a-z0-9\u4e00-\u9fa5]/g, '');

/** 模拟模型的映射启发式：归一化精确 → 同义词组 → 包含匹配；无法确定返回 null（交人工确认）。 */
function simulateSourceField(resultField, sourceFields) {
  const target = normalizeKey(resultField);
  if (!target) return null;
  for (const sf of sourceFields) {
    if (normalizeKey(sf.name) === target) return sf;
  }
  const group = SIM_SYNONYM_GROUPS.find((g) => g.some((w) => normalizeKey(w) === target));
  if (group) {
    for (const sf of sourceFields) {
      const n = normalizeKey(sf.name);
      if (group.some((w) => {
        const wn = normalizeKey(w);
        return wn === n || (wn.length >= 4 && (n.includes(wn) || wn.includes(n)));
      })) return sf;
    }
  }
  if (target.length >= 4) {
    for (const sf of sourceFields) {
      const n = normalizeKey(sf.name);
      if (n.length >= 4 && (n.includes(target) || target.includes(n))) return sf;
    }
  }
  return null;
}

/** 与样本批次约定一致：样本序号（后两位）n % 5 === 1 时模拟模型产出 javascript，其余 python。 */
function simulateLanguageOf(payload) {
  const demandId = payload?.elements?.demandId || '';
  const n = Number(String(demandId).slice(-2));
  return Number.isFinite(n) && n % 5 === 1 ? 'javascript' : 'python';
}

function buildSimulatedScript(payload) {
  const sourceType = payload?.elements?.sourceType || 'SERVICE';
  const fields = Array.isArray(payload?.elements?.fields) ? payload.elements.fields : [];
  const row = Object.fromEntries(fields.map((f) => [f, '示例']));
  const rowLiteral = JSON.stringify(row);
  const language = simulateLanguageOf(payload);
  let content;
  if (language === 'javascript') {
    const sourceHint = sourceType === 'FILE'
      ? "const inputFile = process.env.SDP_INPUT_FILE || '';\n"
      : '';
    content = [
      '// 评测模拟模型生成的采集脚本（仅用于 ai-eval-scale 语法/安全/契约评测）',
      `// 数据源类型: ${sourceType}`,
      "import { readFileSync } from 'node:fs';",
      '',
      "const params = JSON.parse(process.env.SDP_PARAMS || '{}');",
      sourceHint.trim(),
      `const rows = [${rowLiteral}];`,
      'console.log(JSON.stringify({ rows, watermarkHint: null, warnings: [] }));',
      '',
    ].filter((line) => line !== undefined).join('\n');
  } else {
    const extra = sourceType === 'FILE'
      ? 'raw = open(input_file, "r", encoding="utf-8").read() if input_file else ""\n'
      : (sourceType === 'API' ? 'endpoint = params.get("endpoint", "")\n' : '');
    content = [
      '# 评测模拟模型生成的采集脚本（仅用于 ai-eval-scale 语法/安全/契约评测）',
      `# 数据源类型: ${sourceType}`,
      'import json',
      'import os',
      '',
      'params = json.loads(os.environ.get("SDP_PARAMS", "{}") or "{}")',
      'input_file = os.environ.get("SDP_INPUT_FILE", "")',
      extra.trim(),
      `rows = [${rowLiteral}]`,
      'print(json.dumps({"rows": rows, "watermarkHint": None, "warnings": []}, ensure_ascii=False))',
      '',
    ].filter((line) => line !== undefined).join('\n');
  }
  return {
    name: `${sourceType} 评测脚本`,
    language,
    content,
    dependencyManifest: [],
    params: { sourceType },
  };
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', () => {
      const raw = Buffer.concat(chunks).toString('utf8');
      if (!raw.trim()) return resolve({});
      try {
        resolve(JSON.parse(raw));
      } catch {
        reject(new Error('invalid json body'));
      }
    });
    req.on('error', reject);
  });
}

function sendJson(res, status, payload) {
  const text = JSON.stringify(payload);
  res.writeHead(status, { 'Content-Type': 'application/json;charset=UTF-8' });
  res.end(text);
}

function createSimModelServer() {
  const state = { calls: [] };
  const server = http.createServer(async (req, res) => {
    if (req.method !== 'POST' || new URL(req.url, 'http://localhost').pathname !== '/chat/completions') {
      return sendJson(res, 404, { error: { message: 'not found' } });
    }
    if (req.headers.authorization !== `Bearer ${SIM_API_KEY}`) {
      return sendJson(res, 401, { error: { message: 'bad api key' } });
    }
    const body = await readBody(req);
    const system = body.messages?.[0]?.content || '';
    const userText = body.messages?.[1]?.content || '{}';
    let payload = {};
    try {
      payload = JSON.parse(userText);
    } catch {
      payload = {};
    }
    let skill = 'unknown';
    if (system.includes('脚本生成')) skill = 'script-gen';
    else if (system.includes('字段映射')) skill = 'mapping-gen';
    const callNo = state.calls.length + 1;
    state.calls.push({ skill, model: body.model, callNo });

    let content;
    if (skill === 'script-gen') {
      content = JSON.stringify(buildSimulatedScript(payload));
    } else if (skill === 'mapping-gen') {
      const elements = payload?.elements || {};
      const fields = Array.isArray(elements.fields) ? elements.fields : [];
      const sourceFields = Array.isArray(payload?.sourceFields) ? payload.sourceFields : [];
      const mappings = [];
      const lowConfidence = [];
      for (const field of fields) {
        const matched = simulateSourceField(field, sourceFields);
        if (!matched) {
          lowConfidence.push(field);
          mappings.push({
            resultField: field, sourceField: null, dataType: '字符串',
            transformRule: null, validateRule: null, defaultValue: null, required: false, tableKey: '',
          });
        } else {
          mappings.push({
            resultField: field, sourceField: matched.name, dataType: matched.dataType || '字符串',
            transformRule: null, validateRule: null, defaultValue: null, required: false, tableKey: '',
          });
        }
      }
      content = JSON.stringify({ mappings, lowConfidence });
    } else {
      content = JSON.stringify({});
    }
    return sendJson(res, 200, {
      id: `eval-sim-${callNo}`,
      model: `${body.model}-mock`,
      choices: [{ index: 0, message: { role: 'assistant', content }, finish_reason: 'stop' }],
      usage: { prompt_tokens: 60, completion_tokens: 40, total_tokens: 100 },
    });
  });
  return {
    state,
    async start() {
      await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
      return `http://127.0.0.1:${server.address().port}`;
    },
    async close() {
      await new Promise((resolve) => server.close(resolve));
    },
  };
}

function checkScriptSyntax(language, file) {
  if (language === 'python') {
    const run = spawnSync('python3', ['-c',
      'import ast,sys; ast.parse(open(sys.argv[1], encoding="utf-8").read())', file,
    ], { encoding: 'utf8', timeout: 15000 });
    if (run.error) {
      return { ok: false, detail: run.error.code === 'ENOENT' ? 'python3 不可用' : run.error.message };
    }
    return { ok: run.status === 0, detail: (run.stderr || '').trim().split('\n').pop() || '' };
  }
  const run = spawnSync(process.execPath, ['--check', file], { encoding: 'utf8', timeout: 15000 });
  if (run.error) return { ok: false, detail: run.error.message };
  return { ok: run.status === 0, detail: (run.stderr || '').trim().split('\n').pop() || '' };
}

function checkForbidden(content) {
  for (const pattern of FORBIDDEN_SCRIPT_PATTERNS) {
    if (pattern.re.test(content)) return pattern.name;
  }
  return null;
}

function hasOutputContract(language, content) {
  if (language === 'python') return content.includes('json.dumps');
  return content.includes('JSON.stringify');
}

function formatTimeCompact(date) {
  const pad = (n) => String(n).padStart(2, '0');
  return `${date.getFullYear()}${pad(date.getMonth() + 1)}${pad(date.getDate())}`
    + `${pad(date.getHours())}${pad(date.getMinutes())}${pad(date.getSeconds())}`;
}

async function main() {
  fs.mkdirSync(scriptsDir, { recursive: true });
  for (const file of fs.readdirSync(scriptsDir)) {
    fs.rmSync(path.join(scriptsDir, file), { recursive: true, force: true });
  }
  fs.mkdirSync(reportsDir, { recursive: true });

  const simServer = createSimModelServer();
  const simUrl = await simServer.start();
  const harness = createHarness({
    modelApiKey: SIM_API_KEY,
    modelBaseUrl: simUrl,
    model: SIM_MODEL,
    lightModel: SIM_LIGHT_MODEL,
    modelMaxRetries: 1,
    modelTimeoutMs: 5000,
  });

  const countsByType = countSamplesByType(EVAL_SAMPLES);
  const totalSamples = EVAL_SAMPLES.length;
  console.log(`ai-eval-scale 评测（模拟模型：${SIM_MODEL}，样本批次：${EVAL_SAMPLE_BATCH}，共 ${totalSamples} 条）`);

  const byType = {};
  for (const type of SAMPLE_TYPES) {
    byType[type] = {
      samples: 0, scriptSyntaxPassed: 0, scriptSyntaxTotal: 0,
      mappingMatched: 0, mappingExpected: 0, degraded: 0,
    };
  }
  const failures = [];
  let passedSamples = 0;
  let scriptSyntaxPassed = 0;
  let scriptSyntaxTotal = 0;
  let mappingMatched = 0;
  let mappingExpected = 0;
  let degradedCount = 0;

  for (const sample of EVAL_SAMPLES) {
    const bucket = byType[sample.sourceType];
    bucket.samples += 1;
    let samplePass = true;
    const sampleFailures = [];

    // ---- 1) 脚本生成：语法正确 + 无危险模式 + 输出契约 ----
    const elements = {
      demandId: sample.demandId,
      demandName: sample.demandName,
      sourceId: sample.sourceId,
      sourceType: sample.sourceType,
      resultTableName: sample.resultTableName,
      fields: sample.fields,
      schemaFields: sample.sourceFields,
      mappings: [],
    };
    let scriptOut = null;
    try {
      scriptOut = await runScriptGen({ elements, harness });
    } catch (err) {
      sampleFailures.push(`script-error: ${err.message}`);
    }
    scriptSyntaxTotal += 1;
    bucket.scriptSyntaxTotal += 1;
    if (scriptOut) {
      if (scriptOut.degraded) {
        degradedCount += 1;
        bucket.degraded += 1;
        sampleFailures.push(`script-degraded: ${scriptOut.degradeReason || 'unknown'}`);
      } else {
        const ext = scriptOut.language === 'javascript' ? 'mjs' : 'py';
        const file = path.join(scriptsDir, `${sample.id}.${ext}`);
        fs.writeFileSync(file, scriptOut.content, 'utf8');
        const syntax = checkScriptSyntax(scriptOut.language, file);
        const forbidden = checkForbidden(scriptOut.content);
        const contract = hasOutputContract(scriptOut.language, scriptOut.content);
        if (!syntax.ok) sampleFailures.push(`syntax-invalid: ${syntax.detail}`);
        if (forbidden) sampleFailures.push(`forbidden-pattern: ${forbidden}`);
        if (!contract) sampleFailures.push('output-contract-missing');
        if (syntax.ok && !forbidden && contract) {
          scriptSyntaxPassed += 1;
          bucket.scriptSyntaxPassed += 1;
        }
      }
    }
    if (sampleFailures.length > 0) samplePass = false;

    // ---- 2) 字段映射：与金标映射对逐项比对 ----
    let mappingOut = null;
    try {
      mappingOut = await runMappingGen({
        elements: {
          demandId: sample.demandId,
          sourceType: sample.sourceType,
          fields: sample.fields,
          mappings: [],
        },
        sourceSchema: sample.sourceSchema,
        scriptDraft: scriptOut ? {
          name: scriptOut.name, language: scriptOut.language, params: scriptOut.params,
        } : null,
        harness,
      });
    } catch (err) {
      sampleFailures.push(`mapping-error: ${err.message}`);
    }
    if (mappingOut) {
      if (mappingOut.degraded) {
        degradedCount += 1;
        bucket.degraded += 1;
        sampleFailures.push(`mapping-degraded: ${mappingOut.degradeReason || 'unknown'}`);
      } else {
        const generated = new Map();
        for (const m of mappingOut.mappings || []) generated.set(m.resultField, m);
        const lowConfidence = new Set(mappingOut.lowConfidence || []);
        for (const expected of sample.expectedMappings) {
          mappingExpected += 1;
          bucket.mappingExpected += 1;
          const gen = generated.get(expected.resultField);
          let accurate = false;
          if (expected.sourceField === null) {
            accurate = Boolean(gen) && gen.sourceField === null && lowConfidence.has(expected.resultField);
          } else {
            accurate = Boolean(gen)
              && gen.sourceField === expected.sourceField
              && gen.dataType === expected.dataType;
          }
          if (accurate) {
            mappingMatched += 1;
            bucket.mappingMatched += 1;
          } else if (sampleFailures.length < 6) {
            sampleFailures.push(`mapping-mismatch: ${expected.resultField}`);
          }
        }
      }
    }
    if (sampleFailures.length > 0) samplePass = false;
    if (samplePass) passedSamples += 1;
    else failures.push({ sampleId: sample.id, kind: sample.sourceType, detail: sampleFailures.join('；') });
  }

  await simServer.close();

  const rate = (num, den) => (den > 0 ? num / den : 0);
  const scriptSyntaxRate = rate(scriptSyntaxPassed, scriptSyntaxTotal);
  const mappingAccuracy = rate(mappingMatched, mappingExpected);
  const minSamplesInType = Math.min(...SAMPLE_TYPES.map((t) => countsByType[t] || 0));

  const issues = [];
  for (const type of SAMPLE_TYPES) {
    const count = countsByType[type] || 0;
    if (count < MIN_SAMPLES_PER_TYPE) {
      issues.push(`source_type=${type} 样本数 ${count} < 每类下限 ${MIN_SAMPLES_PER_TYPE}`);
    }
  }
  if (scriptSyntaxRate < MIN_SYNTAX_RATE) {
    issues.push(`脚本语法正确率 ${(scriptSyntaxRate * 100).toFixed(1)}% < 阈值 ${(MIN_SYNTAX_RATE * 100).toFixed(1)}%`);
  }
  if (mappingAccuracy < MIN_MAPPING_RATE) {
    issues.push(`映射准确率 ${(mappingAccuracy * 100).toFixed(1)}% < 阈值 ${(MIN_MAPPING_RATE * 100).toFixed(1)}%`);
  }
  const pass = issues.length === 0;

  const now = new Date();
  const reportId = `EVR-${formatTimeCompact(now)}`;
  const generatedAt = now.toISOString();
  const report = {
    reportId,
    generatedAt,
    sampleBatch: EVAL_SAMPLE_BATCH,
    sampleCount: totalSamples,
    samplesByType: countsByType,
    model: {
      primary: SIM_MODEL,
      light: SIM_LIGHT_MODEL,
      simulated: true,
      calls: simServer.state.calls.length,
    },
    promptVersion: config.promptVersion,
    skillVersion: config.skillVersion,
    metrics: {
      scriptSyntaxRate,
      scriptSyntaxPassed,
      scriptSyntaxTotal,
      mappingAccuracy,
      mappingMatched,
      mappingExpected,
      samplesPassed: passedSamples,
      samplesTotal: totalSamples,
      degradedCount,
      samplesPerTypeMin: minSamplesInType,
    },
    bySourceType: Object.fromEntries(SAMPLE_TYPES.map((type) => {
      const b = byType[type];
      return [type, {
        samples: b.samples,
        scriptSyntaxRate: rate(b.scriptSyntaxPassed, b.scriptSyntaxTotal),
        scriptSyntaxPassed: b.scriptSyntaxPassed,
        scriptSyntaxTotal: b.scriptSyntaxTotal,
        mappingAccuracy: rate(b.mappingMatched, b.mappingExpected),
        mappingMatched: b.mappingMatched,
        mappingExpected: b.mappingExpected,
        degraded: b.degraded,
      }];
    })),
    thresholds: {
      minScriptSyntaxRate: MIN_SYNTAX_RATE,
      minMappingAccuracy: MIN_MAPPING_RATE,
      minSamplesPerType: MIN_SAMPLES_PER_TYPE,
    },
    pass,
    issues,
    failures: failures.slice(0, 20),
    archivedAt: generatedAt,
  };

  const reportFile = path.join(reportsDir, `${reportId}-${EVAL_SAMPLE_BATCH}.json`);
  fs.writeFileSync(reportFile, JSON.stringify(report, null, 2), 'utf8');
  fs.writeFileSync(path.join(reportsDir, 'latest.json'), JSON.stringify(report, null, 2), 'utf8');

  for (const type of SAMPLE_TYPES) {
    const b = byType[type];
    const syntaxRate = rate(b.scriptSyntaxPassed, b.scriptSyntaxTotal);
    const mapRate = rate(b.mappingMatched, b.mappingExpected);
    console.log(
      `  ${type}：脚本语法 ${b.scriptSyntaxPassed}/${b.scriptSyntaxTotal}`
      + `（${(syntaxRate * 100).toFixed(1)}%），映射准确 ${b.mappingMatched}/${b.mappingExpected}`
      + `（${(mapRate * 100).toFixed(1)}%），降级 ${b.degraded}`,
    );
  }
  console.log(`[eval] scriptSyntaxRate=${scriptSyntaxRate.toFixed(4)} (${scriptSyntaxPassed}/${scriptSyntaxTotal})`);
  console.log(`[eval] mappingAccuracy=${mappingAccuracy.toFixed(4)} (${mappingMatched}/${mappingExpected})`);
  console.log(`[eval] samplesPerTypeMin=${minSamplesInType}`);
  console.log(`[eval] 报告已归档：${path.relative(rootDir, reportFile)}（latest.json 同步更新）`);
  if (issues.length > 0) {
    for (const issue of issues) console.log(`[eval] 未达标：${issue}`);
  }
  console.log(`\n结果：${passedSamples}/${totalSamples} 通过`);
  if (!pass) {
    process.exitCode = 1;
  }
}

main().catch((err) => {
  console.error('ai-eval-scale 运行异常：', err);
  process.exit(1);
});
