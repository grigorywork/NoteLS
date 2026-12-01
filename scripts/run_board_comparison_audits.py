"""Run both independent comparison checks before propagating their outcomes."""

import subprocess
import sys


apk = 'checked-apk/NoteLS-1.10.74-code97-cloud-debug-NOT-UPDATE.apk'
schema = 'app/schemas/com.notessync.app.data.local.AppDatabase/22.json'
checks = (
    ('audit_board_load_probe.py', 'board-load-api35'),
    ('audit_board_compare_deadline_probe.py', 'comparison-deadline-api35'),
)
results = {}
for script, folder in checks:
    check = subprocess.run([sys.executable, 'scripts/' + script, '--apk', apk,
                            '--schema-json', schema, '--output', 'audit-native-proof/' + folder], check=False)
    results[script] = check.returncode
print(results)
raise SystemExit(1 if any(results.values()) else 0)
