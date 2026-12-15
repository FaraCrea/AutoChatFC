#!/bin/bash
# Publish AutoChat FC APK to the release repo (GitHub release + version.json).
# Usage: tools/publish_release.sh "<catatan rilis>"   (run after gradle assembleRelease)
# Version comes from the built APK's metadata, repo names from gradle.properties.
# Needs tools/.github_token (never commit/share it).
set -euo pipefail
NOTES="${1:?Usage: tools/publish_release.sh \"<catatan rilis>\"}"
DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(dirname "$DIR")"
prop() { grep "^$1=" "$ROOT/gradle.properties" | cut -d= -f2 | tr -d '\r'; }
R=$(prop releaseRepo)
LEGACY=$(prop legacyReleaseRepo)
OUT="$ROOT/app/build/outputs/apk/release"
read -r V VC < <(cd "$OUT" && python -c "import json;e=json.load(open('output-metadata.json'))['elements'][0];print(e['versionName'],e['versionCode'])" | tr -d '\r')
grep -q "versionName = \"$V\"" "$ROOT/app/build.gradle.kts" || { echo "APK hasil build ($V) beda dengan build.gradle.kts, build ulang dulu"; exit 1; }
mkdir -p "$DIR/release"
APK="$DIR/release/AutoChatFC-$V.apk"
cp "$OUT/app-release.apk" "$APK"
SHA=$(sha256sum "$APK" | cut -d' ' -f1)
H="Authorization: Bearer $(tr -d '\r\n' < "$DIR/.github_token")"
API="https://api.github.com/repos/$R"

BODY=$(python -c "import json,sys;v,n=sys.argv[1:];print(json.dumps({'tag_name':'v'+v,'target_commitish':'main','name':'AutoChat FC '+v,'body':n}))" "$V" "$NOTES")
RID=$(curl -sS --fail-with-body -X POST -H "$H" "$API/releases" -d "$BODY" | python -c "import sys,json;print(json.load(sys.stdin)['id'])" | tr -d '\r')
curl -sS --fail-with-body -X POST -H "$H" -H "Content-Type: application/vnd.android.package-archive" --data-binary @"$APK" \
  "https://uploads.github.com/repos/$R/releases/$RID/assets?name=AutoChatFC-$V.apk" \
  | python -c "import sys,json;d=json.load(sys.stdin);print('asset',d.get('state'),d.get('digest'))"

# apkUrl uses the legacy repo name so apps <= 2.4.25 accept it.
( cd "$DIR/release" && python - "$V" "$VC" "$SHA" "$NOTES" "$LEGACY" <<'PY'
import json, sys
v, vc, sha, notes, repo = sys.argv[1:]
url = f"https://github.com/{repo}/releases/download/v{v}/AutoChatFC-{v}.apk"
json.dump({"versionCode": int(vc), "versionName": v, "apkUrl": url, "sha256": sha, "notes": notes},
          open("version.json", "w", encoding="utf-8"), ensure_ascii=False)
PY
)
OLD=$(curl -sS --fail-with-body -H "$H" "$API/contents/version.json" | python -c "import sys,json;print(json.load(sys.stdin)['sha'])" | tr -d '\r')
curl -sS --fail-with-body -X PUT -H "$H" "$API/contents/version.json" \
  -d "{\"message\":\"version $V\",\"content\":\"$(base64 -w0 "$DIR/release/version.json")\",\"sha\":\"$OLD\"}" \
  | python -c "import sys,json;print('version.json',json.load(sys.stdin)['commit']['sha'])"
echo "--- cek publik:"; curl -s "https://raw.githubusercontent.com/$R/main/version.json"; echo
echo "sha256 lokal: $SHA"
