"""Measure two packages in the same disposable emulator with a matched note library."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import tempfile

import note_media_load_fixture as fixture
import release_home_performance_profile as profiles
import release_note_media_load_probe as load
import release_scroll_media_probe as scroll
import release_settings_gc_probe as ui
from compare_candidate_perf import PLAIN_MARKER, SAMPLE, install, search_short, seed_search_controls
from live_hierarchy_probe import LiveHierarchy


def profile(apk, output, size, cores, api):
    ui.OUT = output
    output.mkdir()
    install(apk)
    with load.ResourceMonitor(cores) as monitor:
        load.measure_cold_launch(monitor, load.OS_TEXT)
    load.stop_app()
    with tempfile.TemporaryDirectory(prefix='notels-paired-profile-') as folder:
        seeded = seed_search_controls(Path(folder))
    rounds = {'LIST': [], 'COMPACT': []}
    order = [('LIST','COMPACT'), ('COMPACT','LIST'), ('LIST','COMPACT')]
    if api == 35:
        order = [tuple(reversed(pair)) for pair in order]
    for trial, layouts in enumerate(order, 1):
        for layout in layouts:
            profiles.choose(layout)
            with load.ResourceMonitor(cores) as monitor:
                cold = load.measure_cold_launch(monitor, fixture.note_title(fixture.NOTE_COUNT))
                _, title = monitor.measure(lambda: search_short(fixture.note_title(SAMPLE)), collect_pss=True)
                letters_visible, letters = monitor.measure(lambda: search_short(PLAIN_MARKER), collect_pss=True)
            gesture = scroll.measure_round(output, f'{layout.lower()}-{trial}', size, cores, photos_expected=layout != 'COMPACT')
            result = {'cold_home': cold, 'title_search': title, 'letter_search': {**letters, 'visible_ms': letters_visible},
                      'scroll': gesture}
            rounds[layout].append(result)
            print(output.name, layout, trial, json.dumps(result), flush=True)
    load.stop_app()
    assert ui.adb('uninstall', ui.PACKAGE).strip() == 'Success'
    return {'fixture': seeded, 'rounds': rounds, 'order': order, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest()}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('baseline', 'candidate', 'output'):
        parser.add_argument('--' + name, type=Path, required=True)
    for name in ('baseline-sha', 'candidate-sha', 'candidate-source'):
        parser.add_argument('--' + name, required=True)
    parser.add_argument("--reverse-order", action="store_true")
    args = parser.parse_args()
    assert hashlib.sha256(args.baseline.read_bytes()).hexdigest() == args.baseline_sha
    assert hashlib.sha256(args.candidate.read_bytes()).hexdigest() == args.candidate_sha
    assert args.baseline_sha != args.candidate_sha and re.fullmatch(r'[0-9a-f]{40}', args.candidate_source)
    ui.OUT = args.output
    ui.OUT.mkdir(parents=True, exist_ok=True)
    root = ui.root_device()
    assert not ui.adb('shell', 'pm', 'list', 'packages', ui.PACKAGE).strip()
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    cores = len(re.findall(r'(?m)^cpu\d+\s', load.shell('cat /proc/stat')))
    size = list(map(int, re.findall(r'(\d+)x(\d+)', ui.adb('shell', 'wm', 'size'))[-1]))
    api = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    order = [('baseline', args.baseline), ('candidate', args.candidate)]
    if api == 35:
        order.reverse()
    if args.reverse_order:
        order.reverse()
    report = {'source': args.candidate_source, 'api': api, 'cores': cores, 'display': size, 'root': root,
              'order': [name for name, _ in order], 'builds': {}}
    try:
        for name, apk in order:
            report['builds'][name] = profile(apk, args.output / name, size, cores, api)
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
        (args.output / 'result.json').write_text(json.dumps(report, indent=2, ensure_ascii=False) + '\n')
        if hierarchy.temporary:
            hierarchy.temporary.cleanup()


if __name__ == '__main__':
    main()
