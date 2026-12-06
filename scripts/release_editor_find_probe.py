"""Stage97: actual signed editor search, native glyph viewport/focus and exact no-write DB proof."""
import argparse
import hashlib
import json
import re
import shutil
import sqlite3
import xml.etree.ElementTree as ET
from pathlib import Path
from corrective_release_binding import SCHEMA_HASHES, require_schema
import release_settings_gc_probe as ui
import release_running_task_probe as running
import release_editor_dates_probe as dates
from release_subtasks_probe import replace_database
from editor_find_probe import EditorFind

OUT = Path('release-settings-probe/editor-find')


def fixture_body():
    return 'needle first\n' + '\n'.join(f'Fixture line {index:03d}' for index in range(80)) + '\nNEEDLE middle\n' + \
        '\n'.join(f'Other line {index:03d}' for index in range(80)) + '\nneedle last'


def exact_query_empty(root):
    assert root.get('root-package') == ui.PACKAGE
    focused = [n for n in root.iter() if n.get('class') == 'android.widget.EditText' and n.get('focused') == 'true']
    return len(focused) == 1 and focused[0].get('text', '') == '' and ui.match_path(root, '0 / 0') is not None


def fresh_find_root():
    root = running.wait(ui.tree, "Find hierarchy unavailable")
    assert root.get("root-package") == ui.PACKAGE
    return root


def expected_find_frame(root, body_sha, count):
    if root.get('root-package') != ui.PACKAGE:
        return False
    visible = [node for node in root.iter('node') if node.get('package') == ui.PACKAGE and ui.bounds(node)]
    editors = [node for node in visible if node.get('class') == 'android.widget.EditText']
    focused = [node for node in editors if node.get('focused') == 'true']
    bodies = [node for node in editors if hashlib.sha256(node.get('text', '').encode()).hexdigest() == body_sha]
    counters = [node for node in visible if node.get('text') == count]
    return len(bodies) == len(counters) == len(focused) == 1 and focused[0].get('text') == 'needle'


def input_method_visible(status):
    return all(re.search(rf'\b{flag}=true\b', status) for flag in ('mInputShown', 'mIsInputViewShown'))


def await_selected_glyph(capture, body_sha, count):
    def ready():
        try:
            return capture()
        except AssertionError as error:
            # The match counter updates before scrolling has brought the glyph above the IME.
            unsettled = (
                'Selected fixture glyph is not visible',
                'Selected glyph outside current editor viewport',
                'Selected glyph outside current editor viewport above the keyboard',
            )
            if any(f'failure=java.lang.IllegalStateException: {message}\n' in str(error) for message in unsettled):
                return None
            details = str(error)
            incomplete = 'failure=java.lang.IllegalStateException: Actual body, focused query or match count missing\n' in details
            ime_unlisted = 'failure=java.lang.IllegalStateException: Query keyboard missing\n' in details
            if (incomplete or ime_unlisted) and expected_find_frame(ui.tree(), body_sha, count):
                # The editor tree and its IME window can update separately during scrolling.
                if ime_unlisted and not input_method_visible(ui.adb('shell', 'dumpsys', 'input_method')):
                    raise
                return None
            raise

    return running.wait(ready, 'Selected native glyph did not enter the actual editor viewport')


