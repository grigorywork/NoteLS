set -euo pipefail
apk=published/android/NoteLS-1.10.82-code103-permanent-signature.apk
out=evidence/android
schema=app/schemas/com.notessync.app.data.local.AppDatabase/23.json
status=0
python scripts/verify_template_identity_android.py --apk "$apk" --output "$out/template" || status=$?
python scripts/verify_dense_queue_android.py --apk "$apk" --schema "$schema" --output "$out/dense-queue" || status=$?
python scripts/verify_dense_queue_android.py --apk "$apk" --schema "$schema" --output "$out/adjacent-queue" --adjacent || status=$?
python scripts/verify_theme_system_bars.py --apk "$apk" --output "$out/system-bars" || status=$?
python scripts/audit_android_workspace.py --apk "$apk" --schema "$schema" \
  --apk-sha256 2257258e591f148dbd9e32fe3f3fd4ed8bd8dbfcc8d0c2fdfc9825b144854c1b --source 10331bd81b6c49065b9558ab060e73b0326c8c3b --seconds 2100 --seed-base 20281203 --output "$out/workspace"
python - "$out/workspace/intervals.jsonl" <<'PY'
import json
import sys
from pathlib import Path
rows = [json.loads(line) for line in Path(sys.argv[1]).read_text().splitlines()]
assert rows and all(not row['example_failures'] for row in rows), 'A native workspace assertion failed'
assert rows[-1]['total_active_ns'] >= 2_100_000_000_000
PY
if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 35 ]; then
  python scripts/verify_home_pss_android.py --previous published/previous/NoteLS-1.10.80-code101-permanent-signature.apk \
    --candidate "$apk" --output "$out/settled-memory" || status=$?
fi
exit "$status"
