"""Measure actual board rendering during a visible stopwatch and countdown."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
from time import monotonic, sleep

from live_hierarchy_probe import LiveHierarchy
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


def current_ms():
    return int(ui.adb('shell', 'date', '+%s').strip()) * 1_000


def frames_for(output, phase, seconds=7):
    ui.adb('shell', 'dumpsys', 'gfxinfo', ui.PACKAGE, 'reset')
    started = monotonic()
    sleep(seconds)
    report = ui.adb('shell', 'dumpsys', 'gfxinfo', ui.PACKAGE)
    elapsed = monotonic() - started
    match = re.search(r'(?m)^Total frames rendered:\s*(\d+)\s*$', report)
    assert match, 'Native render frame counter missing'
    (output / (phase + '-gfxinfo.txt')).write_text(report)
    return {'native_frames': int(match.group(1)), 'host_window_s': round(elapsed, 2),
            'frames_per_second': round(int(match.group(1)) / elapsed, 2)}


def wait_timers(countdown_running):
    countdown = 'Таймер идёт' if countdown_running else 'Таймер на паузе'
    return ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, board.TASK) and
                            ui.match_path(root, 'Секундомер работает') and ui.match_path(root, countdown),
                            description='visible stopwatch and expected countdown state')


def run(apk, schema, output):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    sdk = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    assert sdk == 35
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    ui.adb('shell', 'settings', 'put', 'global', 'animator_duration_scale', '1')
    assert float(ui.adb('shell', 'settings', 'get', 'global', 'animator_duration_scale').strip()) == 1
    board.set_screen(1100, 1300, 200)
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    fixture = output / 'fixture-db'
    connection, remote, destination = running.copy_database(fixture)
    profile = json.loads(schema.read_text())['database']
    try:
        assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (profile['identityHash'],)
        notebook_id = running.insert(connection, 'notebooks', {'syncId': board.new_id(), 'name': board.WORK})
        running.insert(connection, 'notes', {'syncId': board.new_id(), 'notebookId': notebook_id, 'title': board.TASK,
                                             'isTask': 1, 'taskTimerStartedAt': current_ms() - 3_000, 'taskCountdownMillis': 120_000})
        replace_database(connection, destination, remote)
    finally:
        shutil.rmtree(fixture)
    board.start_notes()
    board.enter_board()
    wait_timers(countdown_running=False)
    ui.snapshot('board-stopwatch-countdown-paused', expected_package=ui.PACKAGE, required_text=board.TASK)
    before = frames_for(output, 'paused_countdown')
    board.menu_from_card(board.TASK)
    ui.tap_when_ready('Таймер')
    ui.tap_when_ready('Продолжить')
    wait_timers(countdown_running=True)
    ui.snapshot('board-both-clocks-running', expected_package=ui.PACKAGE, required_text=board.TASK)
    together = frames_for(output, 'running_countdown')
    wait_timers(countdown_running=True)
    ui.snapshot('board-both-clocks-after-render-window', expected_package=ui.PACKAGE, required_text=board.TASK)
    assert before['native_frames'] > 0 and together['native_frames'] > 0, 'Both apps must have produced actual timer frames'
    result = {'status': 'success', 'api': sdk, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
              'viewport_px': [1100, 1300], 'density': 200, 'animation_scale': 1.0, 'paused_countdown': before,
              'running_countdown': together, 'note': 'Android process frame counts on one emulator; no physical-device or battery estimate.'}
    (output / 'board-countdown-render-result.json').write_text(json.dumps(result, indent=2) + '\n')
    print(json.dumps(result))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    try:
        run(args.apk, args.schema_json, args.output)
    except BaseException as error:
        (args.output / 'board-countdown-render-failure.json').write_text(json.dumps({'type': type(error).__name__, 'message': str(error)}, ensure_ascii=False))
        try:
            ui.snapshot('board-countdown-render-failure')
        except Exception as capture_error:
            print('Could not capture failure screenshot:', capture_error)
        raise


if __name__ == '__main__':
    main()
