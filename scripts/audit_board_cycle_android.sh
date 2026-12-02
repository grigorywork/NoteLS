set -euo pipefail
api="$1"
apk=published/android/NoteLS-1.10.79-code100-permanent-signature.apk
failure=0
python scripts/audit_template_identity_android.py --apk "$apk" --output evidence/template || failure=1
python scripts/audit_theme_system_bars.py --apk "$apk" --output evidence/appearance || failure=1
python scripts/audit_android_sync_budget.py --apk "$apk" --output evidence/sync --optimized --driver sqlite-natives-linux.jar || failure=1
if [[ "$api" == 35 ]]; then
    python scripts/audit_android_idle_memory.py \
        --previous published/previous-android/NoteLS-1.10.78-code99-permanent-signature.apk \
        --candidate "$apk" --output evidence/memory || failure=1
fi
exit "$failure"
