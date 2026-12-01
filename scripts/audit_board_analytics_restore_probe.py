"""Open the existing Analytics page and identify the original Board's real return surface."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil

from live_hierarchy_probe import LiveHierarchy
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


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
    board.set_screen(1500, 1050, 160)
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    fixture = output / 'fixture-db'
    connection, remote, destination = running.copy_database(fixture)
    profile = json.loads(schema.read_text())['database']
    try:
        assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        assert connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone() == (profile['identityHash'],)
        owner = running.insert(connection, 'notebooks', {'syncId': board.new_id(), 'name': board.WORK})
        running.insert(connection, 'notes', {'syncId': board.new_id(), 'notebookId': owner,
                                             'title': board.TASK, 'isTask': 1, 'content': 'Fixture used in Analytics'})
        replace_database(connection, destination, remote)
    finally:
        shutil.rmtree(fixture)

    board.start_notes()
    board.enter_board()
    root = ui.wait_for_root(ui.PACKAGE, lambda tree: ui.match_path(tree, board.TASK) and ui.match_path(tree, 'Без колонки')
                            and ui.match_path(tree, board.WORK), description='actual selected Board before opening Analytics')
    analytics_actions = [node for node in root.iter() if node.get('content-desc') == 'Аналитика' and ui.bounds(node)]
    assert len(analytics_actions) == 1
    ui.snapshot('board-before-analytics', expected_package=ui.PACKAGE, required_text='Без колонки')
    board.click(analytics_actions[0])
    ui.wait_for_control('Сводка')
    ui.wait_for_control('Всего записей')
    ui.snapshot('opened-existing-analytics', expected_package=ui.PACKAGE, required_text='Аналитика')
    navigation = ui.adb('shell', 'settings', 'get', 'secure', 'navigation_mode').strip()
    assert navigation == '2', navigation
    ui.adb('shell', 'input', 'swipe', 3, 500, 207, 500, 210)
    root = ui.wait_for_root(ui.PACKAGE, lambda tree: ui.match_path(tree, board.WORK) and ui.match_path(tree, board.TASK)
                           and not ui.match_path(tree, 'Сводка'), description='real Android Back returns to the same notebook')
    back_to_board = bool(ui.match_path(root, 'Без колонки') and ui.match_path(root, 'Колонка'))
    ui.snapshot('actual-notebook-surface-after-analytics', expected_package=ui.PACKAGE,
                required_text='Без колонки' if back_to_board else board.TASK)
    result = {'status': 'success' if back_to_board else 'failure', 'api': sdk,
              'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
              'single_existing_analytics_entry': True, 'actual_edge_back': True,
              'same_notebook_returned': True, 'same_board_surface_returned': back_to_board}
    (output / 'board-analytics-return-result.json').write_text(json.dumps(result, indent=2) + '\n')
    assert back_to_board, 'Analytics Back restored the notebook as a list instead of the active Board workspace'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    run(args.apk, args.schema_json, args.output)


if __name__ == '__main__':
    main()
