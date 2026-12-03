set -euo pipefail
apk=published/android/NoteLS-1.10.83-code104-permanent-signature.apk
out=evidence/android
schema=app/schemas/com.notessync.app.data.local.AppDatabase/23.json
python scripts/verify_theme_system_bars.py --apk "$apk" --output "$out/system-bars"
python scripts/verify_template_identity_android.py --apk "$apk" --output "$out/template"
python scripts/verify_dense_queue_android.py --apk "$apk" --schema "$schema" --output "$out/dense-queue"
python scripts/verify_dense_queue_android.py --apk "$apk" --schema "$schema" --output "$out/adjacent-queue" --adjacent
if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 35 ]; then
  python scripts/verify_home_pss_android.py \
    --previous published/previous/NoteLS-1.10.82-code103-permanent-signature.apk \
    --candidate "$apk" --output "$out/settled-memory"
fi
