"""Exercise the complete signed Android and desktop transfer with disposable libraries."""

import argparse
from contextlib import closing
import hashlib
import json
import os
from pathlib import Path
import re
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
    try:
        entered = subprocess.run(['adb', 'shell', 'input', 'text', invite], capture_output=True, timeout=40)
    except subprocess.TimeoutExpired:
        raise AssertionError('Pairing code entry exceeded its deadline') from None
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


def require_room(connection, schema):
    assert connection.execute('PRAGMA user_version').fetchone() == (26,)
    assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (schema['identityHash'],)
    digest, = [row for row in connection.execute("PRAGMA table_info(attachments)") if row[1] == 'expectedSyncSha256']
    assert digest[2:5] == ('TEXT', 0, None), digest


def inspect_phone(output, schema, seeded):
    load.stop_app()
    with tempfile.TemporaryDirectory(prefix='notels-large-sync-received-') as folder:
        with closing(load.read_after(Path(folder) / 'room')) as database:
            require_room(database, schema)
            rows = database.execute('''SELECT count(*),sum(length(cast(content AS BLOB))),min(length(content)),max(length(content))
                FROM notes WHERE title GLOB 'DesktopLoad[0-9]*' AND NOT isDeleted AND NOT isPurged''').fetchone()
            assert rows == (68, 68 * 1024 * 1024, 512 * 1024, 512 * 1024), rows
            assert database.execute('SELECT count(*) FROM notes WHERE NOT isDeleted AND NOT isPurged').fetchone() == (10768,)
            assert fixture.catalog(database)['distinct_file_paths'] == 32_100
            groups = database.execute('''SELECT mimeType,sizeBytes,expectedSyncSha256,count(*)
                FROM attachments WHERE noteId BETWEEN 1 AND 10700
                GROUP BY mimeType,sizeBytes,expectedSyncSha256 ORDER BY mimeType,sizeBytes,expectedSyncSha256''').fetchall()
            assert groups == [(g['mime'], g['bytes'], g['sha256'], g['count']) for g in seeded['media_groups']]
    result = {'notes': rows[0], 'bytes': rows[1], 'runtime_room_version': 26, 'runtime_room_identity': schema['identityHash'],
              'retained_authoritative_rows': sum(row[3] for row in groups), 'retained_media_hash_groups': len(groups)}
    write_json(output / 'android-received.json', result)


def write_json(path, data):
    path.write_text(json.dumps(data, indent=2) + '\n', encoding='utf-8')


def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def verify_input(args):
    bound = json.loads(args.binding.read_text(encoding='utf-8'))
    assert bound['status'] == 'independent_input_verified_NOT_runtime_pass'
    assert bound['code'] == 114 and bound['version'] == '1.10.93' and bound['non_debuggable'] is True
    assert bound['room_version'] == 26 and bound['package'] == ui.PACKAGE and bound['verified_schemes'] == [2, 3]
    assert bound['source'] == subprocess.check_output(['git', 'rev-parse', 'HEAD'], text=True, timeout=15).strip()
    assert Path(bound['apk']).name == bound['apk']
    apk = args.checked / bound['apk']
    schema_path = args.checked / 'room-schema.json'
    assert sha256(apk) == bound['apk_sha256'] and sha256(schema_path) == bound['room_schema_sha256']
    schema = json.loads(schema_path.read_bytes())['database']
    assert schema['version'] == 26 and schema['identityHash'] == bound['room_identity']
    return bound, apk, schema


def verify_disposable_device():
    ui.adb('wait-for-device')
    devices = [line for line in ui.adb('devices').splitlines()[1:] if line.strip()]
    assert len(devices) == 1 and re.fullmatch(r'emulator-\d+\s+device', devices[0])
    proof = ui.root_device()
    assert proof['qemu_verified'] and proof['uid'] == 0
    assert ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip() == '35'
    assert ui.adb('shell', 'am', 'get-current-user').strip() == '0'
    packages = ui.adb('shell', 'pm', 'list', 'packages', '--user', '0', ui.PACKAGE)
    assert f'package:{ui.PACKAGE}' not in packages.splitlines(), 'Emulator already contains NoteLS'
    return proof


