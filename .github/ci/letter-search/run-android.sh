#!/usr/bin/env bash
set -euo pipefail

api="$1"
fixture="$RUNNER_TEMP/letter-search"
remote=/data/local/tmp/notels-letter-search
mkdir -p letter-search-proof
PYTHONPATH=scripts python3 -c 'from pathlib import Path; import release_settings_gc_probe as ui; ui.OUT = Path("letter-search-proof"); ui.root_device()'
adb shell mkdir "$remote"
adb push "$fixture/letter-search.jar" "$remote/probe.jar"
adb push "$fixture/fixture.gz" "$remote/fixture.gz"
timeout 720 adb shell "CLASSPATH=$remote/probe.jar app_process /system/bin LetterSearchProbe $remote/fixture.gz $remote/probe.sqlite" | tee letter-search-proof/runner.log

python3 - "$api" "$fixture/fixture.gz" <<'PY'
import hashlib
import json
from pathlib import Path
import sys

output = Path('letter-search-proof')
raw = (output / 'runner.log').read_text()
line, = [line for line in raw.splitlines() if line.startswith('{')]
result = json.loads(line)
assert result['api'] == int(sys.argv[1]) and result['fingerprint']
assert result['original_bytes'] > 500_000_000 and result['index_bytes'] > 0 and result['index_ms'] > 0
assert result['queries']['NotelsPlainSearchControl']['matches'] in (1, 2)
assert result['queries']['Тестуникальность']['matches'] in (1, 2, 3)
assert result['queries']['Таблица помогает']['matches'] == 10_700
assert result['queries']['несуществующееслово']['matches'] == 0
assert not result['queries']['KЭ']['used_index']
result.update(database='Android framework SQLite on a disposable emulator', app_apk=False,
              index_tokenizer='packed-code-points', cursor_page_size=12,
              fixture_sha256=hashlib.sha256(Path(sys.argv[2]).read_bytes()).hexdigest())
(output / 'result.json').write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n')
PY

adb shell ls -la "$remote" > letter-search-proof/disposable-files-before-cleanup.txt
adb shell rm -r "$remote"
