"""Apply a changed template through the packaged Windows workspace and reopen the library."""

import argparse
import hashlib
import json
from pathlib import Path
import tempfile

import jpype

BOARD = 'com.notessync.app.notes.board.'
DESKTOP = 'com.notessync.desktop.'


def collect(store, book, object_id, column, note):
    current = store.getCurrent()
    workspace = jpype.JClass(DESKTOP + 'DesktopWorkspaceKt')
    board = workspace.decodedBoard(current, book, object_id).getBoard()
    fact = workspace.fact(current, book, object_id, board, note, column)
    return {
        'columns': [{'id': value.getId(), 'role': value.getRole().name(), 'stageId': value.getTemplateColumnId(),
                     'name': value.getName()} for value in board.visibleColumns()],
        'cardColumn': board.visibleColumnId(note),
        'fact': {'columnId': fact.getColumnId(), 'comment': fact.getComment()},
    }


def run(library, first, second):
    stores = jpype.JClass(DESKTOP + 'DesktopStore')
    paths = jpype.JClass('java.nio.file.Path')
    clazz = jpype.JClass
    java_array = clazz('java.util.ArrayList')
    queue = clazz(BOARD + 'BoardColumnRole').QUEUE
    handover = clazz(BOARD + 'BoardColumnRole').HANDOVER
    stage_class = clazz(BOARD + 'BoardTemplateColumn')
    later = stage_class(second, 'Review stage', handover)
    template_codec = clazz(BOARD + 'BoardTemplatePayload').INSTANCE
    templates = clazz(BOARD + 'BoardTemplatesKt')
    workspace = clazz(DESKTOP + 'DesktopWorkspaceKt')
    empty_mappings = clazz('java.util.Collections').emptyMap()
    commands_cls = clazz(DESKTOP + 'WorkspaceCommands')

    directory = paths.of(str(library))
    store = stores(directory)
    try:
        commands = commands_cls(store)
        book = commands.createNotebook('Work fixtures')
        commands.setObjectMode(book, True)
        object_id = commands.createObject(book, 'School fixtures')

        def load_template():
            dto = store.getCurrent().getWorkspace().getTemplates().get(0)
            return template_codec.decode(dto.getId(), dto.getPayload())

        def apply(template):
            board = workspace.decodedBoard(store.getCurrent(), book, object_id).getBoard()
            plan = templates.planTemplate(board, template)
            commands.applyTemplate(book, object_id, template, plan, empty_mappings)

        initial = java_array()
        initial.add(later)
        commands.saveTemplate(None, 'Stage identity fixture', initial)
        old = load_template()
        apply(old)
        board = workspace.decodedBoard(store.getCurrent(), book, object_id).getBoard()
        column = board.visibleColumns().get(0).getId()
        note = commands.saveNote(None, book, object_id, True, 'Assigned before applying template', 'Fixture body',
                                 None, column, None, clazz(DESKTOP + 'EditorFields')())
        commands.saveFact(book, object_id, note, column, None, None, '', 'Stage note before applying template')
        before = collect(store, book, object_id, column, note)
        expanded = java_array()
        expanded.add(stage_class(first, 'Review stage', queue))
        expanded.add(later)
        commands.saveTemplate(old, 'Stage identity fixture', expanded)
        apply(load_template())
        after = collect(store, book, object_id, column, note)
    finally:
        store.close()

    reopened = stores(directory)
    try:
        assert collect(reopened, book, object_id, column, note) == after
    finally:
        reopened.close()
    assert before['fact'] == after['fact'] and before['cardColumn'] == after['cardColumn'] == column
    assert len(after['columns']) == 2 and [value['stageId'] for value in after['columns']] == [first, second]
    return {'before': before, 'after_reopen': after, 'sqlite_reopened': True,
            'stable_stage_preserved': after['columns'][1]['id'] == column}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jars', required=True, type=Path)
    parser.add_argument('--driver', type=Path)
    parser.add_argument('--output', required=True, type=Path)
    args = parser.parse_args()
    main_jar, = args.jars.glob('NoteLS-Desktop*.jar')
    digest = hashlib.sha256(main_jar.read_bytes()).hexdigest()
    jars = [str(path) for path in args.jars.glob('*.jar')]
    if args.driver:
        jars.append(str(args.driver))
    jpype.startJVM(classpath=sorted(jars), convertStrings=True)
    with tempfile.TemporaryDirectory(prefix='notels-template-identity-') as directory:
        result = run(Path(directory) / 'library', '00000000-0000-0000-0000-000000000001',
                     '00000000-0000-0000-0000-000000000002')
    result['jar_sha256'] = digest
    result['platform'] = jpype.JClass('java.lang.System').getProperty('os.name')
    args.output.parent.mkdir(exist_ok=True, parents=True)
    args.output.write_text(json.dumps(result, indent=2) + '\n')
    print(json.dumps({'stable_stage_preserved': result['stable_stage_preserved']}))


if __name__ == '__main__':
    main()
