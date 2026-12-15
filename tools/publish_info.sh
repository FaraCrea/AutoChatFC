#!/bin/bash
# Upload the product-info file to the public repo (releaseRepo in gradle.properties, path data/info-produk.txt).
# Usage: tools/publish_info.sh            (uploads tools/info-produk.txt)
# Needs tools/.github_token (never share it). The app reads the file within ~10 minutes (GitHub CDN 5 min + app cache 5 min).
set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
FILE="$DIR/info-produk.txt"
R=$(grep '^releaseRepo=' "$DIR/../gradle.properties" | cut -d= -f2 | tr -d '\r')
P=data/info-produk.txt
T=$(cat "$DIR/.github_token")
H="Authorization: Bearer $T"

[ -f "$FILE" ] || { echo "Berkas tidak ada: $FILE"; exit 1; }
# Sanity check before uploading: every section header must be [KODE] on its own line, and no duplicates.
python - "$FILE" <<'PY'
import re, sys, collections
text = open(sys.argv[1], encoding='utf-8').read()
codes = re.findall(r'^\[([^\]]+)\]\s*$', text, re.M)
dups = [c for c, n in collections.Counter(c.upper() for c in codes).items() if n > 1]
print(f"{len(codes)} bagian produk ditemukan")
if not codes: sys.exit("Tidak ada bagian [KODE] — periksa format.")
if dups: sys.exit(f"Kode ganda: {dups}")
PY

B64=$(base64 -w0 "$FILE")
OLD=$(curl -s -H "$H" "https://api.github.com/repos/$R/contents/$P" | python -c "import sys,json;print(json.load(sys.stdin).get('sha',''))")
curl -s -X PUT -H "$H" "https://api.github.com/repos/$R/contents/$P" \
  -d "{\"message\":\"update info produk\",\"content\":\"$B64\",\"sha\":\"$OLD\"}" \
  | python -c "import sys,json;d=json.load(sys.stdin);print('commit',d.get('commit',{}).get('sha','GAGAL '+str(d.get('message'))))"
echo "URL: https://raw.githubusercontent.com/$R/main/$P"
