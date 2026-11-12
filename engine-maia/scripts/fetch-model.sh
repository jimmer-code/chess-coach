#!/usr/bin/env bash
# 下载 Maia-3 79M fp16（带历史局面输入）ONNX 到 assets，并校验 SHA-256。
# 模型文件不进 Git（根 .gitignore 已排除 *.onnx）。
set -euo pipefail

MODEL_URL="https://huggingface.co/bqrio/maia3-onnx/resolve/main/maia3-79m.fp16.history.onnx"
MODEL_SHA256="7cbad622698119e446a86ba9be8b50c0164c1755c8ac8a3a8fea478859f1df51"
MODEL_SIZE="156141348"

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
DEST_DIR="${SCRIPT_DIR}/../src/main/assets/maia"
DEST="${DEST_DIR}/maia3-79m.fp16.history.onnx"

hash_of() { shasum -a 256 "$1" | awk '{print $1}'; }

if [ -f "$DEST" ] && [ "$(hash_of "$DEST")" = "$MODEL_SHA256" ]; then
    echo "model already present and verified: $DEST"
    exit 0
fi

mkdir -p "$DEST_DIR"
TMP="${DEST}.tmp"
rm -f "$TMP"
echo "downloading $MODEL_URL"
curl -fL --retry 3 -o "$TMP" "$MODEL_URL"

SIZE="$(stat -f%z "$TMP" 2>/dev/null || stat -c%s "$TMP")"
if [ "$SIZE" != "$MODEL_SIZE" ]; then
    echo "size mismatch: got $SIZE, expected $MODEL_SIZE" >&2
    rm -f "$TMP"; exit 1
fi
if [ "$(hash_of "$TMP")" != "$MODEL_SHA256" ]; then
    echo "sha256 mismatch" >&2
    rm -f "$TMP"; exit 1
fi
mv "$TMP" "$DEST"
echo "model ready: $DEST"
