#!/usr/bin/env bash
set -euo pipefail

# 数据采集平台镜像构建/离线导出脚本
# 用法：
#   ./release.sh [版本号] [--platform linux/amd64] [--save 输出tar路径] [--no-save] [--npm-registry 前端npm源]
# 示例：
#   ./release.sh 1.0.0 --platform linux/amd64 --save ./sdp-images-1.0.0.tar
# 说明：构建上下文固定为 platform 目录，脚本内已自动处理，可在任意目录调用。
#       前端 npm 源默认用 Dockerfile.frontend 内的镜像源，可用 --npm-registry 覆盖（如 https://registry.npmjs.org）。

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PLATFORM_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"

VERSION="1.0.0"
TARGET_PLATFORM=""
SAVE_PATH=""
NO_SAVE="false"
NPM_REGISTRY=""

usage() {
  sed -n '4,9p' "$0" | sed 's/^# \{0,1\}//'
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
    --npm-registry)
      if [[ -z "${2:-}" || "${2:-}" == -* ]]; then
        echo "--npm-registry 需要参数（如 https://registry.npmjs.org）" >&2
        exit 1
      fi
      NPM_REGISTRY="$2"
      shift 2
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
FRONT_BUILD_ARGS=("${BUILD_ARGS[@]}")
if [[ -n "${NPM_REGISTRY}" ]]; then
  FRONT_BUILD_ARGS+=(--build-arg "NPM_REGISTRY=${NPM_REGISTRY}")
fi
docker "${FRONT_BUILD_ARGS[@]}" \
  -f "${SCRIPT_DIR}/Dockerfile.frontend" \
  -t "sdp/sdp-front:${VERSION}" \
  "${PLATFORM_DIR}"

echo "==> 构建 Agent 独立服务镜像 sdp/agent-service:${VERSION}"
docker "${BUILD_ARGS[@]}" \
  -f "${SCRIPT_DIR}/Dockerfile.agent" \
  -t "sdp/agent-service:${VERSION}" \
  "${PLATFORM_DIR}"

echo "==> 构建沙箱独立服务镜像 sdp/sandbox-service:${VERSION}"
docker "${BUILD_ARGS[@]}" \
  -f "${SCRIPT_DIR}/Dockerfile.sandbox" \
  -t "sdp/sandbox-service:${VERSION}" \
  "${PLATFORM_DIR}"

if [[ -n "${SAVE_PATH}" && "${NO_SAVE}" != "true" ]]; then
  echo "==> 导出镜像到 ${SAVE_PATH}"
  docker save "sdp/sdp-back:${VERSION}" "sdp/sdp-front:${VERSION}" "sdp/agent-service:${VERSION}" "sdp/sandbox-service:${VERSION}" -o "${SAVE_PATH}"
fi

echo "==> 构建完成：sdp/sdp-back:${VERSION} / sdp/sdp-front:${VERSION} / sdp/agent-service:${VERSION} / sdp/sandbox-service:${VERSION}"
echo "    部署前请在 ${SCRIPT_DIR} 下准备 .env（可参考 .env.production.example，含 SDP_AGENT_TOKEN 与 SDP_SANDBOX_TOKEN）。"
