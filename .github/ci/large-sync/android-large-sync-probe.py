"""Exercise the complete signed Android and desktop transfer with disposable libraries."""

import argparse
from contextlib import closing
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import time

from live_hierarchy_probe import LiveHierarchy
import note_media_load_fixture as fixture
import release_note_media_load_probe as load
import release_settings_gc_probe as ui
from windows_port_phone_probe import tap_field, wait_invite


def launch_for_fixture(expected):
    for _ in range(3):
        load.stop_app()
        try:
            load.launch(expected)
        except load.LauncherDidNotRespond:
            continue
        except Exception:
            (ui.OUT / 'launch-failure.png').write_bytes(ui.adb('exec-out', 'screencap', '-p', binary=True))
            (ui.OUT / 'launch-crashes.txt').write_text(ui.adb('logcat', '-b', 'crash', '-d'))
            raise
        return
    raise AssertionError('Pixel Launcher interrupted all three NoteLS launch attempts')


def start_exchange(invite):
    ui.tap_when_ready('Синхронизация')
    ui.tap_when_ready('Ввести код вручную')
    form = ui.wait_for_control('Начать синхронизацию')
    tap_field(form, 0)
    ui.adb('shell', 'input', 'text', '10.0.2.2')
    form = ui.wait_for_root(ui.PACKAGE, lambda root: any(
        node.get('text') == '10.0.2.2' and ui.bounds(node) for node in root.iter()), description='address entered')
    tap_field(form, 1)
    entered = subprocess.run(['adb', 'shell', 'input', 'text', invite], capture_output=True, timeout=40)
    assert entered.returncode == 0, 'Pairing code entry failed'
    ui.adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    ui.tap_when_ready('Начать синхронизацию')


def wait_for_exchange(process, deadline):
    while time.monotonic() < deadline:
        if process.poll() not in (None, 0):
            raise AssertionError('The desktop peer reported a failed transfer')
        try:
            root = ui.tree()
        except AssertionError as error:
            if not ui.no_live_window(error):
                raise
        else:
            if root.get('root-package') == ui.PACKAGE:
                if ui.match_path(root, 'Готово') and any('NoteLS Linux' in n.get('text', '') for n in root.iter()):
                    ui.snapshot('phone-completed-exchange', expected_package=ui.PACKAGE, required_text='NoteLS Linux')
                    return
                assert not any('Не удалось завершить обмен' in n.get('text', '') or 'Время обмена истекло' in n.get('text', '')
                               for n in root.iter()), 'Android reported a failed transfer'
        time.sleep(3)
    raise AssertionError('Large transfer did not reach the Android completion screen')


def inspect_phone(output):
    load.stop_app()
    with tempfile.TemporaryDirectory(prefix='notels-large-sync-received-') as folder:
        with closing(load.read_after(Path(folder) / 'room')) as database:
            rows = database.execute('''SELECT count(*),sum(length(cast(content AS BLOB))),min(length(content)),max(length(content))
                FROM notes WHERE title GLOB 'DesktopLoad[0-9]*' AND NOT isDeleted AND NOT isPurged''').fetchone()
            assert rows == (68, 68 * 1024 * 1024, 512 * 1024, 512 * 1024), rows
            assert database.execute('SELECT count(*) FROM notes WHERE NOT isDeleted AND NOT isPurged').fetchone() == (10768,)
            assert fixture.catalog(database)['distinct_file_paths'] == 32_100
    (output / 'android-received.json').write_text(json.dumps({'notes': rows[0], 'bytes': rows[1]}, indent=2) + '\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--source', required=True)
    parser.add_argument('--sha256', required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    output = args.output.resolve()
    output.mkdir()
    ui.OUT = output
    assert hashlib.sha256(args.apk.read_bytes()).hexdigest() == args.sha256
    proof = ui.root_device()
    assert int(ui.adb('shell', 'getprop', 'ro.build.version.sdk')) == 35
    assert ui.adb('install', '-g', str(args.apk)).strip().endswith('Success')
    live = LiveHierarchy()
    try:
        live.prepare()
        ui.tree = live.tree
        launch_for_fixture(load.OS_TEXT)
        load.stop_app()
        with tempfile.TemporaryDirectory(prefix='notels-large-sync-seed-') as folder:
            seeded = load.seed_fixture(Path(folder))
        assert seeded['notes'] == seeded['tables'] == seeded['voice_notes'] == 10_700
        assert seeded['photos'] == 21_400 and seeded['device_files'] == 32_100
        (output / 'android-seed.json').write_text(json.dumps(seeded, indent=2) + '\n')
        launch_for_fixture(fixture.note_title(fixture.NOTE_COUNT))
        with tempfile.TemporaryDirectory(prefix='notels-large-sync-peer-') as folder, (output / 'desktop.log').open('w') as log:
            working = Path(folder)
            with subprocess.Popen([
                './gradlew', '-p', 'desktop', '-I',
                str(Path('.github/ci/large-sync/notels-large-peer-memory.gradle').resolve()),
                '-Dorg.gradle.jvmargs=-Xmx1152m', 'androidPeerTest', '--max-workers=2', '--console=plain', '--no-daemon',
            ], stdout=log, stderr=subprocess.STDOUT, env={**os.environ, 'NOTELS_PEER_EVIDENCE': folder}) as process:
                try:
                    invite = wait_invite(process, working / 'invite.txt')
                    started = time.monotonic()
                    start_exchange(invite)
                    wait_for_exchange(process, started + 25 * 60)
                    assert process.wait(timeout=120) == 0, 'Desktop validation did not complete'
                    desktop = json.loads((working / 'desktop-result.json').read_text())
                    wall_sync_s = round(time.monotonic() - started, 2)
                finally:
                    if process.poll() is None:
                        process.terminate()
                        try:
                            process.wait(timeout=15)
                        except subprocess.TimeoutExpired:
                            process.kill()
            (output / 'desktop-result.json').write_text(json.dumps(desktop, indent=2) + '\n')
        inspect_phone(output)
        result = {'status': 'success', 'source': args.source, 'apk_sha256': args.sha256, 'api': 35,
                  'qemu': proof['qemu_verified'], 'wall_sync_s': wall_sync_s}
        (output / 'result.json').write_text(json.dumps(result, indent=2) + '\n')
    finally:
        if live.temporary:
            live.temporary.cleanup()


if __name__ == '__main__':
    main()
