#!/usr/bin/env bash
# 下载 Lichess 谜题库（CC0）到 tools/puzzles/cache/。
# 已存在（且带下载记录）时跳过；大小与服务器不一致时重新下载。下载走环境变量里的 https_proxy。
set -euo pipefail

URL="https://database.lichess.org/lichess_db_puzzle.csv.zst"
DIR="$(cd "$(dirname "$0")" && pwd)/cache"
OUT="$DIR/lichess_db_puzzle.csv.zst"
STAMP="$OUT.modified"

mkdir -p "$DIR"

remote_size() {
  curl -sIL --max-time 60 "$URL" |
    tr -d '\r' |
    awk 'BEGIN{IGNORECASE=1} /^content-length:/ {v=$2} END{print v}'
}

remote_last_modified() {
  curl -sIL --max-time 60 "$URL" |
    tr -d '\r' |
    awk 'BEGIN{IGNORECASE=1} /^last-modified:/ {sub(/^[^:]*:[ ]*/, ""); v=$0} END{print v}'
}

if [ -f "$OUT" ] && [ -f "$STAMP" ]; then
  echo "已存在：${OUT}"
  exit 0
fi

size="$(remote_size)"
if [ -z "$size" ]; then
  echo "拿不到服务器上的文件大小，放弃下载" >&2
  exit 1
fi

if [ -f "$OUT" ]; then
  have="$(wc -c <"$OUT" | tr -d ' ')"
  if [ "$have" = "$size" ]; then
    remote_last_modified >"$STAMP"
    echo "已存在且大小一致（${size} 字节）：${OUT}"
    exit 0
  fi
  echo "大小不一致（本地 ${have}，服务器 ${size}），重新下载"
  rm -f "$OUT"
fi

tmp="$OUT.part"
echo "下载 ${URL}（${size} 字节）"
curl -fL --retry 3 --retry-delay 5 -o "$tmp" "$URL"
mv "$tmp" "$OUT"
remote_last_modified >"$STAMP"
echo "完成：${OUT}（$(wc -c <"$OUT" | tr -d ' ') 字节）"
