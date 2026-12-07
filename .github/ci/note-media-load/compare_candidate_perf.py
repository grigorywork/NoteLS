"""Compare two debug builds under the same seeded Android search and scroll workload."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import tempfile
import time

from live_hierarchy_probe import LiveHierarchy
import note_media_load_fixture as fixture
import release_note_media_load_probe as load
import release_scroll_media_probe as scroll
import release_settings_gc_probe as ui


SAMPLE = 5_350
PLAIN_MARKER = 'NotelsPlainSearchControl'


def seed_search_controls(folder):
    original = fixture.long_text

    def with_plain_marker(note):
        text = original(note)
        if note != SAMPLE:
            return text
        start = len(text) - 200
        return text[:start] + PLAIN_MARKER + text[start + len(PLAIN_MARKER):]

    fixture.long_text = with_plain_marker
    try:
        return load.seed_fixture(folder)
    finally:
        fixture.long_text = original


def search_short(term):
    root = ui.wait_for_control('Поиск заметок')
    if ui.match_path(root, 'Очистить'):
        ui.tap_when_ready('Очистить')
    ui.tap_when_ready('Поиск заметок')
    title = fixture.note_title(SAMPLE)
    submitted = time.monotonic()
    ui.adb('shell', 'input', 'text', term)

    def result_ready(root):
        return any(node.get('class') == 'android.widget.EditText' and node.get('text') == term
                   for node in root.iter()) and load.card_path(root, title)

    ui.wait_for_root(ui.PACKAGE, result_ready, seconds=50, description=title)
    return round((time.monotonic() - submitted) * 1000)


def install(apk):
    assert not ui.adb('shell', 'pm', 'list', 'packages', ui.PACKAGE).strip()
    result = subprocess.run(['adb', 'install', str(apk)], check=True, capture_output=True, text=True, timeout=120)
    assert result.stdout.strip().endswith('Success'), result.stdout


def compare_variant(apk, output, size, cores):
    ui.OUT = output
    output.mkdir()
    install(apk)
    with load.ResourceMonitor(cores) as monitor:
        load.measure_cold_launch(monitor, load.OS_TEXT)
    load.stop_app()
    with tempfile.TemporaryDirectory(prefix='notels-perf-compare-') as working:
        seeded = seed_search_controls(Path(working))
    trials, scrolls = [], []
    for index in range(3):
        scrolls.append(scroll.measure_round(output, f'scroll-{index+1}', size, cores))
        with load.ResourceMonitor(cores) as monitor:
            start = load.measure_cold_launch(monitor, fixture.note_title(fixture.NOTE_COUNT))
            title_ready, title = monitor.measure(lambda: search_short(fixture.note_title(SAMPLE)))
            end_ready, end = monitor.measure(lambda: search_short(fixture.tail_marker(SAMPLE)))
            plain_ready, plain = monitor.measure(lambda: search_short(PLAIN_MARKER))
        trial = {'start':start, 'title_search':title, 'text_search':end, 'plain_search':plain,
                 'title_from_input_ms':title_ready, 'text_from_input_ms':end_ready, 'plain_from_input_ms':plain_ready}
        trials.append(trial)
        print(output.name, index+1, json.dumps(trial), flush=True)
    load.stop_app()
    assert ui.adb('uninstall', ui.PACKAGE).strip() == 'Success'
    return {'fixture':seeded, 'searches':trials, 'scrolls':scrolls,
            'apk_sha256':hashlib.sha256(apk.read_bytes()).hexdigest()}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('baseline', 'candidate', 'output'):
        parser.add_argument('--'+name, type=Path, required=True)
    parser.add_argument('--baseline-sha', required=True)
    parser.add_argument('--candidate-sha', required=True)
    parser.add_argument('--candidate-source', required=True)
    args = parser.parse_args()
    ui.OUT = args.output
    ui.OUT.mkdir(parents=True, exist_ok=True)
    for apk, digest in ((args.baseline,args.baseline_sha),(args.candidate,args.candidate_sha)):
        assert hashlib.sha256(apk.read_bytes()).hexdigest() == digest
    assert args.baseline_sha != args.candidate_sha
    assert re.fullmatch(r'[a-f0-9]{40}', args.candidate_source)
    proof = ui.root_device()
    helper = LiveHierarchy()
    helper.prepare()
    ui.tree = helper.tree
    cores = len(re.findall(r'(?m)^cpu\d+\s', load.shell('cat /proc/stat')))
    size = list(map(int, re.findall(r'(\d+)x(\d+)', ui.adb('shell','wm','size'))[-1]))
    api = int(ui.adb('shell','getprop','ro.build.version.sdk').strip())
    report = {'candidate_source': args.candidate_source, 'cores': cores, 'display': size, 'api': api, 'root': proof, 'builds': {}}
    order = [('baseline',args.baseline),('candidate',args.candidate)]
    # Reverse the order on Android 15 to help expose warming or runner-order effects.
    if api == 35:
        order.reverse()
    report['order'] = [name for name, _ in order]
    try:
        for name, apk in order:
            report['builds'][name] = compare_variant(apk, args.output / name, size, cores)
        assert report['builds']['baseline']['fixture'] == report['builds']['candidate']['fixture']
        report['status'] = 'success'
    except Exception as error:
        report.update(status='failure', failure=str(error))
        if load.running.process_id():
            try:
                ui.snapshot('failure')
            except Exception:
                pass
        (args.output / 'logcat-crash.txt').write_text(ui.adb('shell', 'logcat', '-b', 'crash', '-d'))
        raise
    finally:
        (args.output / 'result.json').write_text(json.dumps(report, indent=2) + '\n')
        if helper.temporary:
            helper.temporary.cleanup()


if __name__ == '__main__':
    main()
