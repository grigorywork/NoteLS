"""Profile signed NoteLS with four real home layouts and repeated literal lookups."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import tempfile
from xml.etree import ElementTree as ET

import note_media_load_fixture as fixture
import release_note_media_load_probe as load
import release_scroll_media_probe as scroll
import release_settings_gc_probe as ui
from compare_candidate_perf import PLAIN_MARKER, SAMPLE, install, search_short, seed_search_controls
from live_hierarchy_probe import LiveHierarchy


LAYOUTS = {'LIST': 'Список', 'GRID': 'Две колонки', 'COMPACT': 'Компактный список', 'BY_DAY': 'По дням'}


def choose(layout):
    load.stop_app()
    load.launch(fixture.note_title(fixture.NOTE_COUNT))
    ui.tap_when_ready('Вид заметок')
    ui.tap_when_ready(LAYOUTS[layout])
    ui.wait_for_control('Вид заметок')
    path = f'/data/data/{ui.PACKAGE}/shared_prefs/settings.xml'
    def selected(_root):
        raw = load.shell(f'if [ -s {path} ]; then cat {path}; fi').strip()
        return bool(raw) and any(text.text == layout for text in ET.fromstring(raw).findall("./string[@name='notes_layout']"))
    ui.wait_for_root(ui.PACKAGE, selected, description=f'{layout} committed to settings')


def save(output, report):
    (output / 'result.json').write_text(json.dumps(report, indent=2, ensure_ascii=False) + '\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--source', required=True)
    parser.add_argument('--apk-sha256', required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    digest = hashlib.sha256(args.apk.read_bytes()).hexdigest()
    assert digest == args.apk_sha256 and re.fullmatch(r'[a-f0-9]{40}', args.source)
    ui.OUT = args.output
    ui.OUT.mkdir(parents=True, exist_ok=True)
    proof = ui.root_device()
    install(args.apk)
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    cores = len(re.findall(r'(?m)^cpu\d+\s', load.shell('cat /proc/stat')))
    size = list(map(int, re.findall(r'(\d+)x(\d+)', ui.adb('shell', 'wm', 'size'))[-1]))
    api = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    orders = (('LIST', 'GRID', 'COMPACT', 'BY_DAY'), ('BY_DAY', 'COMPACT', 'GRID', 'LIST'),
              ('COMPACT', 'LIST', 'BY_DAY', 'GRID'))
    if api == 35:
        orders = tuple(tuple(reversed(order)) for order in orders)
    report = {'source': args.source, 'apk_sha256': digest, 'api': api, 'cores': cores, 'display': size,
              'root': proof, 'orders': orders, 'scroll': {layout: [] for layout in LAYOUTS}, 'search': []}
    try:
        with load.ResourceMonitor(cores) as monitor:
            load.measure_cold_launch(monitor, load.OS_TEXT)
        load.stop_app()
        with tempfile.TemporaryDirectory(prefix='notels-home-profile-') as folder:
            report['fixture'] = seed_search_controls(Path(folder))
        save(args.output, report)
        for trial, layouts in enumerate(orders, 1):
            for layout in layouts:
                choose(layout)
                result = scroll.measure_round(args.output, f'{layout.lower()}-{trial}', size, cores, layout != 'COMPACT')
                report['scroll'][layout].append(result)
                save(args.output, report)
                print(layout, trial, json.dumps(result), flush=True)
        choose('LIST')
        searches = (('title', fixture.note_title(SAMPLE)), ('tail_number', fixture.tail_marker(SAMPLE)),
                    ('tail_letters', PLAIN_MARKER))
        for trial in range(3):
            with load.ResourceMonitor(cores) as monitor:
                started = load.measure_cold_launch(monitor, fixture.note_title(fixture.NOTE_COUNT))
                result = {'cold_start': started}
                for label, term in (searches if trial % 2 == 0 else reversed(searches)):
                    elapsed, metrics = monitor.measure(lambda: search_short(term))
                    result[label] = {'visible_after_input_ms': elapsed, **metrics}
                report['search'].append(result)
            save(args.output, report)
        report['status'] = 'success'
    except Exception as error:
        report.update(status='failure', failure=str(error))
        if load.running.process_id():
            try:
                ui.snapshot('failure')
            except Exception:
                pass
        (ui.OUT / 'logcat-crash.txt').write_text(ui.adb('shell', 'logcat', '-b', 'crash', '-d'))
        raise
    finally:
        save(args.output, report)
        if hierarchy.temporary:
            hierarchy.temporary.cleanup()


if __name__ == '__main__':
    main()
