#!/usr/bin/env bash
# 一条命令从零生成全部美术资源：
#   下载素材 -> Blender 渲染 -> 导出 App 素材 -> 音效 -> 验收样张
#
#   bash art/build.sh              # 默认 A(wood) + C(dark)
#   bash art/build.sh --force      # 素材全部重下
#   bash art/build.sh a            # 只做 wood
#   bash art/build.sh a c          # 两套都做
#
# 需要：Blender 5.3（/Applications/Blender.app）、python3 + Pillow + numpy、
#       oggenc（brew install vorbis-tools）。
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
if [ ${#STYLES[@]} -eq 0 ]; then STYLES=(a c); fi

# 渲染方向 -> 皮肤名（B 已经不做，但脚本还留着）
skin_of() {
  case "$1" in
    a) echo wood ;;
    c) echo dark ;;
    *) echo "" ;;
  esac
}
SKINS=()
for s in "${STYLES[@]}"; do
  k=$(skin_of "$s")
  if [ -n "$k" ]; then SKINS+=("$k"); fi
done

echo "== 1/4 下载 Poly Haven 素材"
"$PYTHON" "$ART/fetch_assets.py" $FORCE

echo "== 2/4 Blender 渲染（${STYLES[*]}）"
for s in "${STYLES[@]}"; do
  echo "-- style $s"
  "$BLENDER" -b --factory-startup -P "$ART/render.py" -- --style "$s"
done

echo "== 3/4 导出 App 素材 + 音效"
"$PYTHON" "$ART/export_app.py"
"$PYTHON" "$ART/make_sfx.py"

echo "== 4/4 合成样张"
if [ ${#SKINS[@]} -gt 0 ]; then
  "$PYTHON" "$ART/compose.py" --skins "$(IFS=,; echo "${SKINS[*]}")"
else
  "$PYTHON" "$ART/compose.py" --styles "$(IFS=,; echo "${STYLES[*]}")"
fi

echo "完成：app/src/main/assets/{art,sfx}/ 和 $ART/previews/"