def open_find():
    ui.tap('Действия'); ui.tap('Найти в тексте')
    running.wait(lambda: exact_query_empty(ui.tree()), 'Transient search did not open with a fresh empty focused query')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--apk', required=True); parser.add_argument('--output', required=True); parser.add_argument('--schema-json', required=True)
    args = parser.parse_args()
    global OUT
    OUT = Path(args.output); OUT.mkdir(parents=True, exist_ok=True); ui.OUT = OUT
    schema = json.loads(Path(args.schema_json).read_text())['database']
    assert SCHEMA_HASHES[schema['version']] == schema['identityHash']
    helper = EditorFind(); helper.prepare(); ui.tree = helper.tree
    ui.root_device(); ui.adb('install', '-r', args.apk)
    sdk = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    ui.adb('shell', 'am', 'start', '-W', '-n', ui.PACKAGE + '/.MainActivity')
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    connection, remote, target = running.copy_database(OUT / 'fixture-input')
    require_schema(connection, schema['version'])
    book = running.insert(connection, 'notebooks', {'syncId': f'find-book-{sdk}', 'name': 'Find fixture notebook'})
    body = fixture_body(); identity = f'find-note-{sdk}'
    now = int(ui.adb('shell', 'date', '+%s').strip()) * 1000
    note_id = running.insert(connection, 'notes', {'syncId': identity, 'notebookId': book, 'title': 'Search fixture',
        'content': body, 'createdAt': now - 172800000, 'updatedAt': now - 86400000})
    connection.row_factory = sqlite3.Row
    before = dict(connection.execute('SELECT * FROM notes WHERE id=?', (note_id,)).fetchone())
    replace_database(connection, target, remote)
    dates.OUT = OUT; dates.open_parent(note_id, identity, 'initial')
    running.wait(dates.visible_footer, 'Search fixture editor footer not ready')
    open_find(); ui.adb('shell', 'input', 'text', 'needle')
    body_sha = hashlib.sha256(body.encode()).hexdigest()
    positions = [m.start() for m in re.finditer('needle', body, flags=re.I)]
    assert len(positions) == 3
    events = []

    def capture(label, offset, count):
        ui.wait_for_control(count)
        event = await_selected_glyph(lambda: helper.capture(OUT, label, body_sha, offset, count), body_sha, count)
        events.append(event)
        (OUT / (label + '-input-method.txt')).write_text(ui.adb('shell', 'dumpsys', 'input_method'))
        return event

    capture('find-first', positions[0], '1 / 3')
    ui.tap('Следующее совпадение'); capture('find-next', positions[1], '2 / 3')
    ui.tap('Следующее совпадение'); capture('find-third', positions[2], '3 / 3')
    ui.tap('Следующее совпадение'); capture('find-wrap', positions[0], '1 / 3')
    ui.tap('Предыдущее совпадение'); capture('find-previous', positions[2], '3 / 3')
    ui.tap('Регистр: нет'); capture('find-case-first', positions[0], '1 / 2')
    ui.tap('Следующее совпадение'); capture('find-case-last', positions[2], '2 / 2')
    # Opening the voice panel is navigation only: never start a recognizer or request microphone access.
    ui.tap('Действия'); ui.tap('Голосовой ввод')
    voice_root = ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, 'Параметры диктовки') is not None and
        ui.match_path(root, 'Закрыть поиск') is None, description='voice replaces search')
    (OUT / 'find-to-voice.xml').write_bytes(ET.tostring(voice_root, encoding='utf-8'))
    open_find()
    find_root = fresh_find_root(); assert exact_query_empty(find_root) and ui.match_path(find_root, 'Параметры диктовки') is None
    (OUT / 'voice-to-find.xml').write_bytes(ET.tostring(find_root, encoding='utf-8'))
    ui.tap('Закрыть поиск')
    running.wait(lambda: ui.match_path(ui.tree(), 'Найти в тексте') is None, 'Search close did not remove its controls')
    open_find(); ui.snapshot('find-cleared'); assert exact_query_empty(fresh_find_root())
    ui.tap('Закрыть поиск')
    resolved = ui.adb('shell', 'cmd', 'package', 'resolve-activity', '--brief', '-a', 'android.intent.action.MAIN', '-c', 'android.intent.category.HOME')
    home = re.findall(r'([\w.]+)/[\w.$]+', resolved)[-1]
    # Start one more transient query. ON_STOP and ordinary process death must not persist it.
    open_find(); ui.adb('shell', 'input', 'text', 'needle'); ui.wait_for_control('1 / 3')
    ui.adb('shell', 'input', 'keyevent', 'HOME')
    running.wait(lambda: dates.home_visible(home), 'HOME not focused before ordinary process death')
    dates.open_parent(note_id, identity, 'foreground-after-stop')
    running.wait(dates.visible_footer, 'Search fixture did not resume after ON_STOP')
    root = fresh_find_root(); assert ui.match_path(root, 'Закрыть поиск') is None, 'ON_STOP retained the transient search'
    ui.snapshot('find-after-stop')
    open_find(); ui.adb('shell', 'input', 'text', 'needle'); ui.wait_for_control('1 / 3')
    ui.adb('shell', 'input', 'keyevent', 'HOME')
    running.wait(lambda: dates.home_visible(home), 'HOME not focused before second background transition')
    pid = running.process_id(); assert re.fullmatch(r'\d+', pid)
    ui.adb('shell', 'kill', '-9', pid)
    running.wait(lambda: not running.process_id(), 'Search fixture process did not die')
    running.wait(lambda: dates.old_process_record_absent(pid), 'Old search fixture process record remains')
    running.wait(lambda: dates.home_visible(home), 'HOME not restored after search fixture death')
    dates.open_parent(note_id, identity, 'reopen')
    running.wait(dates.visible_footer, 'Search fixture did not reopen')
    assert running.process_id() != pid and re.fullmatch(r'\d+', running.process_id())
    root = fresh_find_root(); assert root.get('root-package') == ui.PACKAGE
    assert ui.match_path(root, 'Найти в тексте') is None and ui.match_path(root, 'Закрыть поиск') is None
    ui.snapshot('find-reopened')
    ui.tap('Назад'); ui.wait_for_control('Новая заметка'); ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    connection, _, _ = running.copy_database(OUT / 'fixture-final'); connection.row_factory = sqlite3.Row
    final = dict(connection.execute('SELECT * FROM notes WHERE id=?', (note_id,)).fetchone()); connection.close()
    assert final == before, 'Search navigation changed a committed document field/date/notebook/identity'
    (OUT / 'find-database.json').write_text(json.dumps({'before': before, 'after': final}, ensure_ascii=False, indent=2) + '\n')
    for folder in OUT.glob('fixture-*'): shutil.rmtree(folder)
    result = {'status': 'success', 'api': sdk, 'apk_sha256': hashlib.sha256(Path(args.apk).read_bytes()).hexdigest(),
        'room_version': schema['version'], 'room_identity': schema['identityHash'], 'actual_android_emulator': True,
        'minified_installed_apk': True, 'body_sha256': body_sha, 'events': events,
        'literal_case_prev_next_wrap': True, 'native_selected_glyph_in_viewport_with_query_focus': True,
        'actual_find_voice_panel_handover_without_recognizer_start': True,
        'query_clear_on_stop_and_process_death_not_persisted': True, 'exact_document_dates_notebook_identity_unchanged': True,
        'physical_phone': False}
    (OUT / 'find-result.json').write_text(json.dumps(result, indent=2) + '\n'); print(json.dumps(result))


if __name__ == '__main__':
    try: main()
    except BaseException as error:
        OUT.mkdir(parents=True, exist_ok=True)
        (OUT / 'find-failure.json').write_text(json.dumps({'status': 'failure', 'type': type(error).__name__, 'message': str(error)}))
        try: ui.snapshot('find-failure')
        except BaseException: pass
        try: (OUT / 'find-crash.txt').write_text(ui.adb('logcat', '-b', 'crash', '-d', '-v', 'brief'))
        except BaseException: pass
        raise
