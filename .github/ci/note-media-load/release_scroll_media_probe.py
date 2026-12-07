"""Compare scrolling with full and smaller JPEG textures in the same seeded home list."""

import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import shlex
import subprocess
import tarfile
import tempfile
import time
import uuid

from PIL import Image

from live_hierarchy_probe import LiveHierarchy
import note_media_load_fixture as fixture
import release_note_media_load_probe as load
import release_settings_gc_probe as ui


TITLE = re.compile(r'StressNote(\d{5})')
METRICS = {
    'rendered': r'^Total frames rendered:\s*(\d+)',
    'late': r'^Janky frames:\s*(\d+)',
    'median_ms': r'^50th percentile:\s*(\d+)',
    'p95_ms': r'^95th percentile:\s*(\d+)',
    'ui_thread': r'^Number Slow UI thread:\s*(\d+)',
    'bitmap_uploads': r'^Number Slow bitmap uploads:\s*(\d+)',
    'draw_commands': r'^Number Slow issue draw commands:\s*(\d+)',
}


def titles(root):
    return [int(match[1]) for node in root.iter() if (match := TITLE.fullmatch(node.get('text', ''))) and ui.bounds(node)]


def thumbnail_is_loaded(root):
    return any(node.get('content-desc') == 'Фото заметки' and ui.bounds(node) for node in root.iter())


def measure_round(output, name, size, cores, photos_expected=True):
    for _ in range(3):
        load.stop_app()
        try:
            load.launch(fixture.note_title(fixture.NOTE_COUNT))
        except load.LauncherDidNotRespond:
            continue
        break
    else:
        raise AssertionError('Pixel Launcher interrupted all NoteLS launch attempts')
    before = ui.wait_for_root(ui.PACKAGE, lambda root: fixture.NOTE_COUNT in titles(root)
                              and thumbnail_is_loaded(root) == photos_expected, description='top of the configured list')
    width, height = size
    ui.adb('shell', 'dumpsys', 'gfxinfo', ui.PACKAGE, 'reset')
    counters_before = load.read_counters()
    started = time.monotonic()
    for _ in range(5):
        ui.adb('shell', 'input', 'swipe', width // 2, int(height * .75), width // 2, int(height * .32), 320)
    settled = ui.wait_for_root(ui.PACKAGE, lambda root: titles(root) and max(titles(root)) <= fixture.NOTE_COUNT - 4,
                               description='five gestures advanced the visible notes')
    elapsed = round(1000 * (time.monotonic() - started))
    raw = ui.adb('shell', 'dumpsys', 'gfxinfo', ui.PACKAGE)
    counters_after = load.read_counters()
    results = {key: int(match[1]) for key, pattern in METRICS.items() if (match := re.search(pattern, raw, re.MULTILINE))}
    assert results.keys() == METRICS.keys() and results['rendered'] >= 10, results
    (output / f'{name}-gfxinfo.txt').write_text(raw)
    ui.snapshot(name, expected_package=ui.PACKAGE)
    return {'gesture_count': 5, 'before': titles(before), 'after': titles(settled), 'elapsed_ms': elapsed,
            'cpu_scope': 'five input gestures, final fresh hierarchy and graphics counters',
            'cpu': load.cpu_delta(counters_before, counters_after, cores), **results}


def first_photo_path(number):
    return str(uuid.uuid5(fixture.MEDIA_NAMESPACE, f'attachment/{number}/0'))


def build_controls(folder):
    owner = ui.adb('shell', 'stat', '-c', '%u:%g', load.MEDIA_DIR).strip()
    assert re.fullmatch(r'\d+:\d+', owner) and owner != '0:0', owner
    uid, gid = map(int, owner.split(':'))
    full, small = folder / 'original.tar', folder / 'tiny.tar'
    with tarfile.open(full, 'w') as archive, tarfile.open(small, 'w') as control:
        for number in range(fixture.NOTE_COUNT - 31, fixture.NOTE_COUNT + 1):
            original = fixture.jpeg(768, 512, number % 12)
            with Image.open(io.BytesIO(original)) as image:
                image.thumbnail((96, 64))
                tiny = io.BytesIO()
                image.save(tiny, 'JPEG', quality=80)
            for storage, contents in ((archive, original), (control, tiny.getvalue())):
                item = tarfile.TarInfo(first_photo_path(number))
                item.size, item.uid, item.gid, item.mode = len(contents), uid, gid, 0o600
                storage.addfile(item, io.BytesIO(contents))
            if number == fixture.NOTE_COUNT:
                actual = ui.adb('shell','sha256sum',str(Path(load.MEDIA_DIR) / first_photo_path(number))).split()[0]
                assert hashlib.sha256(original).hexdigest() == actual
    return full, small


def replace_preview_jpegs(path):
    load.stop_app()
    load.transfer_to_device(path, 'tar -xf - -C ' + shlex.quote(load.MEDIA_DIR))
    ui.adb('shell', 'restorecon', '-R', load.MEDIA_DIR)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--source', required=True)
    parser.add_argument('--apk-sha256', required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    ui.OUT = args.output
    ui.OUT.mkdir(parents=True, exist_ok=True)
    sha = hashlib.sha256(args.apk.read_bytes()).hexdigest()
    assert sha == args.apk_sha256
    proof = ui.root_device()
    assert not ui.adb('shell', 'pm', 'list', 'packages', ui.PACKAGE).strip()
    output = subprocess.run(['adb', 'install', str(args.apk)], check=True, capture_output=True, text=True, timeout=120)
    assert output.stdout.strip().endswith('Success'), output.stdout
    helper = LiveHierarchy()
    helper.prepare()
    ui.tree = helper.tree
    cores = len(re.findall(r'(?m)^cpu\d+\s', load.shell('cat /proc/stat')))
    size = list(map(int, re.findall(r'(\d+)x(\d+)', ui.adb('shell','wm','size'))[-1]))
    api = int(ui.adb('shell','getprop','ro.build.version.sdk').strip())
    report = {'source': args.source, 'apk_sha256': sha, 'api': api, 'cores': cores, 'display': size, 'root': proof, 'rounds': {}}
    try:
        with load.ResourceMonitor(cores) as monitor:
            load.measure_cold_launch(monitor, load.OS_TEXT)
        load.stop_app()
        with tempfile.TemporaryDirectory(prefix='notels-scroll-') as working:
            working = Path(working)
            report['fixture'] = load.seed_fixture(working)
            full, small = build_controls(working)
            for phase, texture in [('first_original', None), ('small_preview', small), ('restored_original', full)]:
                if texture:
                    replace_preview_jpegs(texture)
                report['rounds'][phase] = []
                for trial in range(3):
                    result = measure_round(ui.OUT, f'{phase}-{trial + 1}', size, cores)
                    report['rounds'][phase].append(result)
                    print(phase, trial + 1, json.dumps(result), flush=True)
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
        (ui.OUT / 'result.json').write_text(json.dumps(report, indent=2) + '\n')
        if helper.temporary:
            helper.temporary.cleanup()


if __name__ == '__main__':
    main()