def installed_sha256():
    prefix, binary = ui.adb('shell', 'pm', 'path', ui.PACKAGE).strip().split(':', 1)
    assert prefix == 'package' and re.fullmatch(r'/data/app/[^\s]+/base\.apk', binary)
    return ui.adb('shell', 'sha256sum', binary).split()[0]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--binding', type=Path, required=True)
    parser.add_argument('--checked', type=Path, required=True)
    parser.add_argument('--heap-init', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    output = args.output.resolve()
    output.mkdir()
    ui.OUT = output
    bound, apk, schema = verify_input(args)
    proof = verify_disposable_device()
    assert ui.adb('install', '-g', str(apk)).strip().endswith('Success')
    assert installed_sha256() == bound['apk_sha256']
    live = LiveHierarchy()
    try:
        live.prepare()
        ui.tree = live.tree
        launch_for_fixture(load.OS_TEXT)
        load.stop_app()
        with tempfile.TemporaryDirectory(prefix='notels-large-sync-seed-') as folder:
            seeded = load.seed_fixture(Path(folder), lambda db: require_room(db, schema))
        assert seeded['notes'] == seeded['tables'] == seeded['voice_notes'] == 10_700
        assert seeded['photos'] == 21_400 and seeded['device_files'] == 32_100
        assert len(seeded['media_groups']) == 30 and seeded['hash_mode'] == 'authoritative'
        write_json(output / 'android-seed.json', seeded)
        launch_for_fixture(fixture.note_title(fixture.NOTE_COUNT))
        storage_before = load.app_size()
        pss_before = ui.pss_kib()
        with tempfile.TemporaryDirectory(prefix='notels-large-sync-peer-') as folder, (output / 'desktop.log').open('w') as log:
            working = Path(folder)
            (working / 'expected-media.tsv').write_text(''.join(
                f"{item['mime']}\t{item['bytes']}\t{item['sha256']}\t{item['count']}\n" for item in seeded['media_groups']
            ), encoding='utf-8')
            with subprocess.Popen([
                './gradlew', '-p', 'desktop', '-I', str(args.heap_init.resolve()),
                '-Dorg.gradle.jvmargs=-Xmx1152m', 'androidPeerTest', '--max-workers=2', '--console=plain', '--no-daemon',
            ], stdout=log, stderr=subprocess.STDOUT, env={**os.environ, 'NOTELS_PEER_EVIDENCE': folder}) as process:
                try:
                    invite = wait_invite(process, working / 'invite.txt')

                    def exchange():
                        started = time.monotonic()
                        start_exchange(invite)
                        wait_for_exchange(process, started + 25 * 60)
                        assert process.wait(timeout=120) == 0, 'Desktop validation did not complete'
                        desktop = json.loads((working / 'desktop-result.json').read_text(encoding='utf-8'))
                        return desktop, round(time.monotonic() - started, 2)

                    with load.ResourceMonitor(2) as monitor:
                        (desktop, wall_sync_s), resources = monitor.measure(exchange, collect_pss=True)
                finally:
                    if process.poll() is None:
                        process.terminate()
                        try:
                            process.wait(timeout=15)
                        except subprocess.TimeoutExpired:
                            process.kill()
            write_json(output / 'desktop-result.json', desktop)
        write_json(output / 'android-resources.json', {'cores': 2, 'scope': 'Android emulator during bulk exchange and Linux validation',
                   'before_pss': pss_before, 'exchange': resources, 'storage_before': storage_before, 'storage_after': load.app_size()})
        installed = installed_sha256()
        assert installed == bound['apk_sha256']
        inspect_phone(output, schema, seeded)
        result = {'status': 'success', 'source': bound['source'], 'apk_sha256': bound['apk_sha256'],
                  'installed_apk_sha256': installed,
                  'apk_kind': 'permanent_signed_release', 'signed_run_id': bound['signed_run_id'],
                  'signed_artifact_id': bound['artifact_id'], 'api': 35, 'qemu': proof['qemu_verified'],
                  'room': 26, 'hash_mode': seeded['hash_mode'], 'desktop_scope': 'common_linux_peer_jvm',
                  'wall_sync_s': wall_sync_s, 'rollback_tested': False, 'emulator_battery_measured': False}
        write_json(output / 'result.json', result)
    except Exception as error:
        write_json(output / 'failure.json', {'status': 'failed', 'exception_type': type(error).__name__})
        raise
    finally:
        if live.temporary:
            live.temporary.cleanup()


if __name__ == '__main__':
    main()
