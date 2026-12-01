"""Capture real Board drag animation while Android motion is enabled."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import time

from drawing_input_probe import DrawingInput
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


def verify(apk, schema, output):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    helper = DrawingInput()
    helper.prepare()
    ui.tree = helper.tree
    for setting in ('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale'):
        ui.adb('shell', 'settings', 'put', 'global', setting, '1.0')
    motion_scale = float(ui.adb('shell', 'settings', 'get', 'global', 'animator_duration_scale').strip())
    assert motion_scale == 1.0
    board.set_screen(1500, 1050, 160)
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    fixture = output / 'fixture-db'
    connection, remote, destination = running.copy_database(fixture)
    try:
        profile = json.loads(schema.read_text())['database']
        assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        reported = connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()
        assert reported == (profile['identityHash'],)
        owner = running.insert(connection, 'notebooks', {'syncId': board.new_id(), 'name': board.WORK})
        note_id = board.new_id()
        running.insert(connection, 'notes', {'syncId': note_id, 'notebookId': owner, 'title': board.TASK, 'isTask': 1,
                                              'taskColor': 'pink', 'createdAt': 1_764_000_000_000})
        replica = board.new_id()
        columns = {}
        for rank, name in enumerate((board.ACTIVE, board.SIGNING), 1):
            column = board.new_id()
            columns[column] = {'id': column, 'name': name, 'position': rank, 'revision': {'counter': rank, 'replicaId': replica},
                               'deleted': False}
        running.insert(connection, 'object_boards', {'notebookId': owner,
            'payload': json.dumps({'version': 1, 'board': {'columns': columns, 'placements': {}}}, ensure_ascii=False)})
        replace_database(connection, destination, remote)
    finally:
        shutil.rmtree(fixture)
    board.start_notes()
    board.enter_board()
    root = board.verify_placement(board.TASK, 'Без колонки')
    ui.snapshot('motion-start', expected_package=ui.PACKAGE, required_text=board.TASK)
    timeline = []
    recording = '/sdcard/notels-board-motion-audit.mp4'
    ui.adb('shell', 'rm', '-f', recording)
    capture = subprocess.Popen(['adb', 'shell', 'screenrecord', '--size', '1000x700', '--time-limit', '8', recording],
                               stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    baseline = time.monotonic()
    try:
        time.sleep(.8)
        assert capture.poll() is None, 'Android screenrecord did not start'
        start_x, row_y = board.center(root, board.TASK)
        first_x, _ = board.center(root, board.ACTIVE)
        first_started = time.monotonic() - baseline
        finger = helper.drag('finger', (start_x, row_y, first_x, row_y), hold=700)
        timeline.append({'tool': 'finger', 'action_started_s': first_started, 'action_completed_s': time.monotonic() - baseline})
        root = board.verify_placement(board.TASK, board.ACTIVE)
        next_x, row_y = board.center(root, board.TASK)
        last_x, _ = board.center(root, board.SIGNING)
        next_started = time.monotonic() - baseline
        mouse = helper.drag('mouse', (next_x, row_y, last_x, row_y))
        timeline.append({'tool': 'mouse', 'action_started_s': next_started, 'action_completed_s': time.monotonic() - baseline})
        board.verify_placement(board.TASK, board.SIGNING)
        ui.snapshot('motion-end', expected_package=ui.PACKAGE, required_text=board.TASK)
        stdout, stderr = capture.communicate(timeout=16)
        assert capture.returncode == 0, (stdout, stderr)
    finally:
        if capture.poll() is None:
            capture.terminate()
            capture.communicate(timeout=3)
    video = output / 'actual-android-board-moves.mp4'
    ui.adb('pull', recording, video)
    ui.adb('shell', 'rm', '-f', recording)
    info = subprocess.check_output(['ffprobe', '-v', 'error', '-show_entries',
        'stream=width,height,duration,nb_frames', '-of', 'json', str(video)], text=True, timeout=16)
    stream = json.loads(info)['streams'][0]
    assert stream['width'] == 1000 and stream['height'] == 700
    assert float(stream['duration']) >= timeline[-1]['action_completed_s'] and int(stream['nb_frames']) > 20
    result = {'status': 'success', 'api': int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip()),
              'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(), 'android_animation_scale': motion_scale,
              'screenrecord_sha256': hashlib.sha256(video.read_bytes()).hexdigest(), 'recording': stream,
              'finger': finger, 'mouse': mouse, 'host_run_timeline': timeline}
    (output / 'board-motion-result.json').write_text(json.dumps(result, indent=2) + '\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    options = parser.parse_args()
    verify(options.apk, options.schema_json, options.output)


if __name__ == '__main__':
    main()
