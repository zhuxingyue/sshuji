import { parseJsonObject } from '../harness/plugin.mjs';

/**
 * 专职 Agent 的结构化模型调用封装：
 * 1) 主模型失败（网络/超时/5xx/输出不合法）时自动切轻量模型（三级降级第二级）；
 * 2) JSON Schema 校验失败时带纠错提示重试 1 次（对应方案 5.3）；
 * 3) 失败时把累计 tokens 挂在异常上，供降级模板记录 trace 用量。
 */
export async function invokeStructured({
  harness,
  skill,
  payload,
  system,
  primaryModel,
  fallbackModel,
  validate,
  temperature = 0.1,
}) {
  const models = [...new Set([primaryModel, fallbackModel].filter(Boolean))];
  if (models.length === 0) models.push(harness.model);
  const errors = [];
  let tokens = 0;
  for (const model of models) {
    let correction = '';
    for (let attempt = 1; attempt <= 2; attempt += 1) {
      const sys = correction
        ? `${system}\n\n上次输出不符合要求（${correction}），请修正后严格输出合法 JSON 对象。`
        : system;
      let resp;
      try {
        resp = await harness.invoke({
          skill,
          model,
          system: sys,
          user: JSON.stringify(payload ?? {}),
          temperature,
        });
      } catch (err) {
        tokens += err.tokens || 0;
        errors.push(`${model} 调用失败：${err.message}`);
        break; // 当前模型不可用，切下一个模型（轻量模型/模板）
      }
      tokens += resp.tokens || 0;
      try {
        const obj = parseJsonObject(resp.text);
        const value = validate(obj);
        return { value, model: resp.model || model, tokens, attempts: attempt };
      } catch (err) {
        correction = err.message;
        errors.push(`${model}#${attempt} 校验失败：${err.message}`);
        if (attempt < 2) continue;
      }
    }
  }
  const error = new Error(`模型生成失败（${errors.join('；') || '未知错误'}）`);
  error.code = 'MODEL_OUTPUT_INVALID';
  error.tokens = tokens;
  error.errors = errors;
  throw error;
}
