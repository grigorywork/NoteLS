"""Exercise Android’s actual back gesture through the keyboard, card, board, and home."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import time

from live_hierarchy_probe import LiveHierarchy
import release_home_system_back_probe as edge_test
import release_notebook_board_probe as board
from release_note_drawing_probe import horizontal_gesture_regions
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


def ime_visible():
    info = ui.adb('shell', 'dumpsys', 'input_method')
    flags = re.findall(r'(?:mInputShown|mIsInputViewShown)=(true|false)', info)
    assert flags, 'Require the actual Android keyboard visibility state'
    return 'true' in flags


def contains(root, label):
    return ui.match_path(root, label) is not None


def verify(apk, schema, output):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    api = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    assert api == 35
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    ui.adb('shell', 'cmd', 'overlay', 'enable-exclusive', '--user', '0', '--category',
           'com.android.internal.systemui.navbar.gestural')
    running.wait(lambda: edge_test.current_navigation_mode() == '2', 'Gesture navigation did not activate')
    resolution = ui.adb('shell', 'cmd', 'package', 'resolve-activity', '--brief', '-a',
                        'android.intent.action.MAIN', '-c', 'android.intent.category.HOME')
    home = re.findall(r'([\w.]+)/[\w.$]+', resolution)[-1]
    assert ui.PACKAGE != home
    ui.adb('shell', 'input', 'keyevent', 'HOME')
    ui.wait_for_root(home, lambda root: True, description='launcher before board audit')
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    fixture = output / 'fixture-db'
    connection, remote, destination = running.copy_database(fixture)
    try:
        profile = json.loads(schema.read_text())['database']
        assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        reported = connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()
        assert reported == (profile['identityHash'],)
        book_id = running.insert(connection, 'notebooks', {'syncId': board.new_id(), 'name': board.WORK})
        running.insert(connection, 'notes', {'syncId': board.new_id(), 'title': board.TASK, 'notebookId': book_id,
                                              'isTask': 1, 'content': 'Fixture task'})
        running.insert(connection, 'notes', {'syncId': board.new_id(), 'title': board.NOTE, 'notebookId': book_id,
                                              'content': board.BODY})
        replace_database(connection, destination, remote)
    finally:
        shutil.rmtree(fixture)

    width, height = map(int, re.findall(r'(\d+)x(\d+)', ui.adb('shell', 'wm', 'size'))[-1])
    regions = horizontal_gesture_regions(ui.adb('shell', 'dumpsys', 'window'), width, api, edge_test.current_navigation_mode())
    assert regions['left'] > 2 and regions['right'] < width - 2
    y = height // 3
    left = (2, y, width // 3, y, 250)
    right = (width - 3, y, width * 2 // 3, y, 250)

    def swipe(gesture):
        ui.adb('shell', 'input', 'swipe', *gesture)

    def wait_card():
        return ui.wait_for_root(ui.PACKAGE, lambda root: contains(root, 'Закрыть карточку'), description='editor card')

    def wait_board():
        return ui.wait_for_root(ui.PACKAGE, lambda root: contains(root, 'Без колонки') and contains(root, board.NOTE)
                               and not contains(root, 'Закрыть карточку'), description='same board')

    board.start_notes()
    board.enter_board()
    ui.tap_when_ready(board.NOTE)
    wait_card()
    ui.tap_when_ready(board.BODY)
    running.wait(ime_visible, 'Android did not show the editor keyboard')
    ui.adb('shell', 'input', 'keyevent', 'KEYCODE_MOVE_END')
    ui.adb('shell', 'input', 'text', '%sedge')
    (output / 'before-first-edge-window.txt').write_text(ui.adb('shell', 'dumpsys', 'window'))
    (output / 'before-first-edge-ime.txt').write_text(ui.adb('shell', 'dumpsys', 'input_method'))
    ui.snapshot('00-keyboard-before-first-edge')
    try:
        swipe(left)
        running.wait(lambda: not ime_visible(), 'First edge gesture did not hide the keyboard')
        wait_card()
    finally:
        (output / 'after-first-edge-window.txt').write_text(ui.adb('shell', 'dumpsys', 'window'))
        (output / 'after-first-edge-ime.txt').write_text(ui.adb('shell', 'dumpsys', 'input_method'))
        ui.snapshot('00-after-first-edge')
    ui.snapshot('01-edge-dismisses-keyboard', expected_package=ui.PACKAGE, required_text='Закрыть карточку')
    swipe(right)
    wait_board()
    ui.snapshot('02-edge-closes-card-to-board', expected_package=ui.PACKAGE, required_text='Без колонки')
    ui.tap_when_ready(board.NOTE)
    wait_card()
    ui.wait_for_control(board.BODY + ' edge')
    swipe(left)
    wait_board()
    swipe(right)
    ui.wait_for_root(ui.PACKAGE, edge_test.at_notes, description='Back switches board to notes')
    ui.snapshot('03-edge-switches-board-to-notes', expected_package=ui.PACKAGE, required_text='Поиск заметок')
    swipe(left)
    ui.wait_for_root(ui.PACKAGE, edge_test.at_notes, description='single fresh gesture stays in notes')
    time.sleep(2.15)
    swipe(right)
    ui.wait_for_root(ui.PACKAGE, edge_test.at_notes, description='gesture after timeout also stays in notes')
    ui.snapshot('04-delayed-edge-keeps-notes', expected_package=ui.PACKAGE, required_text='Поиск заметок')
    time.sleep(2.15)
    commands = ['input swipe ' + ' '.join(map(str, gesture)) for gesture in (right, right)]
    ui.adb('shell', ' && '.join(commands))
    ui.wait_for_root(home, lambda root: True, description='double same-edge gesture returns to launcher')
    ui.snapshot('05-double-right-edge-exits', expected_package=home)
    (output / 'board-edge-audit-result.json').write_text(json.dumps({
        'status': 'success', 'api': api, 'navigation_mode': 2, 'regions': regions,
        'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
        'keyboard_closed_first': True, 'card_closed_to_board': True, 'edited_text_restored': True,
        'board_closed_to_notes': True, 'expired_pair_did_not_exit': True, 'same_edge_pair_exits': True,
    }, indent=2) + '\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    options = parser.parse_args()
    verify(options.apk, options.schema_json, options.output)


if __name__ == '__main__':
    main()
