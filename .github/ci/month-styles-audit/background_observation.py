"""Controlled screen-off observation on a disposable Android emulator.

The caller binds its verified APK and public widget host before each observation.
No idle seconds contribute to the active scenario ledger.
"""

import argparse
import csv
import io
import json
from pathlib import Path
import re
import subprocess
import time


PACKAGE = 'com.notessync.app'
REPORTED = {'cpu', 'wl', 'wua', 'jb', 'sy', 'wr'}
SCREEN_OFF = re.compile(r'^\s*mWakefulness=Asleep\s*$', re.M)
SCREEN_STABLE = re.compile(r'^\s*mWakefulnessChanging=false\s*$', re.M)
LAST_WAKE = re.compile(r'\bmLastWakeTime\s*=\s*(\d+)')
MONTH_PROVIDER = re.compile(r'\bprovider=ProviderId\{[^\n]*cmp:ComponentInfo\{com\.notessync\.app/'
                            r'(?:com\.notessync\.app)?\.widget\.CalendarWidgetProvider\}\}')


def adb(*args):
    return subprocess.check_output(['adb', 'shell', *args], text=True, timeout=30)


def wait_asleep(adb_call):
    deadline = time.monotonic() + 15
    while time.monotonic() < deadline:
        value = adb_call('dumpsys', 'power')
        if SCREEN_OFF.search(value) and SCREEN_STABLE.search(value):
            return value
        time.sleep(.2)
    raise AssertionError('Fresh screen-off state missing within 15 seconds')


def uid_events(raw, uid):
    return [dict(scope=row[2], event=row[3], values=row[4:])
            for row in csv.reader(io.StringIO(raw)) if len(row) >= 4 and row[1] == str(uid) and row[3] in REPORTED]


def bound_month_ids(raw):
    section = re.search(r'^Widgets:\s*\n(.*?)^Hosts:', raw, re.M | re.S)
    assert section is not None, 'Unknown actual appwidget dump format'
    blocks = re.split(r'^ *\[\d+\] id=(\d+)\s*\n', section[1], flags=re.M)
    ids = sorted(int(widget_id) for widget_id, body in zip(blocks[1::2], blocks[2::2]) if MONTH_PROVIDER.search(body))
    assert len(set(ids)) == len(ids), 'Duplicate month widget IDs'
    return ids


def observe(output, seconds, expected_widgets, adb_call=adb):
    if seconds < 180 or expected_widgets < 0:
        raise ValueError('Require a matching controlled observation of at least 180 seconds')
    output.mkdir(parents=True, exist_ok=False)
    assert adb_call('getprop', 'ro.kernel.qemu').strip() == '1', 'Disposable emulator only'
    api = int(adb_call('getprop', 'ro.build.version.sdk').strip())
    assert api in {28, 35}
    fingerprint = adb_call('getprop', 'ro.build.fingerprint').strip()
    uid = int(adb_call('stat', '-c', '%u', '/data/user/0/' + PACKAGE))
    assert 10_000 <= uid < 20_000, 'UID must be the installed owner-user NoteLS process'

    for service in ('alarm', 'jobscheduler'):
        (output / (service + '-before.txt')).write_text(adb_call('dumpsys', service))
    mounts = adb_call('dumpsys', 'appwidget')
    (output / 'appwidget-before.txt').write_text(mounts)
    initial_ids = bound_month_ids(mounts)
    assert len(initial_ids) == expected_widgets, (expected_widgets, initial_ids)
    try:
        adb_call('dumpsys', 'battery', 'unplug')
        adb_call('dumpsys', 'batterystats', '--reset')
        adb_call('input', 'keyevent', 'HOME')
        adb_call('input', 'keyevent', 'KEYCODE_SLEEP')
        before = wait_asleep(adb_call)
        (output / 'power-before.txt').write_text(before)
        baseline = adb_call('dumpsys', 'batterystats', '--checkin', PACKAGE)
        (output / 'uid-before.txt').write_text(baseline)
        start = time.monotonic()
        # A controlled interval, with no adb polling or simulated activity in between.
        time.sleep(seconds)
        elapsed = time.monotonic() - start
        after = adb_call('dumpsys', 'power')
        raw = adb_call('dumpsys', 'batterystats', '--checkin', PACKAGE)
        (output / 'power-after.txt').write_text(after)
        (output / 'uid-after.txt').write_text(raw)
        (output / 'batterystats.txt').write_text(adb_call('dumpsys', 'batterystats', PACKAGE))
        for service in ('alarm', 'jobscheduler', 'appwidget', 'meminfo'):
            (output / (service + '-after.txt')).write_text(adb_call('dumpsys', service, PACKAGE)
                if service == 'meminfo' else adb_call('dumpsys', service))
        observed_ids = bound_month_ids((output / 'appwidget-after.txt').read_text())
        assert observed_ids == initial_ids, (initial_ids, observed_ids)
        last_wake = [match[1] if (match := LAST_WAKE.search(value)) else None for value in (before, after)]
        assert SCREEN_OFF.search(after) and SCREEN_STABLE.search(after), 'Screen is not asleep at the end of the observation'
        assert None not in last_wake and last_wake[0] == last_wake[1], 'Intervening wake cannot be excluded'
        evidence = dict(api=api, fingerprint=fingerprint, bound_widget_ids=observed_ids,
                        observation_seconds=elapsed, uid=uid, last_wake=last_wake[-1],
                        reported_uid_events_before=uid_events(baseline, uid), reported_uid_events_after=uid_events(raw, uid),
                        active_credit_ms=0,
                        emulator=True, physical_charge_measured=False)
        (output / 'observation.json').write_text(json.dumps(evidence, indent=2) + '\n')
        return evidence
    finally:
        adb_call('dumpsys', 'battery', 'reset')
        adb_call('input', 'keyevent', 'KEYCODE_WAKEUP')
        adb_call('wm', 'dismiss-keyguard')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--seconds', type=int, default=180)
    parser.add_argument('--expected-widgets', type=int, required=True)
    args = parser.parse_args()
    observe(args.output, args.seconds, args.expected_widgets)


if __name__ == '__main__':
    main()
