set -euo pipefail
segment="$1"
apk=published/android/NoteLS-1.10.82-code103-permanent-signature.apk
out=evidence/android
schema=app/schemas/com.notessync.app.data.local.AppDatabase/23.json
status=0
python scripts/audit_android_workspace.py --apk "$apk" --schema "$schema" \
  --apk-sha256 2257258e591f148dbd9e32fe3f3fd4ed8bd8dbfcc8d0c2fdfc9825b144854c1b \
  --source 10331bd81b6c49065b9558ab060e73b0326c8c3b \
  --seconds 480 --seed-base "$((20800100 + segment * 1000))" --output "$out/workspace" || status=$?
if [ "$status" = 0 ]; then
  python - "$out/workspace/intervals.jsonl" <<'PY'
import json
import sys
from pathlib import Path
rows = [json.loads(line) for line in Path(sys.argv[1]).read_text().splitlines()]
assert rows and all(not row['example_failures'] for row in rows)
assert rows[-1]['total_active_ns'] >= 480_000_000_000
PY
fi
if [ "$segment" = 3 ]; then
  python scripts/verify_home_pss_android.py --previous published/previous/NoteLS-1.10.80-code101-permanent-signature.apk \
    --candidate "$apk" --output "$out/settled-memory" || status=$?
fi
exit "$status"
