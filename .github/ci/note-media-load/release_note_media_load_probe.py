"""Exercise the signed Android app with 10,700 synthetic long notes and media."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shlex
import sqlite3
import subprocess
import tempfile
import threading
import time
import xml.etree.ElementTree as ET

from live_hierarchy_probe import LiveHierarchy
import note_media_load_fixture as fixture
import release_editor_find_probe as editor_find
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_share_files_probe import resolve_package


APP_DIR = f'/data/user/0/{ui.PACKAGE}'
MEDIA_DIR = APP_DIR + '/files/attachments'
CELL = 'Строка 1, столбец 1'
OS_TEXT = 'Новая заметка'
ROOM_SCHEMA_DIR = 'app/schemas/com.notessync.app.data.local.AppDatabase'
MIN_GUEST_FREE_KIB = 22 * 1024 * 1024


def tracked_room_schema(repository, source, version):
    if version < 1:
        raise ValueError('Room version must be positive')
    git = ['git', '-C', str(repository)]
    if subprocess.check_output([*git, 'cat-file', '-t', source], timeout=15).strip() != b'commit':
        raise ValueError('Expected an exact APK source commit')
    path = f'{ROOM_SCHEMA_DIR}/{version}.json'
    # git show reads the generated export from the claimed APK commit, never the working tree.
    encoded = subprocess.check_output([*git, 'show', f'{source}:{path}'], timeout=15)
    export = json.loads(encoded)
    database = export.get('database') if isinstance(export, dict) else None
    if not isinstance(database, dict) or export.get('formatVersion') != 1 or database.get('version') != version:
        raise ValueError(f'{path} is not a generated Room schema for version {version}')
    identity = database.get('identityHash')
    if not isinstance(identity, str) or re.fullmatch(r'[0-9a-f]{32}', identity) is None:
        raise ValueError(f'{path} has no valid Room identity hash')
    return {'version': version, 'identity_hash': identity, 'source_path': path,
            'export_sha256': hashlib.sha256(encoded).hexdigest()}


def require_bound_schema(connection, expected):
    version, = connection.execute('PRAGMA user_version').fetchone()
    if version != expected['version']:
        raise ValueError(f"APK Room version {version} does not match tracked version {expected['version']}")
    row = connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()
    identity = row[0] if row is not None else None
    if identity != expected['identity_hash']:
        raise ValueError(f"APK Room identity does not match tracked schema {expected['source_path']}")
    return {'version': version, 'identity_hash': identity}


def shell(command):
    return ui.adb('shell', command)


def read_counters():
    raw = shell(f'''cat /proc/uptime
head -n 1 /proc/stat
pid=$(pidof -s {ui.PACKAGE})
if [ -n "$pid" ] && [ -r /proc/$pid/stat ]; then
  cat /proc/$pid/stat 2>/dev/null || true
  awk '/^VmRSS:|^VmHWM:/ {{print}}' /proc/$pid/status 2>/dev/null || true
fi''')
    lines = raw.splitlines()
    uptime = float(lines[0].split()[0])
    aggregate = [int(value) for value in lines[1].split()[1:9]]
    result = {'uptime_s': uptime, 'total_cpu_ticks': sum(aggregate),
              'active_cpu_ticks': sum(aggregate[:3]) + sum(aggregate[5:]), 'pid': None}
    if len(lines) > 2 and re.match(r'^\d+ \(', lines[2]):
        pid = int(lines[2].split()[0])
        fields = lines[2].rsplit(') ', 1)[1].split()
        rss = next((int(line.split()[1]) for line in lines[3:] if line.startswith('VmRSS:')), None)
        peak = next((int(line.split()[1]) for line in lines[3:] if line.startswith('VmHWM:')), None)
        result.update(pid=pid, app_cpu_ticks=int(fields[11]) + int(fields[12]), rss_kib=rss, peak_rss_kib=peak)
    return result


def cpu_delta(before, after, cores):
    total = after['total_cpu_ticks'] - before['total_cpu_ticks']
    if not total or after['pid'] is None:
        return None
    if before['pid'] not in (None, after['pid']):
        return None
    process = after['app_cpu_ticks'] - before.get('app_cpu_ticks', 0)
    system = after['active_cpu_ticks'] - before['active_cpu_ticks']
    assert process >= 0 and system >= 0, (before, after)
    return {'app_ticks': process, 'system_ticks': total,
            'one_core_pct': round(process / total * cores * 100, 1),
            'whole_device_pct': round(process / total * 100, 1),
            'device_busy_pct': round(system / total * 100, 1)}


def device_cpu_frequency():
    value = shell('if command -v getconf >/dev/null 2>&1; then getconf CLK_TCK 2>/dev/null || true; fi').strip()
    return int(value) if re.fullmatch(r'[1-9][0-9]{0,4}', value) else None


class ResourceMonitor:
    def __init__(self, cores):
        self.cores = cores
        self.samples = []
        self.error = None
        self.stop = threading.Event()
        self.thread = threading.Thread(target=self.sample, daemon=True)

    def __enter__(self):
        self.thread.start()
        return self

    def __exit__(self, kind, value, trace):
        self.stop.set()
        self.thread.join(45)
        assert not self.thread.is_alive(), 'Resource sampler did not stop'
        if kind is None and self.error:
            raise self.error

    def sample(self):
        try:
            while not self.stop.is_set():
                self.samples.append(read_counters())
                self.stop.wait(.5)
        except Exception as error:
            self.error = error

    def measure(self, action, collect_pss=False):
        before = read_counters()
        started = time.monotonic()
        value = action()
        duration = round((time.monotonic() - started) * 1000)
        after = read_counters()
        assert after['pid'] is not None, 'NoteLS disappeared during the measured action'
        samples = [sample for sample in list(self.samples)
                   if before['uptime_s'] < sample['uptime_s'] < after['uptime_s'] and sample['pid'] == after['pid']]
        windows = [cpu_delta(first, last, self.cores) for first, last in zip(samples, samples[1:])]
        sampled_peak = max((item['one_core_pct'] for item in windows if item), default=None)
        rss_values = [sample.get('rss_kib') for sample in [*samples, after] if sample.get('rss_kib') is not None]
        report = {'elapsed_ms': duration, 'pid': after['pid'], 'cpu': cpu_delta(before, after, self.cores),
                  'peak_sampled_one_core_pct': sampled_peak, 'sample_count': len(samples),
                  'peak_sampled_rss_kib': max(rss_values, default=None), 'lifetime_peak_rss_kib': after.get('peak_rss_kib')}
        if collect_pss:
            report['pss'] = ui.pss_kib()
        return value, report


def app_size():
    raw = shell(f'du -sk {APP_DIR}; du -sk {APP_DIR}/databases; if test -d {MEDIA_DIR}; then du -sk {MEDIA_DIR}; fi')
    paths = {path: int(amount) for line in raw.splitlines() for amount, path in (line.split(None, 1),)}
    installed = ui.adb('shell', 'pm', 'path', ui.PACKAGE).splitlines()
    files = [line.removeprefix('package:') for line in installed]
    assert files and all(path.startswith('/data/app/') and path.endswith('.apk') for path in files), installed
    code_dirs = {str(Path(path).parent) for path in files}
    code_kib = sum(int(ui.adb('shell', 'du', '-sk', shlex.quote(path)).split()[0]) for path in code_dirs)
    free = shell('df -k /data').splitlines()[-1].split()
    return {'private_kib': paths[APP_DIR], 'database_dir_kib': paths[APP_DIR + '/databases'],
            'attachments_kib': paths.get(MEDIA_DIR, 0), 'installed_code_kib': code_kib,
            'total_app_kib': paths[APP_DIR] + code_kib, 'data_partition_used_kib': int(free[2]),
            'data_partition_available_kib': int(free[3])}


def installed_apk_digest(expected):
    line, = ui.adb('shell', 'pm', 'path', ui.PACKAGE).splitlines()
    assert line.startswith('package:/data/app/') and line.endswith('/base.apk'), line
    digest, _ = ui.adb('shell', 'sha256sum', shlex.quote(line.removeprefix('package:'))).split(maxsplit=1)
    assert digest == expected, 'The APK installed on the emulator has different bytes'
    return digest


def reset_battery_counters():
    ui.adb('shell', 'dumpsys', 'battery', 'unplug')
    ui.adb('shell', 'dumpsys', 'batterystats', '--reset')


def battery_report(output, name):
    uid = int(ui.adb('shell', 'stat', '-c', '%u', APP_DIR))
    assert 10_000 <= uid < 20_000, uid
    app_id = f'u0a{uid - 10_000}'
    plain = ui.adb('shell', 'dumpsys', 'batterystats', ui.PACKAGE)
    checkin = ui.adb('shell', 'dumpsys', 'batterystats', '--checkin', ui.PACKAGE)
    (output / f'{name}-batterystats.txt').write_text(plain)
    (output / f'{name}-batterystats-checkin.txt').write_text(checkin)
    energy = re.search(rf'(?im)^\s*(?:Uid\s+)?{app_id}:\s*([0-9.]+)(?:\s|$)', plain)
    traffic = None
    uid_events = []
    for line in checkin.splitlines():
        fields = line.split(',')
        if len(fields) < 4 or fields[1] != str(uid):
            continue
        if len(fields) >= 8 and fields[2:4] == ['l', 'nt'] and all(field.isdigit() for field in fields[4:8]):
            traffic = dict(zip(('mobile_rx_bytes', 'mobile_tx_bytes', 'wifi_rx_bytes', 'wifi_tx_bytes'),
                               map(int, fields[4:8])))
        if fields[3] in {'wl', 'wua', 'jb', 'sy', 'wr'}:
            uid_events.append({'scope': fields[2], 'event': fields[3], 'values': fields[4:]})
    return {'uid': uid, 'estimated_uid_mah': float(energy[1]) if energy else None,
            'network': traffic, 'reported_uid_events': uid_events}


def background_window(output, name, cores):
    serial = ui.adb('get-serialno').strip()
    assert re.fullmatch(r'emulator-\d+', serial), serial

    def device_command(deadline, *args):
        remaining = deadline - time.monotonic()
        assert remaining > 0, 'The emulator did not respond within the power check deadline'
        return subprocess.run(['adb', '-s', serial, *args], capture_output=True, text=True, timeout=remaining)

    def boot_identity(deadline):
        result = device_command(deadline, 'shell', 'getprop ro.kernel.qemu; id -u; cat /proc/sys/kernel/random/boot_id')
        result.check_returncode()
        qemu, uid, boot_id = result.stdout.splitlines()
        assert (qemu, uid) == ('1', '0') and re.fullmatch(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}', boot_id), result.stdout
        return boot_id

    original_boot_id = boot_identity(time.monotonic() + 40)
    reconnected = False
    reset_battery_counters()
    ui.adb('shell', 'input', 'keyevent', 'HOME')
    ui.adb('shell', 'input', 'keyevent', 'KEYCODE_SLEEP')

    def screen_off(checkpoint, deadline):
        nonlocal reconnected
        result = device_command(deadline, 'shell', 'dumpsys', 'power')
        if result.returncode and not reconnected and re.search(r'\bdevice offline\b', result.stderr, re.I):
            reconnected = True
            device_command(deadline, 'reconnect').check_returncode()
            device_command(deadline, 'wait-for-device').check_returncode()
            assert boot_identity(deadline) == original_boot_id, 'The emulator rebooted during the power check'
            print(f'ADB reconnected to the same emulator during {name}', flush=True)
            (output / f'{name}-adb-reconnect.json').write_text(json.dumps({
                'serial': serial, 'boot_id': original_boot_id, 'qemu_verified': True, 'uid': 0,
                'checkpoint': checkpoint,
            }, indent=2) + '\n')
            result = device_command(deadline, 'shell', 'dumpsys', 'power')
        if result.returncode:
            raise RuntimeError(f'Could not read emulator power state: {result.stderr.strip()}')
        return result.stdout if re.search(r'mWakefulness=Asleep|Display Power: state=OFF', result.stdout) else None

    readiness_deadline = time.monotonic() + 15
    power_before = running.wait(lambda: screen_off('before', readiness_deadline), 'Android did not enter screen-off state')
    (output / f'{name}-power-before.txt').write_text(power_before)
    before = read_counters()
    started = time.monotonic()
    # Avoid periodic adb polling while the screen is off.
    for _ in range(3):
        time.sleep(60)
    after = read_counters()
    measured_seconds = round(time.monotonic() - started, 2)
    power_after = screen_off('after', time.monotonic() + 40)
    assert power_after, 'The screen woke during the background test'
    (output / f'{name}-power-after.txt').write_text(power_after)
    stats = battery_report(output, name)
    memory = ui.pss_kib() if after['pid'] is not None else None
    ui.adb('shell', 'dumpsys', 'battery', 'reset')
    ui.adb('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP')
    ui.adb('shell', 'wm', 'dismiss-keyguard')
    last_wake = lambda value: re.search(r'mLastWakeTime=(\d+)', value)
    wake_before, wake_after = last_wake(power_before), last_wake(power_after)
    screen_woke = wake_before[1] != wake_after[1] if wake_before and wake_after else None
    return {'screen_off_seconds': measured_seconds, 'screen_wake_detected': screen_woke,
            'cpu': cpu_delta(before, after, cores),
            'pid_start': before['pid'], 'pid_end': after['pid'], 'rss_before_kib': before.get('rss_kib'),
            'rss_after_kib': after.get('rss_kib'), 'pss_after': memory,
            'process_peak_rss_kib': after.get('peak_rss_kib'), 'batterystats': stats}


def transfer_to_device(path, command):
    with path.open('rb') as binary:
        subprocess.run(['adb', 'shell', '-T', command], stdin=binary, check=True, timeout=360)


def copy_media_stream(connection, uid, gid, corpus):
    command = 'tar -xf - -C ' + shlex.quote(MEDIA_DIR)
    with subprocess.Popen(['adb', 'shell', '-T', command], stdin=subprocess.PIPE) as receiver:
        watchdog = threading.Timer(1_200, receiver.kill)
        watchdog.start()
        try:
            summary, document_digests = fixture.populate(connection, receiver.stdin, MEDIA_DIR, uid, gid, corpus)
            receiver.stdin.close()
            if receiver.wait():
                raise RuntimeError('Streaming the synthetic attachments into Android failed')
        except BaseException:
            receiver.kill()
            raise
        finally:
            watchdog.cancel()
    return summary, document_digests


def inventory_documents(digests, verify_contents=False):
    paths = [f'{MEDIA_DIR}/{file_id}' for file_id in digests]
    raw_paths = '\n'.join(paths) + '\n'
    command = "xargs -n 32 stat -c '%n|%s|%b|%B|%d|%i|%h|%F'"
    stats = subprocess.run(['adb', 'shell', '-T', command], input=raw_paths,
                           capture_output=True, text=True, check=True, timeout=90).stdout.splitlines()
    assert len(stats) == len(paths)
    inventory = {}
    inodes = set()
    for expected_path, row in zip(paths, stats):
        path, size, blocks, unit, device, inode, links, file_type = row.split('|')
        assert path == expected_path and file_type == 'regular file', row
        allocated = int(blocks) * int(unit)
        assert int(size) == fixture.DOCUMENT_BYTES and allocated >= int(size) and int(links) == 1, row
        assert (device, inode) not in inodes, 'Two synthetic documents share an inode'
        inodes.add((device, inode))
        inventory[Path(path).name] = {'bytes': int(size), 'allocated_bytes': allocated}
    if verify_contents:
        hashes = subprocess.run(['adb', 'shell', '-T', 'xargs -n 32 sha256sum'], input=raw_paths,
                                capture_output=True, text=True, check=True, timeout=900).stdout.splitlines()
        assert len(hashes) == len(paths)
        for expected_path, row in zip(paths, hashes):
            digest, path = row.split(maxsplit=1)
            file_id = Path(path).name
            assert path == expected_path and digest == digests[file_id], 'A load-test document changed'
            inventory[file_id]['sha256'] = digest
    return inventory


def seed_fixture(folder, expected_schema):
    assert not running.process_id()
    free = app_size()['data_partition_available_kib']
    assert free >= MIN_GUEST_FREE_KIB, f'Android /data has only {free} KiB free before seeding'
    connection, remote_db, local_db = running.copy_database(folder / 'room')
    try:
        room = require_bound_schema(connection, expected_schema)
        sql_owner = ui.adb('shell', 'stat', '-c', '%u:%g', remote_db).strip()
        assert re.fullmatch(r'\d+:\d+', sql_owner), sql_owner
        uid, gid = (int(value) for value in sql_owner.split(':'))
        corpus = fixture.make_corpus(folder)
        ui.adb('shell', 'mkdir', '-p', MEDIA_DIR)
        ui.adb('shell', 'chown', sql_owner, MEDIA_DIR)
        started = time.monotonic()
        summary, document_digests = copy_media_stream(connection, uid, gid, corpus)
        summary['seed_media_seconds'] = round(time.monotonic() - started, 2)
        summary['room_before_seed'] = room
        summary['audio_duration_range_ms'] = [min(d for _, d in corpus[1]), max(d for _, d in corpus[1])]
        manifest = fixture.document_rows(connection, MEDIA_DIR)
        connection.execute('PRAGMA wal_checkpoint(TRUNCATE)').fetchall()
    finally:
        connection.close()
    ui.adb('shell', 'restorecon', '-R', MEDIA_DIR)
    ui.adb('shell', 'sync')
    actual_files = int(shell(f'find {MEDIA_DIR} -type f | wc -l').strip())
    assert actual_files == summary['distinct_file_paths'], actual_files
    inventory = inventory_documents(document_digests)
    summary['document_allocated_bytes'] = sum(document['allocated_bytes'] for document in inventory.values())
    summary['device_files'] = actual_files
    summary['db_file_bytes'] = local_db.stat().st_size
    summary['guest_available_kib_before_seed'] = free
    assert not running.process_id()
    transfer_to_device(local_db, 'cat > ' + shlex.quote(remote_db))
    ui.adb('shell', 'rm', '-f', remote_db + '-wal', remote_db + '-shm')
    return summary, manifest, document_digests


def read_after(folder):
    assert not running.process_id()
    folder.mkdir()
    remote = APP_DIR + '/databases/notessync.db'
    local = folder / 'notessync.db'
    serial = ui.adb('get-serialno').strip()
    assert re.fullmatch(r'emulator-\d+', serial), serial

    def copy_from_stopped_emulator(*args, allow_missing=False):
        command = ['adb', '-s', serial, *map(str, args)]
        for attempt in range(2):
            result = subprocess.run(command, capture_output=True, text=True, timeout=360)
            if result.returncode == 0:
                return True
            if allow_missing and result.returncode == 1 and not result.stderr.strip():
                return False
            if attempt == 0 and re.search(r'\bdevice offline\b', result.stderr, re.I):
                subprocess.run(['adb', '-s', serial, 'wait-for-device'], check=True, timeout=40)
                assert ui.adb('-s', serial, 'shell', 'getprop', 'ro.kernel.qemu').strip() == '1'
                assert ui.adb('-s', serial, 'shell', 'id', '-u').strip() == '0'
                assert not running.process_id()
                print('ADB reconnected while copying the stopped fixture database', flush=True)
            else:
                raise RuntimeError(f'Could not copy the stopped fixture database: {result.stderr.strip()}')
        raise AssertionError('Database copy exhausted its transport attempts')

    copy_from_stopped_emulator('pull', remote, local)
    if copy_from_stopped_emulator('shell', 'test', '-s', remote + '-wal', allow_missing=True):
        copy_from_stopped_emulator('pull', remote + '-wal', str(local) + '-wal')
    return sqlite3.connect(local)


class LauncherDidNotRespond(Exception):
    pass


def launch(expected):
    status = ui.adb('shell', 'am', 'start', '-W', '-n', f'{ui.PACKAGE}/.MainActivity')
    assert re.search(r'(?m)^Status:\s*ok\s*$', status), status

    def app_ready(root):
        package = root.get('root-package')
        if package == 'android' and ui.match_path(root, "Pixel Launcher isn't responding"):
            close = next(node for node in root.iter() if node.get('resource-id') == 'android:id/aerr_close')
            ET.ElementTree(root).write(ui.OUT / f'emulator-launcher-anr-{time.monotonic_ns()}.xml', encoding='utf-8')
            tap_path((close,))
            raise LauncherDidNotRespond
        return package == ui.PACKAGE and ui.match_path(root, expected) is not None

    ui.wait_for_root(None, app_ready, seconds=30, description=expected)
    return {key: int(value) for key, value in re.findall(r'(?m)^(ThisTime|TotalTime|WaitTime):\s*(\d+)', status)}


def measure_cold_launch(monitor, expected):
    for _ in range(3):
        stop_app()
        try:
            start, use = monitor.measure(lambda: launch(expected), collect_pss=True)
        except LauncherDidNotRespond:
            continue
        return {'android_start_ms': start, **use}
    raise AssertionError('Pixel Launcher interrupted all three NoteLS launch attempts')


def path_matching(root, accepts, parents=()):
    for node in root:
        path = (*parents, node)
        if accepts(node):
            return path
        found = path_matching(node, accepts, path)
        if found:
            return found
    return None


def tap_path(path):
    target = next((node for node in reversed(path) if node.get('clickable') == 'true'), path[-1])
    x0, y0, x1, y1 = ui.bounds(target)
    ui.adb('shell', 'input', 'tap', (x0 + x1) // 2, (y0 + y1) // 2)


def card_path(root, title):
    return path_matching(root, lambda node: node.get('class') != 'android.widget.EditText'
                         and node.get('text') == title and ui.bounds(node) is not None)


def search(number, query):
    title = fixture.note_title(number)
    root = ui.wait_for_control('Поиск заметок')
    if ui.match_path(root, 'Очистить'):
        ui.tap_when_ready('Очистить')
    ui.tap_when_ready('Поиск заметок')
    ui.adb('shell', 'input', 'text', query)
    def result_ready(tree):
        query_applied = any(
            node.get('class') == 'android.widget.EditText' and node.get('text') == query
            for node in tree.iter()
        )
        return query_applied and card_path(tree, title)
    return ui.wait_for_root(ui.PACKAGE, result_ready, seconds=30, description=f'card {title} for {query}')


def two_photos():
    def found(root):
        return [ui.bounds(node) for node in root.iter() if node.get('content-desc') == 'Фото заметки' and ui.bounds(node)]
    root = ui.wait_for_root(ui.PACKAGE, lambda root: len(found(root)) == 2, description='two decoded note photos')
    return found(root)


def open_result(number, root):
    tap_path(card_path(root, fixture.note_title(number)))
    ui.wait_for_control('Дата в календаре')
    return two_photos()


def leave_note():
    def back_arrow(root):
        return path_matching(root, lambda node: node.get('content-desc') == 'Назад' and ui.bounds(node))
    root = ui.wait_for_root(ui.PACKAGE, back_arrow, description='editor navigation arrow')
    tap_path(back_arrow(root))
    ui.wait_for_control('Новая заметка')


def change_photo_width():
    ui.tap_when_ready('Размеры фото')
    ui.tap_when_ready('Уменьшить ширину')
    ui.wait_for_control('Ширина 90%')
    ui.snapshot('photo-width-while-editing', expected_package=ui.PACKAGE, required_text='Ширина 90%')
    ui.tap_when_ready('Готово')


def playback():
    show_attachments()
    ui.tap_when_ready('Воспроизвести аудио')
    progress = re.compile(r'^00:00:0[1-9] / 00:00:(?:0[89]|[12][0-9])$')
    def moving(root):
        return ui.match_path(root, 'Пауза') and next((node.get('text') for node in root.iter()
                                                    if progress.fullmatch(node.get('text', '')) and ui.bounds(node)), None)
    tree = ui.wait_for_root(ui.PACKAGE, moving, description='decoded audio advancing beyond zero')
    result = moving(tree)
    ui.snapshot('audio-progress', expected_package=ui.PACKAGE, required_text='Аудиозапись')
    ui.tap_when_ready('Пауза')
    ui.wait_for_control('Воспроизвести аудио')
    ui.adb('shell', 'input', 'keyevent', 'BACK')
    ui.wait_for_control('Дата в календаре')
    return result


def show_attachments():
    ui.tap_when_ready('Действия')
    ui.tap_when_ready('Вложения')


def export_document(number, expected_digest, monitor):
    filename = fixture.document_name(number)
    label = 'Действия с файлом ' + filename
    remote_copy = '/sdcard/Download/' + filename
    assert shell(f'test ! -e {shlex.quote(remote_copy)} && echo fresh').strip() == 'fresh'
    show_attachments()
    root, _, _ = ui.find(label, scroll=True)
    card = []
    for ancestor in reversed(ui.match_path(root, label)):
        if ui.match_path(ancestor, filename) and ui.match_path(ancestor, 'Открыть'):
            card = [node for node in ancestor.iter() if node.get('text', '').startswith('PDF · ')]
            break
    assert len(card) == 1 and re.search(r'\b15(?:[.,]0+)?\b', card[0].get('text', ''))
    ui.snapshot(f'document-{number:05d}', expected_package=ui.PACKAGE, required_text=filename)
    ui.tap_when_ready(label)
    picker = resolve_package('android.intent.action.CREATE_DOCUMENT',
                             '-c', 'android.intent.category.OPENABLE', '-t', fixture.DOCUMENT_MIME)
    assert picker in {'com.android.documentsui', 'com.google.android.documentsui'}, picker
    ui.tap_when_ready('Сохранить копию')
    root = ui.wait_for_root(picker, lambda tree: ui.match_path(tree, 'Show roots') or ui.match_path(tree, 'Downloads'),
                            description='Android document destination')
    roots = ui.match_path(root, 'Show roots')
    if roots:
        tap_path(roots)

    def downloads_row(tree):
        drawer = next((node for node in tree.iter() if node.get('resource-id', '').endswith(':id/roots_list')
                       and ui.bounds(node)), None)
        return ui.match_path(drawer, 'Downloads') if drawer is not None else None

    root = ui.wait_for_root(picker, downloads_row, description='Downloads destination in the drawer')
    tap_path(downloads_row(root))

    def save_button(tree):
        if downloads_row(tree):
            return None
        named_field = any(node.get('resource-id', '').endswith(':id/title')
                          and node.get('class') == 'android.widget.EditText'
                          and node.get('text') in {filename, Path(filename).stem} for node in tree.iter())
        if not named_field:
            return None
        return path_matching(tree, lambda node: node.get('resource-id', '').endswith(':id/button1')
                             and node.get('text', '').casefold() == 'save'
                             and node.get('enabled') == 'true' and ui.bounds(node))

    root = ui.wait_for_root(picker, save_button, description='enabled Save for the expected document name')
    pid_before_save = int(running.process_id() or 0)
    assert pid_before_save > 0, 'NoteLS disappeared while Android selected the export destination'

    def save_and_wait():
        tap_path(save_button(root))
        ui.wait_for_root(ui.PACKAGE, lambda tree: ui.match_path(tree, label) or ui.match_path(tree, 'Дата в календаре'),
                         description='NoteLS after selecting the destination')
        quoted = shlex.quote(remote_copy)
        size = f"test -f {quoted} && stat -c '%s' {quoted} || true"
        running.wait(lambda: shell(size).strip() == str(fixture.DOCUMENT_BYTES),
                     'The full 15 MB document was not exported', seconds=30)

    _, resources = monitor.measure(save_and_wait, collect_pss=True)
    digest = ui.adb('shell', 'sha256sum', remote_copy).split()[0]
    assert digest == expected_digest
    pid_after_checksum = int(running.process_id() or 0)
    assert resources['pid'] == pid_before_save == pid_after_checksum, 'NoteLS restarted or closed during the SAF copy'
    ui.adb('shell', 'rm', '-f', remote_copy)
    root = ui.wait_for_root(ui.PACKAGE, lambda tree: ui.match_path(tree, label) or ui.match_path(tree, 'Дата в календаре'),
                            description='editor or attachment sheet after export')
    if ui.match_path(root, 'Дата в календаре') is None:
        ui.adb('shell', 'input', 'keyevent', 'BACK')
    ui.wait_for_control('Дата в календаре')
    pid_after_editor = int(running.process_id() or 0)
    assert pid_after_editor == pid_before_save, 'The same NoteLS process did not return to the editor after export'
    return {'name': filename, 'bytes': fixture.DOCUMENT_BYTES, 'sha256': digest, 'picker_package': picker,
            'pid_before_save': pid_before_save, 'pid_after_checksum': pid_after_checksum, 'pid_after_editor': pid_after_editor,
            **resources}


def find_tail(number):
    editor_find.open_find()
    marker = fixture.tail_marker(number)
    ui.adb('shell', 'input', 'text', marker)
    def opened(root):
        return ui.match_path(root, '1 / 1') and any(
            node.get('class') == 'android.widget.EditText' and marker in node.get('text', '')
            and node.get('text') != marker and ui.bounds(node) for node in root.iter())
    ui.wait_for_root(ui.PACKAGE, opened, seconds=30, description='matching text at the end of the document')
    ui.snapshot('find-end-of-long-note', expected_package=ui.PACKAGE, required_text='1 / 1')
    ui.tap_when_ready('Закрыть поиск')
    return marker


def show_table():
    ui.tap_when_ready('Таблица')
    ui.tap_when_ready('Таблица 3 × 3 · 1')
    ui.wait_for_control(CELL)


def edit_cell(number):
    show_table()
    ui.tap_when_ready(CELL)
    ui.adb('shell', 'input', 'keyevent', 'KEYCODE_MOVE_END')
    ui.adb('shell', 'input', 'text', 'LoadEdited')
    value = f'Cell{number:05d}LoadEdited'
    ui.wait_for_control(value)
    ui.snapshot('inline-table-edited', expected_package=ui.PACKAGE, required_text=value)
    return value


def scrolling(output):
    size = [int(value) for value in re.findall(r'\d+', ui.adb('shell', 'wm', 'size'))][-2:]
    ui.adb('shell', 'dumpsys', 'gfxinfo', ui.PACKAGE, 'reset')
    roots = set()
    for _ in range(5):
        ui.adb('shell', 'input', 'swipe', size[0] // 2, int(size[1] * .75), size[0] // 2, int(size[1] * .32), 320)
        tree = ui.wait_for_root(ui.PACKAGE, lambda root: any(re.fullmatch(r'StressNote\d{5}', n.get('text', ''))
                                                             and ui.bounds(n) for n in root.iter()), description='visible notes after swipe')
        roots.update(n.get('text') for n in tree.iter() if re.fullmatch(r'StressNote\d{5}', n.get('text', '')) and ui.bounds(n))
    assert len(roots) >= 5, roots
    raw = ui.adb('shell', 'dumpsys', 'gfxinfo', ui.PACKAGE)
    (output / 'scroll-gfxinfo.txt').write_text(raw)
    patterns = {
        'frames': r'^Total frames rendered:\s*(\d+)',
        'janky_frames': r'^Janky frames:\s*(\d+)',
        'p50_frame_ms': r'^50th percentile:\s*(\d+)ms',
        'p95_frame_ms': r'^95th percentile:\s*(\d+)ms',
    }
    timings = {key: int(match[1]) if (match := re.search(pattern, raw, re.M)) else None
               for key, pattern in patterns.items()}
    return {'gestures': 5, 'different_cards_seen': len(roots), **timings}


def stop_app():
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    assert not running.process_id()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--source', required=True)
    parser.add_argument('--apk-sha256', required=True)
    parser.add_argument('--schema-repository', type=Path, required=True,
                        help='Local Git checkout containing the exact APK source commit and generated Room schema')
    parser.add_argument('--room-version', type=int, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    if re.fullmatch(r'[a-f0-9]{40}', args.source) is None:
        parser.error('--source must be the exact 40-digit Git SHA')
    if re.fullmatch(r'[a-f0-9]{64}', args.apk_sha256) is None:
        parser.error('--apk-sha256 must be the verified 64-digit APK digest')
    actual_sha = hashlib.sha256(args.apk.read_bytes()).hexdigest()
    if args.apk_sha256 != actual_sha:
        parser.error('APK SHA-256 does not match the expected digest')
    expected_schema = tracked_room_schema(args.schema_repository, args.source, args.room_version)
    ui.OUT = args.output
    ui.OUT.mkdir(parents=True, exist_ok=True)
    ui.root_device()
    assert ui.adb('shell', 'pm', 'list', 'packages', ui.PACKAGE).strip() == '', 'Disposable emulator must start without NoteLS'
    result = subprocess.run(['adb', 'install', str(args.apk)], check=True, capture_output=True, text=True, timeout=120)
    assert result.stdout.strip().endswith('Success'), result.stdout
    helper = LiveHierarchy()
    helper.prepare()
    ui.tree = helper.tree
    cores = len(re.findall(r'(?m)^cpu\d+\s', shell('cat /proc/stat')))
    ram_kib = int(re.search(r'(?m)^MemTotal:\s+(\d+)', shell('cat /proc/meminfo'))[1])
    api = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    fingerprint = ui.adb('shell', 'getprop', 'ro.build.fingerprint').strip()
    assert cores >= 1 and ram_kib > 0 and fingerprint
    report = {'status': 'in_progress', 'source': args.source, 'apk_sha256': actual_sha, 'apk_bytes': args.apk.stat().st_size,
              'installed_apk_before': installed_apk_digest(actual_sha),
              'expected_room_schema': expected_schema,
              'device': {'api': api, 'online_cores': cores, 'ram_kib': ram_kib, 'fingerprint': fingerprint,
                         'cpu_ticks_per_second': device_cpu_frequency()},
              'empty_cold': [], 'loaded_cold': [], 'operations': {}}

    def write_report():
        (args.output / 'result.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n')

    try:
        reset_battery_counters()
        with ResourceMonitor(cores) as monitor:
            for _ in range(3):
                report['empty_cold'].append(measure_cold_launch(monitor, OS_TEXT))
        report['empty_foreground_battery'] = battery_report(args.output, 'empty-foreground')
        report['empty_storage'] = app_size()
        report['empty_background'] = background_window(args.output, 'empty-background', cores)
        stop_app()
        with tempfile.TemporaryDirectory(prefix='notels-media-load-') as folder:
            private = Path(folder)
            report['fixture'], document_manifest, document_digests = seed_fixture(private, expected_schema)
            print('FIXTURE_READY', json.dumps(report['fixture']), flush=True)
        report['seeded_storage'] = app_size()
        write_report()
        top = fixture.note_title(fixture.NOTE_COUNT)
        reset_battery_counters()
        with ResourceMonitor(cores) as monitor:
            for _ in range(3):
                report['loaded_cold'].append(measure_cold_launch(monitor, top))
            ui.snapshot('populated-first-screen', expected_package=ui.PACKAGE, required_text=top)
            detail, use = monitor.measure(lambda: scrolling(args.output), collect_pss=True)
            report['operations']['scroll_list'] = {**detail, **use}
            ui.snapshot('populated-after-scroll', expected_package=ui.PACKAGE)
            for number in fixture.SAMPLE_NOTES:
                sample = report['operations'].setdefault(str(number), {})
                card, sample['search_title'] = monitor.measure(lambda: search(number, fixture.note_title(number)), collect_pss=True)
                if number == 5_350:
                    card, sample['search_tail'] = monitor.measure(lambda: search(number, fixture.tail_marker(number)), collect_pss=True)
                    card, sample['search_tail_letters'] = monitor.measure(
                        lambda: search(number, fixture.LETTER_SEARCH_MARKER), collect_pss=True)
                photos, sample['open_with_two_photos'] = monitor.measure(lambda: open_result(number, card), collect_pss=True)
                sample['decoded_photo_bounds'] = photos
                ui.snapshot(f'note-{number:05d}-photos', expected_package=ui.PACKAGE)
                if number == 5_350:
                    _, sample['find_inside_long_note'] = monitor.measure(lambda: find_tail(number), collect_pss=True)
                    leave_note()
                    open_result(number, search(number, fixture.note_title(number)))
                    _, sample['audio_playback'] = monitor.measure(playback, collect_pss=True)
                    _, sample['edit_photo_width'] = monitor.measure(change_photo_width)
                    value, sample['edit_inline_table'] = monitor.measure(lambda: edit_cell(number), collect_pss=True)
                    leave_note()
                    reopened, sample['reopen_edited_note'] = monitor.measure(
                        lambda: open_result(number, search(number, fixture.note_title(number))), collect_pss=True)
                    width = lambda box: box[2] - box[0]
                    assert abs(width(reopened[0]) - .90 * width(photos[0])) <= 3
                    assert width(reopened[1]) == width(photos[1])
                    show_table()
                    ui.wait_for_control(value)
                    ui.snapshot('edited-note-reopened', expected_package=ui.PACKAGE, required_text=value)
                    sample['edited_table_value'] = value
                leave_note()
                write_report()
        report['loaded_foreground_battery'] = battery_report(args.output, 'loaded-foreground')
        report['used_storage'] = app_size()
        report['loaded_background'] = background_window(args.output, 'loaded-background', cores)
        with ResourceMonitor(cores) as monitor:
            measure_cold_launch(monitor, top)
            for number in (fixture.LETTER_SEARCH_SAMPLE, fixture.NOTE_COUNT):
                open_result(number, search(number, fixture.note_title(number)))
                digest = document_digests[fixture.attachment_id(number, 3)]
                report['operations'][str(number)]['export_document'] = export_document(number, digest, monitor)
                leave_note()
                write_report()
        stop_app()
        report['installed_apk_after'] = installed_apk_digest(actual_sha)
        with tempfile.TemporaryDirectory(prefix='notels-media-after-') as directory:
            connection = read_after(Path(directory) / 'room')
            try:
                report['room_after_workload'] = require_bound_schema(connection, expected_schema)
                after = fixture.catalog(connection, MEDIA_DIR)
                assert all(after[key] == report['fixture'][key] for key in after)
                assert document_manifest == fixture.document_rows(connection, MEDIA_DIR)
                hashes = {}
                for number in fixture.SAMPLE_NOTES:
                    title, text, table = connection.execute('SELECT title,content,tablesData FROM notes WHERE id=?', (number,)).fetchone()
                    assert title == fixture.note_title(number) and text == fixture.long_text(number)
                    hashes[number] = hashlib.sha256(text.encode()).hexdigest()
                    if number == 5_350:
                        assert json.loads(table)['blocks'][0]['cells'][0][0] == report['operations'][str(number)]['edited_table_value']
                        assert connection.execute('SELECT displayWidthDp,displayHeightDp FROM attachments WHERE noteId=? AND mimeType=? ORDER BY id',
                                                  (number, 'image/jpeg')).fetchall() == [(216, 162), (240, 180)]
                report['sample_body_sha256'] = hashes
            finally:
                connection.close()
        assert int(shell(f'find {MEDIA_DIR} -type f | wc -l')) == report['fixture']['distinct_file_paths']
        verified = inventory_documents(document_digests, verify_contents=True)
        documents = []
        for number, title, note_id, file_id, path, name, _ in document_manifest:
            documents.append({'note': number, 'title': title, 'note_sync_id': note_id, 'file_sync_id': file_id,
                              'basename': Path(path).name, 'name': name, **verified[file_id]})
        proof = (json.dumps(documents, separators=(',', ':'), ensure_ascii=False) + '\n').encode()
        (args.output / 'documents.json').write_bytes(proof)
        report['document_proof'] = {'file': 'documents.json', 'sha256': hashlib.sha256(proof).hexdigest(),
                                    'verified': len(documents),
                                    'allocated_bytes': sum(entry['allocated_bytes'] for entry in documents)}
        report['status'] = 'success'
        write_report()
        print(json.dumps(report, ensure_ascii=False, indent=2))
    except Exception as error:
        report.update(status='failure', failure=str(error))
        write_report()
        if running.process_id():
            try:
                ui.snapshot('failure')
            except Exception:
                pass
        (args.output / 'logcat-crash.txt').write_text(ui.adb('shell', 'logcat', '-b', 'crash', '-d'))
        raise
    finally:
        ui.adb('shell', 'dumpsys', 'battery', 'reset')
        if helper.temporary:
            helper.temporary.cleanup()


if __name__ == '__main__':
    main()
