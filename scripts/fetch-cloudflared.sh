#!/usr/bin/env bash
# 下载 Cloudflare 官方 cloudflared（linux/arm64），放入 server-app 的
# jniLibs 目录并命名为 libcloudflared.so，使其随 APK 打包、安装后可执行。
#
# 可重复运行：每次都会重新下载并覆盖。
# 下载失败时只打印警告并以 0 退出，不阻断构建（此时 server APK 仍可构建，
# 只是隧道功能不可用，需要联网后重跑本脚本再重新打包）。
set -u

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
DEST_DIR="${PROJECT_ROOT}/server-app/src/main/jniLibs/arm64-v8a"
DEST_FILE="${DEST_DIR}/libcloudflared.so"
DOWNLOAD_URL="https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-arm64"

warn_and_exit() {
    echo "警告：$1" >&2
    echo "警告：cloudflared 未就绪，构建将继续，但 server 的隧道功能不可用。" >&2
    echo "警告：请检查网络后重新运行 scripts/fetch-cloudflared.sh 再打包。" >&2
    exit 0
}

mkdir -p "${DEST_DIR}" || warn_and_exit "无法创建目录 ${DEST_DIR}。"

TMP_FILE="$(mktemp)" || warn_and_exit "无法创建临时文件。"
trap 'rm -f "${TMP_FILE}"' EXIT

echo "正在下载 cloudflared（linux/arm64）：${DOWNLOAD_URL}"

download_ok=0
if command -v curl >/dev/null 2>&1; then
    if curl -fL --retry 3 --connect-timeout 15 -o "${TMP_FILE}" "${DOWNLOAD_URL}"; then
        download_ok=1
    fi
elif command -v wget >/dev/null 2>&1; then
    if wget -O "${TMP_FILE}" "${DOWNLOAD_URL}"; then
        download_ok=1
    fi
else
    warn_and_exit "未找到 curl 或 wget，无法下载 cloudflared。"
fi

if [ "${download_ok}" -ne 1 ]; then
    warn_and_exit "cloudflared 下载失败。"
fi

if [ ! -s "${TMP_FILE}" ]; then
    warn_and_exit "下载到的 cloudflared 文件为空。"
fi

if ! mv "${TMP_FILE}" "${DEST_FILE}"; then
    warn_and_exit "无法将 cloudflared 移动到 ${DEST_FILE}。"
fi
trap - EXIT

chmod +x "${DEST_FILE}" || warn_and_exit "无法为 ${DEST_FILE} 添加可执行权限。"

echo "cloudflared 已就绪：${DEST_FILE}"
exit 0
