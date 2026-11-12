#!/usr/bin/env bash
# 一条命令从零重新生成 art/previews/ 下的全部样张。
#
#   bash art/build.sh              # 缺素材就下载
#   bash art/build.sh --force      # 素材全部重下
#   bash art/build.sh a b          # 只做指定方向
#
# 需要：Blender 5.3（/Applications/Blender.app）、python3 + Pillow + numpy。
set -euo pipefail

ART="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BLENDER="${BLENDER:-/Applications/Blender.app/Contents/MacOS/Blender}"
PYTHON="${PYTHON:-python3}"

FORCE=""
STYLES=()
for arg in "$@"; do
  case "$arg" in
    --force) FORCE="--force" ;;
    *) STYLES+=("$arg") ;;
  esac
done
if [ ${#STYLES[@]} -eq 0 ]; then STYLES=(a b c); fi

echo "== 1/3 下载素材"
"$PYTHON" "$ART/fetch_assets.py" $FORCE

echo "== 2/3 Blender 渲染"
for s in "${STYLES[@]}"; do
  echo "-- style $s"
  "$BLENDER" -b --factory-startup -P "$ART/render.py" -- --style "$s"
done

echo "== 3/3 合成样张"
"$PYTHON" "$ART/compose.py" --styles "$(IFS=,; echo "${STYLES[*]}")"

echo "完成：$ART/previews/"
