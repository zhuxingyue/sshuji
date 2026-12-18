#!/usr/bin/env bash
set -euo pipefail

# 数据采集平台镜像构建/离线导出脚本
# 用法：
#   ./release.sh [版本号] [--platform linux/amd64] [--save 输出tar路径] [--no-save]
# 示例：
#   ./release.sh 1.0.0 --platform linux/amd64 --save ./sdp-images-1.0.0.tar
# 说明：构建上下文固定为 platform 目录，脚本内已自动处理，可在任意目录调用。

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PLATFORM_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"

VERSION="1.0.0"
TARGET_PLATFORM=""
SAVE_PATH=""
NO_SAVE="false"

usage() {
  sed -n '4,8p' "$0" | sed 's/^# \{0,1\}//'
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --platform)
      if [[ -z "${2:-}" || "${2:-}" == -* ]]; then
        echo "--platform 需要参数（如 linux/amd64）" >&2
        exit 1
      fi
      TARGET_PLATFORM="$2"
      shift 2
      ;;
    --save)
      if [[ -z "${2:-}" || "${2:-}" == -* ]]; then
        echo "--save 需要输出 tar 路径" >&2
        exit 1
      fi
      SAVE_PATH="$2"
      shift 2
      ;;
    --no-save)
      NO_SAVE="true"
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    -*)
      echo "未知参数：$1" >&2
      usage >&2
      exit 1
      ;;
    *)
      VERSION="$1"
      shift
      ;;
  esac
done

if ! command -v docker >/dev/null 2>&1; then
  echo "未找到 docker 命令，请先安装 Docker。" >&2
  exit 1
fi
if ! docker info >/dev/null 2>&1; then
  echo "Docker 守护进程不可用，请先启动 Docker。" >&2
  exit 1
fi

BUILD_ARGS=(build)
if [[ -n "${TARGET_PLATFORM}" ]]; then
  BUILD_ARGS+=(--platform "${TARGET_PLATFORM}")
fi

echo "==> 构建后端镜像 sdp/sdp-back:${VERSION}"
docker "${BUILD_ARGS[@]}" \
  -f "${SCRIPT_DIR}/Dockerfile.backend" \
  -t "sdp/sdp-back:${VERSION}" \
  "${PLATFORM_DIR}"

echo "==> 构建前端镜像 sdp/sdp-front:${VERSION}"
docker "${BUILD_ARGS[@]}" \
  -f "${SCRIPT_DIR}/Dockerfile.frontend" \
  -t "sdp/sdp-front:${VERSION}" \
  "${PLATFORM_DIR}"

echo "==> 构建 Agent 独立服务镜像 sdp/agent-service:${VERSION}"
docker "${BUILD_ARGS[@]}" \
  -f "${SCRIPT_DIR}/Dockerfile.agent" \
  -t "sdp/agent-service:${VERSION}" \
  "${PLATFORM_DIR}"

if [[ -n "${SAVE_PATH}" && "${NO_SAVE}" != "true" ]]; then
  echo "==> 导出镜像到 ${SAVE_PATH}"
  docker save "sdp/sdp-back:${VERSION}" "sdp/sdp-front:${VERSION}" "sdp/agent-service:${VERSION}" -o "${SAVE_PATH}"
fi

echo "==> 构建完成：sdp/sdp-back:${VERSION} / sdp/sdp-front:${VERSION} / sdp/agent-service:${VERSION}"
echo "    部署前请在 ${SCRIPT_DIR} 下准备 .env（可参考 .env.production.example，含 SDP_AGENT_TOKEN）。"
