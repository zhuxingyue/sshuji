import { createHash } from 'node:crypto';
import { config } from './config.mjs';

/**
 * 迭代三 P2 收尾：提示词/技能版本化与灰度。
 * 基线版本为 AGENT_PROMPT_VERSION / AGENT_SKILL_VERSION；
 * 配置 AGENT_PROMPT_GRAY_VERSION / AGENT_SKILL_GRAY_VERSION 后，按以下顺序命中灰度：
 * 1) 用户ID 在 AGENT_GRAY_USERS 名单；2) 角色在 AGENT_GRAY_ROLES 名单；
 * 3) AGENT_GRAY_PERCENT > 0 时按 sha256(userId:role) 稳定分桶 < 百分比。
 * 返回实际生效版本（随 meta 事件返回并写入 agent_trace，便于回放与回滚）。
 */
export function grayBucket(key) {
  const digest = createHash('sha256').update(String(key || '')).digest();
  return ((digest[0] << 8) | digest[1]) % 100;
}

export function isGrayHit({ user, roleCode } = {}, cfg = config) {
  const userId = String(user?.userId || '').trim();
  const role = String(roleCode || '').trim().toLowerCase();
  if (Array.isArray(cfg.grayUsers) && cfg.grayUsers.length && userId && cfg.grayUsers.includes(userId)) {
    return true;
  }
  if (Array.isArray(cfg.grayRoles) && cfg.grayRoles.length && role && cfg.grayRoles.includes(role)) {
    return true;
  }
  const percent = Number(cfg.grayPercent) || 0;
  if (percent > 0 && userId) {
    return grayBucket(`${userId}:${role}`) < percent;
  }
  return false;
}

export function resolveVersions({ user, roleCode } = {}, cfg = config) {
  const hasGray = Boolean(cfg.promptGrayVersion || cfg.skillGrayVersion);
  const hit = hasGray && isGrayHit({ user, roleCode }, cfg);
  return {
    promptVersion: hit && cfg.promptGrayVersion ? cfg.promptGrayVersion : cfg.promptVersion,
    skillVersion: hit && cfg.skillGrayVersion ? cfg.skillGrayVersion : cfg.skillVersion,
    gray: hit,
  };
}
