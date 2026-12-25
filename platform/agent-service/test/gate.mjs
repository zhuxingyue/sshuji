import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

/**
 * 迭代三 ai-eval 评测门禁：串联运行 P1 golden set 与对话 golden set，
 * 解析每个套件的「结果：x/y 通过」，校验用例数下限与通过率阈值后决定是否放行（退出码 0/1）。
 * 环境变量覆盖：AGENT_GATE_MIN_PASS_RATE（默认 0.95）、AGENT_GATE_MIN_CASES（默认 10）。
 * 运行：npm run test:gate
 */

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const minPassRate = Number(process.env.AGENT_GATE_MIN_PASS_RATE || 0.95);
const minCases = Number(process.env.AGENT_GATE_MIN_CASES || 10);

const suites = [
  { name: 'P1 golden set', script: 'test/golden-set.mjs', minCases },
  { name: '对话 golden set', script: 'test/chat-golden-set.mjs', minCases },
];

const RESULT_RE = /结果：(\d+)\/(\d+)\s*通过/;
const summary = [];
let ok = true;

console.log('[gate] 评测门禁开始：用例下限 ' + minCases + '，通过率阈值 ' + (minPassRate * 100).toFixed(1) + '%');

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
  if (issues.length) ok = false;
  summary.push({ name: suite.name, passed, total, passRate, exitCode: run.status, issues });
}

console.log('\n[gate] 评测门禁汇总：');
for (const item of summary) {
  const rate = item.total > 0 ? `${(item.passRate * 100).toFixed(1)}%` : '-';
  console.log(
    `  ${item.name}：${item.passed}/${item.total} 通过（${rate}），exitCode=${item.exitCode}`
    + `${item.issues.length ? `，问题：${item.issues.join('；')}` : ''}`,
  );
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
