"""Measure object index/board PSS with the same APK and larger work notebook."""

import argparse
import json
import shutil
from pathlib import Path

import release_running_task_probe as running
import release_settings_gc_probe as ui
import release_workspace_probe as workspace
from release_subtasks_probe import replace_database

ORIGINAL_SEED = workspace.seed
OBJECTS = 250
TASKS_PER_EXTRA = 12


def larger_seed(schema, fixture):
    original_object, visible_tasks, queue = ORIGINAL_SEED(schema, fixture)
    connection, remote, destination = running.copy_database(fixture)
    owner, replica = connection.execute(
        "SELECT notebookId,revisionReplicaId FROM notebook_objects WHERE id=?", (original_object,)
    ).fetchone()
    for index in range(25, OBJECTS):
        object_id=workspace.new_id()
        running.insert(connection,"notebook_objects",{
            "id":object_id,"notebookId":owner,"name":f"Warehouse {index:03d}","deleted":0,
            "revisionCounter":1,"revisionReplicaId":replica,
        })
        for task in range(TASKS_PER_EXTRA):
            workspace.insert_task(connection,owner,object_id,replica,workspace.new_id(),f"Warehouse {index} task {task+1}")
    rows=connection.execute("SELECT COUNT(*) FROM notes WHERE notebookId=?", (owner,)).fetchone()[0]
    assert rows==(OBJECTS-1)*TASKS_PER_EXTRA+3
    assert connection.execute("SELECT COUNT(*) FROM notebook_objects WHERE notebookId=?", (owner,)).fetchone()[0]==OBJECTS
    replace_database(connection,destination,remote)
    shutil.rmtree(fixture)
    return original_object,visible_tasks,queue


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk",required=True,type=Path)
    parser.add_argument("--schema-json",required=True,type=Path)
    parser.add_argument("--output",required=True,type=Path)
    arguments=parser.parse_args()
    arguments.output.mkdir(parents=True,exist_ok=True)
    workspace.seed=larger_seed
    try:
        result=workspace.run(arguments.apk,arguments.schema_json,arguments.output)
        result["fixture"]={"objects":OBJECTS,"tasks":(OBJECTS-1)*TASKS_PER_EXTRA+3,"tasks_in_opened_board":3}
        (arguments.output/"result.json").write_text(json.dumps(result,indent=2)+"\n")
    finally:
        shutil.rmtree(arguments.output/"workspace-fixture",ignore_errors=True)
        ui.adb("shell","wm","size","reset")
        ui.adb("shell","wm","density","reset")


if __name__=="__main__":
    main()
