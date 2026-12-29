import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

/**
 * 迭代三 ai-eval 评测门禁：串联运行 P1 golden set、对话 golden set、AI 改稿 golden set 与 ai-eval-scale 分类型评测，
 * 解析每个套件的「结果：x/y 通过」，校验用例数下限与通过率阈值后决定是否放行（ 退出码 0/1）。
 * 环境变量覆盖：AGENT_GATE_MIN_PASS_RATE（默认 0.95）、AGENT_GATE_MIN_CASES（默认 10）；
 * ai-eval-scale 指标阈值：AGENT_EVAL_MIN_SCRIPT_SYNTAX（默认 0.95）、
 * AGENT_EVAL_MIN_MAPPING_ACCURACY（默认 0.90）、AGENT_EVAL_MIN_SAMPLES_PER_TYPE（默认 20）。
 * 运行：npm run test:gate
 */

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const minPassRate = Number(process.env.AGENT_GATE_MIN_PASS_RATE || 0.95);
const minCases = Number(process.env.AGENT_GATE_MIN_CASES || 10);
const evalMinSyntax = Number(process.env.AGENT_EVAL_MIN_SCRIPT_SYNTAX || 0.95);
const evalMinMapping = Number(process.env.AGENT_EVAL_MIN_MAPPING_ACCURACY || 0.90);
const evalMinPerType = Number(process.env.AGENT_EVAL_MIN_SAMPLES_PER_TYPE || 20);

const suites = [
  { name: 'P1 golden set', script: 'test/golden-set.mjs', minCases },
  { name: '对话 golden set', script: 'test/chat-golden-set.mjs', minCases },
  { name: 'AI 改稿 golden set', script: 'test/rewrite-golden-set.mjs', minCases },
  {
    name: 'ai-eval-scale（按 source_type 分类型评测）',
    script: 'test/eval-script-mapping.mjs',
    minCases: evalMinPerType * 4,
    metrics: {
      scriptSyntaxRate: evalMinSyntax,
      mappingAccuracy: evalMinMapping,
      samplesPerTypeMin: evalMinPerType,
    },
  },
];

const RESULT_RE = /结果：(\d+)\/(\d+)\s*通过/;
const METRIC_RE = /\[eval\]\s+(scriptSyntaxRate|mappingAccuracy|samplesPerTypeMin)=([0-9.]+)/g;

/** 解析 ai-eval-scale 输出的指标行（脚本语法正确率/映射准确率/每类最小样本数）。 */
function parseEvalMetrics(output) {
  const metrics = {};
  for (const match of output.matchAll(METRIC_RE)) {
    metrics[match[1]] = Number(match[2]);
  }
  return metrics;
}

const summary = [];
let ok = true;

console.log('[gate] 评测门禁开始：用例下限 ' + minCases + '，通过率阈值 ' + (minPassRate * 100).toFixed(1) + '%');
console.log('[gate] ai-eval-scale 阈值：脚本语法 ' + (evalMinSyntax * 100).toFixed(1)
  + '%，映射准确率 ' + (evalMinMapping * 100).toFixed(1)
  + '%，每类样本下限 ' + evalMinPerType);

for (const suite of suites) {
  console.log(`\n[gate] 运行 ${suite.name}：${suite.script}`);
  const run = spawnSync(process.execPath, [suite.script], {
    cwd: rootDir,
    encoding: 'utf8',
    env: process.env,
    maxBuffer: 16 * 1024 * 1024,
  });
  const output = `${run.stdout || ''}${run.stderr || ''}`;
  process.stdout.write(output);
  const match = RESULT_RE.exec(output);
  if (!match) {
    ok = false;
    summary.push({
      name: suite.name, passed: 0, total: 0, passRate: 0, exitCode: run.status,
      issues: [`未解析到结果行（exitCode=${run.status}${run.signal ? `，signal=${run.signal}` : ''}）`],
    });
    continue;
  }
  const passed = Number(match[1]);
  const total = Number(match[2]);
  const passRate = total > 0 ? passed / total : 0;
  const issues = [];
  if (total < suite.minCases) issues.push(`用例数 ${total} < 下限 ${suite.minCases}`);
  if (passRate < minPassRate) {
    issues.push(`通过率 ${(passRate * 100).toFixed(1)}% < 阈值 ${(minPassRate * 100).toFixed(1)}%`);
  }
  let evalMetrics = null;
  if (suite.metrics) {
    evalMetrics = parseEvalMetrics(output);
    for (const [key, threshold] of Object.entries(suite.metrics)) {
      const actual = evalMetrics[key];
      if (!Number.isFinite(actual)) {
        issues.push(`未解析到评测指标 ${key}`);
      } else if (actual < threshold) {
        const label = key === 'samplesPerTypeMin' ? `每类样本数 ${actual}` : `${key} ${(actual * 100).toFixed(1)}%`;
        const limit = key === 'samplesPerTypeMin' ? threshold : `${(threshold * 100).toFixed(1)}%`;
        issues.push(`${label} < 阈值 ${limit}`);
      }
    }
  }
  if (issues.length) ok = false;
  summary.push({
    name: suite.name, passed, total, passRate, exitCode: run.status, issues, evalMetrics,
  });
}

console.log('\n[gate] 评测门禁汇总：');
for (const item of summary) {
  const rate = item.total > 0 ? `${(item.passRate * 100).toFixed(1)}%` : '-';
  console.log(
    `  ${item.name}：${item.passed}/${item.total} 通过（${rate}），exitCode=${item.exitCode}`
    + `${item.issues.length ? `，问题：${item.issues.join('；')}` : ''}`,
  );
  if (item.evalMetrics) {
    const m = item.evalMetrics;
    const pct = (v) => (Number.isFinite(v) ? `${(v * 100).toFixed(1)}%` : '-');
    console.log(
      `    ai-eval-scale 指标：脚本语法 ${pct(m.scriptSyntaxRate)}，映射准确率 ${pct(m.mappingAccuracy)}`
      + `，每类最小样本 ${Number.isFinite(m.samplesPerTypeMin) ? m.samplesPerTypeMin : '-'}`,
    );
  }
}

const totalCases = summary.reduce((n, item) => n + item.total, 0);
const totalPassed = summary.reduce((n, item) => n + item.passed, 0);
const overallRate = totalCases > 0 ? totalPassed / totalCases : 0;
console.log(
  `[gate] 合计 ${totalPassed}/${totalCases} 通过（${(overallRate * 100).toFixed(1)}%），`
  + `阈值 ${(minPassRate * 100).toFixed(1)}%，用例下限 ${minCases}/套件`,
);
console.log(ok ? '[gate] 通过：允许进入灰度/发布' : '[gate] 未通过：禁止灰度/发布，请修复失败用例或补充样本');
if (!ok) {
  process.exit(1);
}
