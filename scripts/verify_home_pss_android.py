"""Compare settled home-screen PSS of exact signed releases in ABBA order."""

import argparse
import hashlib
import json
from pathlib import Path
import statistics
import tempfile
import time

from corrective_release_binding import require_schema
from drawing_input_probe import DrawingInput
from release_notebook_board_probe import start_notes
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


TITLE = 'MatchedHomeMemoryFixture'
NOTE_ID = '00000000-0000-0000-0000-000000001040'


def seed(folder):
    start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    database, remote, target = running.copy_database(folder)
    require_schema(database, 23)
    running.insert(database, 'notes', {
        'syncId': NOTE_ID, 'title': TITLE, 'content': 'Identical note in each installation',
        'createdAt': 1700000000000, 'updatedAt': 1700000000000,
    })
    replace_database(database, target, remote)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--previous', type=Path, required=True)
    parser.add_argument('--candidate', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    ui.OUT = args.output.resolve()
    ui.OUT.mkdir(exist_ok=True, parents=True)
    ui.root_device()
    assert ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip() == '35'
    hierarchy = DrawingInput()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    candidates = {'previous': args.previous, 'candidate': args.candidate}
    samples = []
    ui.adb('uninstall', ui.PACKAGE)
    for sequence, name in enumerate(('previous', 'candidate', 'candidate', 'previous')):
        ui.adb('install', '-g', candidates[name])
        with tempfile.TemporaryDirectory(prefix='notels-matched-home-memory-') as temp:
            seed(Path(temp))
        for iteration in range(3):
            ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
            start_notes()
            ui.wait_for_control(TITLE)
            immediate = ui.pss_kib()
            time.sleep(5)
            settled = ui.pss_kib()
            samples.append({'package': name, 'install_sequence': sequence, 'iteration': iteration,
                            'immediate': immediate, 'settled': settled})
        ui.adb('uninstall', ui.PACKAGE)
    report = {'api': 35, 'fixture': 'identical single-note Room 23 library per clean installation',
              'apks': {key: hashlib.sha256(apk.read_bytes()).hexdigest() for key, apk in candidates.items()},
              'settled_medians_kib': {key: statistics.median(
                  row['settled']['median_kib'] for row in samples if row['package'] == key) for key in candidates},
              'samples': samples}
    (ui.OUT / 'home-pss-abba.json').write_text(json.dumps(report, indent=2) + '\n')


if __name__ == '__main__':
    main()
