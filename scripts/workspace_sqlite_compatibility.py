"""Measure object queries using an external SQLite CLI on the generated NoteLS schema."""

import argparse
import json
import re
import sqlite3
import subprocess
import tempfile
from pathlib import Path

PRODUCTION = Path('app/src/main/java/com/notessync/app/ui/notes/NoteCardQuery.kt')
SCHEMA = Path('app/schemas/com.notessync.app.data.local.AppDatabase/23.json')
ARGS = (1, 'work', 0, 'selected')


def sql():
    source = PRODUCTION.read_text()
    constants = {}
    code = source.split('internal fun buildBoardCardQuery', 1)[0]
    for name in ('CARD_ID_AND_TITLE', 'CARD_METADATA', 'BOARD_CARD_COLUMNS'):
        definition = re.search(rf'\b{name}\s*=\s*(.*?)(?=\n\n|\nprivate|\ninternal|$)', code, re.S).group(1)
        strings = re.findall(r'"([^"]*)"|(CARD_\w+)', definition)
        constants[name] = ''.join(text or constants[other] for text, other in strings)
    begin = source.split('val sql = StringBuilder(', 1)[1].split('    )\n', 1)[0]
    base = ''.join(re.findall(r'"([^"]*)"', begin)).replace('$BOARD_CARD_COLUMNS', constants['BOARD_CARD_COLUMNS'])
    membership = re.search(r'"""( AND EXISTS .*?)"""', source, re.S).group(1)
    suffix = " AND notes.isProtected=0 ORDER BY notes.isPinned DESC, notes.updatedAt DESC, notes.id DESC"
    original = base + membership + suffix
    join = """ JOIN notebook_object_assignments a ON a.noteSyncId=notes.syncId AND a.notebookId=notes.notebookId
              JOIN notebook_objects o ON o.id=a.objectId AND o.notebookId=a.notebookId
              JOIN notebook_object_modes m ON m.notebookId=o.notebookId """
    optimized = base.replace('FROM notes', 'FROM notes INDEXED BY index_notes_syncId').replace(' WHERE ', join + ' WHERE ')
    optimized += ' AND o.id=? AND o.deleted=0 AND m.enabled=1' + suffix
    return {'existing':original,'indexed':optimized}


def seed(database):
    profiles = json.loads(SCHEMA.read_text())['database']['entities']
    c = sqlite3.connect(database)
    for profile in profiles:
        for declaration in [profile['createSql'], *(v['createSql'] for v in profile['indices'])]:
            c.execute(declaration.replace('${TABLE_NAME}',profile['tableName']))
    c.executemany("""INSERT INTO notebooks(id,syncId,name,isDeleted,isProtected,createdAt,updatedAt,dirty)
                    VALUES(?,?,'Fixture',0,0,1,1,0)""", [(x,'work' if x==1 else f'personal-{x}') for x in range(1,5)])
    c.execute("INSERT INTO notebook_object_modes VALUES(1,1,1,'replica')")
    c.execute("""INSERT INTO notebook_objects(id,notebookId,name,deleted,revisionCounter,revisionReplicaId)
                 VALUES('selected',1,'Fixture model',0,1,'replica')""")
    c.executemany("""INSERT INTO notes(syncId,title,content,isFavorite,isDeleted,createdAt,isTask,isCompleted,taskColor,
                                     taskElapsedMillis,taskCountdownMillis,isProtected,updatedAt,dirty,notebookId)
                     VALUES(?,?,'',0,0,1,1,0,'blue',0,0,0,?,0,?)""",
                  ((f'note-{id}-{row}',f'Task {row}',row,id) for id in range(1,5) for row in range(10000)))
    c.executemany("""INSERT INTO notebook_object_assignments(noteSyncId,notebookId,objectId,revisionCounter,revisionReplicaId)
                     VALUES(?,1,'selected',1,'replica')""",
                  ((f'note-1-{row}',) for row in range(0,10000,200)))
    c.commit()
    pairs=sql()
    assert c.execute(pairs['existing'],ARGS).fetchall()==c.execute(pairs['indexed'],ARGS).fetchall()
    c.close()


def query(cli,database,statement,statistics):
    params=iter(("1","'work'","0","'selected'"))
    exact = re.sub(r'\?',lambda _:next(params),statement)
    arguments = ".stats on\n" if statistics else ""
    if statistics:
        arguments += "EXPLAIN QUERY PLAN "
    value = subprocess.check_output([cli,str(database)],input=arguments+exact+";\n",text=True)
    return value


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sqlite',required=True,type=Path)
    path=parser.parse_args().sqlite
    print(subprocess.check_output([path,'-version'],text=True).strip())
    with tempfile.TemporaryDirectory() as folder:
        database=Path(folder)/'fixtures.db'
        seed(database)
        pairs=sql()
        values=[query(path,database,statement,False) for statement in pairs.values()]
        assert values[0]==values[1] and len(values[0].splitlines())==50
        for name, statement in pairs.items():
            output=query(path,database,statement,True)
            plan='\n'.join(line for line in output.splitlines() if 'SEARCH' in line or 'TEMP B-TREE' in line or 'CORRELATED' in line)
            print(name,plan,sep='\n')
        print("Both SQL plans expose the same 50 synthetic card projections on this SQLite version.")


if __name__=='__main__':
    main()
