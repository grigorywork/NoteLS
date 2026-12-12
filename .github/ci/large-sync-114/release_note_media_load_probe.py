"""Fixture seeding, launcher guards and Android resource sampling from the code 113 diagnostic."""

from pathlib import Path
import re
import shlex
import sqlite3
import subprocess
import threading
import time
import xml.etree.ElementTree as ET

import note_media_load_fixture as fixture
import release_running_task_probe as running
import release_settings_gc_probe as ui


APP_DIR = f'/data/user/0/{ui.PACKAGE}'
MEDIA_DIR = APP_DIR + '/files/attachments'
OS_TEXT = 'Новая заметка'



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


def transfer_to_device(path, command):
    with path.open('rb') as binary:
        subprocess.run(['adb', 'shell', '-T', command], stdin=binary, check=True, timeout=360)


def seed_fixture(folder, validate_schema):
    assert not running.process_id()
    connection, remote_db, local_db = running.copy_database(folder / 'room')
    tar_file = folder / 'attachments.tar'
    try:
        validate_schema(connection)
        sql_owner = ui.adb('shell', 'stat', '-c', '%u:%g', remote_db).strip()
        assert re.fullmatch(r'\d+:\d+', sql_owner), sql_owner
        uid, gid = (int(value) for value in sql_owner.split(':'))
        corpus = fixture.make_corpus(folder)
        summary = fixture.populate(connection, tar_file, MEDIA_DIR, uid, gid, corpus, authoritative=True)
        summary['audio_duration_range_ms'] = [min(d for _, d in corpus[1]), max(d for _, d in corpus[1])]
        completed = connection.execute('PRAGMA wal_checkpoint(TRUNCATE)').fetchone()
        assert completed is not None and completed[0] == 0, completed
    finally:
        connection.close()
    ui.adb('shell', 'mkdir', '-p', MEDIA_DIR)
    ui.adb('shell', 'chown', sql_owner, MEDIA_DIR)
    transfer_to_device(tar_file, 'tar -xf - -C ' + shlex.quote(MEDIA_DIR))
    ui.adb('shell', 'restorecon', '-R', MEDIA_DIR)
    actual_files = int(shell(f'find {MEDIA_DIR} -type f | wc -l').strip())
    assert actual_files == summary['distinct_file_paths'], actual_files
    summary['device_files'] = actual_files
    summary['db_file_bytes'] = local_db.stat().st_size
    assert not running.process_id()
    transfer_to_device(local_db, 'cat > ' + shlex.quote(remote_db))
    ui.adb('shell', 'rm', '-f', remote_db + '-wal', remote_db + '-shm')
    return summary


def read_after(folder):
    assert not running.process_id()
    folder.mkdir()
    remote = APP_DIR + '/databases/notessync.db'
    local = folder / 'notessync.db'
    subprocess.run(['adb', 'pull', remote, local], check=True, timeout=360, capture_output=True)
    if subprocess.run(['adb', 'shell', 'test', '-s', remote + '-wal'], capture_output=True).returncode == 0:
        subprocess.run(['adb', 'pull', remote + '-wal', str(local) + '-wal'], check=True, timeout=360, capture_output=True)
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


def tap_path(path):
    target = next((node for node in reversed(path) if node.get('clickable') == 'true'), path[-1])
    x0, y0, x1, y1 = ui.bounds(target)
    ui.adb('shell', 'input', 'tap', (x0 + x1) // 2, (y0 + y1) // 2)


def stop_app():
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    assert not running.process_id()
