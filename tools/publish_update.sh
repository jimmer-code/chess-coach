#!/usr/bin/env bash
# 发布 Chessy 在线更新：上传完整 APK + 从之前几个版本到这个版本的增量包 + latest.json。
#
#   tools/publish_update.sh APK_PATH "更新说明"
#
# 版本号从 app/build.gradle.kts 读（versionName / versionCode）。更新站和 Fold DS、书边译共用
# （update.lemonation.cloud，Caddy 配置在 ~/ops-hub/deploy/fold-ds-updates/Caddyfile）。
# 远程目录：/var/www/fold-ds-updates/chessy/<update.secret>/，secret 在 local.properties。
# 已发布的 APK 留一份在 releases/<versionCode>.apk（不进 Git），下次发布用它们做增量包。
set -euo pipefail

APK_PATH="${1:?usage: publish_update.sh APK_PATH NOTES}"
NOTES="${2:?usage: publish_update.sh APK_PATH NOTES}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
REMOTE="${CHESSY_UPDATE_REMOTE:-ubuntu@43.131.233.151}"
DOMAIN="update.lemonation.cloud"
KEEP_DELTAS="${CHESSY_KEEP_DELTAS:-3}"   # 给最近几个旧版本出增量包
PY="${PYTHON:-$HOME/.venvs/main/bin/python}"

SECRET="$(sed -n 's/^update\.secret=\([0-9a-f]\{32\}\)$/\1/p' "$ROOT/local.properties")"
[[ -n "$SECRET" ]] || { echo "local.properties 里没有 update.secret" >&2; exit 1; }
VERSION="$(sed -n 's/^ *versionName = "\(.*\)"$/\1/p' "$ROOT/app/build.gradle.kts")"
VERSION_CODE="$(sed -n 's/^ *versionCode = \([0-9]*\)$/\1/p' "$ROOT/app/build.gradle.kts")"
[[ -f "$APK_PATH" ]] || { echo "APK not found: $APK_PATH" >&2; exit 1; }
[[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ && "$VERSION_CODE" =~ ^[1-9][0-9]*$ ]] || { echo "版本号读不出来" >&2; exit 1; }

# 确认 APK 就是这个版本（防止传错包）
AAPT="$(ls -d "${ANDROID_HOME:-$HOME/Library/Android/sdk}"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -1)"
if [[ -n "$AAPT" ]]; then
  BADGING="$("$AAPT" dump badging "$APK_PATH" | awk 'NR == 1')"
  [[ "$BADGING" == *"versionCode='$VERSION_CODE'"* ]] || { echo "APK 的 versionCode 不是 $VERSION_CODE：$BADGING" >&2; exit 1; }
fi

BASE_URL="https://$DOMAIN/chessy/$SECRET"
REL="$ROOT/releases"
mkdir -p "$REL"
TEMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TEMP_DIR"' EXIT

APK_NAME="chessy-$VERSION.apk"
cp "$APK_PATH" "$TEMP_DIR/$APK_NAME"

# 增量包：releases/ 里最近 KEEP_DELTAS 个更早的版本
DELTAS_JSON="$TEMP_DIR/deltas.tsv"
: > "$DELTAS_JSON"
for old in $(ls "$REL" 2>/dev/null | sed -n 's/^\([0-9]*\)\.apk$/\1/p' | sort -n | awk -v v="$VERSION_CODE" '$1 < v' | tail -n "$KEEP_DELTAS"); do
  name="chessy-$old-to-$VERSION_CODE.delta"
  "$PY" -I "$ROOT/tools/apkdelta.py" make "$REL/$old.apk" "$APK_PATH" "$TEMP_DIR/$name"
  printf '%s\t%s\t%s\t%s\n' "$old" "$name" "$(stat -f '%z' "$TEMP_DIR/$name")" "$(shasum -a 256 "$TEMP_DIR/$name" | awk '{print $1}')" >> "$DELTAS_JSON"
done

python3 - "$TEMP_DIR/latest.json" "$VERSION" "$VERSION_CODE" "$BASE_URL" "$APK_NAME" \
  "$(stat -f '%z' "$APK_PATH")" "$(shasum -a 256 "$APK_PATH" | awk '{print $1}')" "$NOTES" "$DELTAS_JSON" <<'PY'
import json, sys
from datetime import datetime, timezone
out, version, code, base, apk, size, sha, notes, deltas = sys.argv[1:]
m = {
    "version": version, "versionCode": int(code), "apkUrl": f"{base}/{apk}",
    "size": int(size), "sha256": sha, "notes": notes,
    "publishedAt": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
    "deltas": [],
}
for line in open(deltas, encoding="utf-8"):
    frm, name, dsize, dsha = line.rstrip("\n").split("\t")
    m["deltas"].append({"fromVersionCode": int(frm), "url": f"{base}/{name}", "size": int(dsize), "sha256": dsha})
with open(out, "w", encoding="utf-8") as f:
    json.dump(m, f, ensure_ascii=False, indent=2); f.write("\n")
PY

REMOTE_DIR="/var/www/fold-ds-updates/chessy/$SECRET"
REMOTE_TMP="/tmp/chessy-update-$VERSION_CODE"
ssh "$REMOTE" "rm -rf '$REMOTE_TMP' && mkdir -m 0700 '$REMOTE_TMP'"
scp -q "$TEMP_DIR"/*.apk "$TEMP_DIR"/latest.json $(ls "$TEMP_DIR"/*.delta 2>/dev/null) "$REMOTE:$REMOTE_TMP/"
# 先放 APK 和增量包，最后原子替换 latest.json；只留最新两个 APK 和当前清单引用的增量包
ssh "$REMOTE" "set -e
  sudo install -d -o caddy -g caddy -m 0755 /var/www/fold-ds-updates/chessy '$REMOTE_DIR'
  for f in '$REMOTE_TMP'/*.apk '$REMOTE_TMP'/*.delta; do [ -e \"\$f\" ] && sudo install -o caddy -g caddy -m 0644 \"\$f\" '$REMOTE_DIR/'; done
  sudo install -o caddy -g caddy -m 0644 '$REMOTE_TMP/latest.json' '$REMOTE_DIR/latest.json.new'
  sudo mv '$REMOTE_DIR/latest.json.new' '$REMOTE_DIR/latest.json'
  rm -rf '$REMOTE_TMP'
  find '$REMOTE_DIR' -maxdepth 1 -type f -name 'chessy-*.apk' -printf '%T@ %p\n' | sort -nr | awk 'NR > 2 {print \$2}' | xargs -r sudo rm -f
  find '$REMOTE_DIR' -maxdepth 1 -type f -name 'chessy-*.delta' ! -name 'chessy-*-to-$VERSION_CODE.delta' -print0 | xargs -0 -r sudo rm -f"

cp "$APK_PATH" "$REL/$VERSION_CODE.apk"
# 本地只留最近 KEEP_DELTAS+1 个版本
ls "$REL" | sed -n 's/^\([0-9]*\)\.apk$/\1/p' | sort -n \
  | awk -v k="$((KEEP_DELTAS + 1))" '{a[NR]=$0} END {for (i = 1; i <= NR - k; i++) print a[i]}' \
  | while read -r c; do rm -f "$REL/$c.apk"; done

echo "Published Chessy $VERSION ($VERSION_CODE) with $(wc -l < "$DELTAS_JSON" | tr -d ' ') delta(s)."
