"""Measure a repeatable, bounded six-notebook Board load on disposable Android."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
from statistics import median
from time import monotonic_ns
from uuid import NAMESPACE_URL, uuid5

from live_hierarchy_probe import LiveHierarchy
import release_notebook_board_probe as board
import release_running_task_probe as running
import release_settings_gc_probe as ui
from release_subtasks_probe import replace_database


BOOKS = [f'Board audit site {index:02}' for index in range(1, 7)]
MARKS = 700
ROWS_PER_BOOK = 125


def note_visible(root, notebook_index):
    prefix = f'Board load {notebook_index:02} row '
    return any(node.get('text', '').startswith(prefix) and ui.bounds(node) for node in root.iter())


def tap_time(label, accepts):
    root = ui.wait_for_control(label)
    node = ui.match_path(root, label)[-1]
    started = monotonic_ns()
    board.click(node)
    ui.wait_for_root(ui.PACKAGE, accepts, description=f'visible result after {label}')
    return round((monotonic_ns() - started) / 1e6, 2)


def memory(label, output):
    raw = ui.adb('shell', 'dumpsys', 'meminfo', ui.PACKAGE)
    (output / (label + '-meminfo.txt')).write_text(raw)
    match = re.search(r'(?m)^\s*TOTAL PSS:\s*(\d+)', raw)
    assert match, 'Missing Android process Total PSS'
    return int(match.group(1))


def stage_fixture(schema, output):
    fixture = output / 'fixture-db'
    connection, remote, destination = running.copy_database(fixture)
    body = 'This is a formatted construction note for the board load audit. ' * 128
    formatting = json.dumps({'version': 1, 'marks': [
        {'start': i * 7, 'end': (i * 7) + 2, 'kind': 'BOLD', 'value': '1'} for i in range(MARKS)
    ]}, separators=(',', ':'))
    try:
        profile = json.loads(schema.read_text())['database']
        assert connection.execute('PRAGMA user_version').fetchone() == (profile['version'],)
        reported = connection.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()
        assert reported == (profile['identityHash'],)
        for book_idx, name in enumerate(BOOKS, 1):
            owner = running.insert(connection, 'notebooks', {'syncId': str(uuid5(NAMESPACE_URL, name)), 'name': name})
            for i in range(ROWS_PER_BOOK):
                title = f'Board load {book_idx:02} row {i:03}'
                running.insert(connection, 'notes', {'syncId': str(uuid5(NAMESPACE_URL, title)),
                    'notebookId': owner, 'title': title,
                    'content': body, 'textFormat': formatting if i % 2 else '',
                    'isTask': i % 3 == 0, 'isProtected': i % 51 == 50, 'updatedAt': 10_000 + i})
        replace_database(connection, destination, remote)
    finally:
        shutil.rmtree(fixture)
    return {'rows_per_notebook': ROWS_PER_BOOK, 'notebook_count': len(BOOKS),
            'body_utf8_bytes': len(body.encode()), 'formatting_marks': MARKS,
            'formatting_utf8_bytes': len(formatting.encode())}


def checkbox_by_label(root, label):
    path = ui.match_path(root, label)
    if not path or not ui.bounds(path[-1]) or not ui.match_path(root, 'Сравнить'):
        return None
    x, top, _, bottom = ui.bounds(path[-1])
    middle = (top + bottom) // 2
    choices = []
    for node in root.iter():
        if node.get('checkable') == 'true' and (rect := ui.bounds(node)):
            if rect[2] <= x and rect[1] <= middle < rect[3]:
                choices.append(node)
    return choices[0] if len(choices) == 1 else None


def select_comparison(indices):
    ui.tap_when_ready(BOOKS[0])
    ui.tap_when_ready('Сравнить блокноты')
    for index in indices:
        label = BOOKS[index]
        modal = ui.wait_for_root(ui.PACKAGE, lambda root: checkbox_by_label(root, label) is not None,
                                 description='comparison checkbox beside ' + label)
        checkbox = checkbox_by_label(modal, label)
        assert checkbox.get('checked') == 'false', label
        board.click(checkbox)


def verify(apk, schema, output):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    api = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    hierarchy = LiveHierarchy()
    hierarchy.prepare()
    ui.tree = hierarchy.tree
    board.set_screen(1500, 1050, 160)
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    fixture = stage_fixture(schema, output)
    board.start_notes()
    ui.tap_when_ready('Доска')
    ui.tap_when_ready('Выбрать блокнот')
    first = tap_time(BOOKS[0], lambda root: note_visible(root, 1) and ui.match_path(root, 'Без колонки'))
    ui.snapshot('first-board-visible', expected_package=ui.PACKAGE, required_text='Без колонки')
    one_board_memory = []
    two_visible_memory = []
    reopen_ms = []
    compare_ms = []
    for run in range(5):
        ui.tap_when_ready('Список')
        ui.wait_for_control('Поиск заметок')
        reopen_ms.append(tap_time('Доска', lambda root: note_visible(root, 1) and ui.match_path(root, 'Без колонки')))
        one_board_memory.append(memory(f'one-board-{run + 1}', output))
        select_comparison(range(1, len(BOOKS)))
        compare_ms.append(tap_time('Сравнить', lambda root: note_visible(root, 1) and note_visible(root, 2)))
        two_visible_memory.append(memory(f'compare-six-{run + 1}', output))
        if run == 0:
            ui.snapshot('first-two-of-six-boards', expected_package=ui.PACKAGE, required_text=BOOKS[1])
        ui.tap_when_ready('Закрыть сравнение')
        ui.wait_for_root(ui.PACKAGE, lambda root: note_visible(root, 1) and not note_visible(root, 2),
                         description='return to a single board')
    result = {'status': 'success', 'api': api, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
              'fixture': fixture, 'viewport_px': [1500, 1050], 'viewport_density_dpi': 160,
              'first_board_action_to_observation_ms': first,
              'open_board': {'action_to_observation_ms': reopen_ms, 'median_ms': median(reopen_ms),
                             'pss_kib': one_board_memory, 'median_pss_kib': median(one_board_memory)},
              'compare_six_notebooks': {'action_to_observation_ms': compare_ms, 'median_ms': median(compare_ms),
                                        'pss_kib': two_visible_memory, 'median_pss_kib': median(two_visible_memory)},
              'includes_adb_and_hierarchy_capture_time': True, 'physical_device': False}
    (output / 'board-load-result.json').write_text(json.dumps(result, indent=2) + '\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    options = parser.parse_args()
    verify(options.apk, options.schema_json, options.output)


if __name__ == '__main__':
    main()
