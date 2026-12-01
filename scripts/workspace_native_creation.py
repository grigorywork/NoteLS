"""Audit creation in an object board and its list using the normal editor."""

import argparse
import hashlib
import json
import shutil
from pathlib import Path

from drawing_input_probe import DrawingInput
from release_notebook_board_probe import click, column_control, set_screen, start_notes, verify_placement
import release_running_task_probe as running
import release_settings_gc_probe as ui
import release_workspace_probe as workspace

BOARD_TASK = "New queue fixture"
LIST_TASK = "New list fixture"


def create_card(title):
    root=ui.wait_for_control("Закрыть карточку")
    editors=[node for node in root.iter() if node.get("class")=="android.widget.EditText" and ui.bounds(node)]
    assert editors, "Task opened its normal editor"
    click(min(editors,key=lambda node:ui.bounds(node)[1]))
    ui.adb("shell","input","text",title.replace(" ","%s"))
    ui.wait_for_control(title)
    ui.tap_when_ready("Закрыть карточку")


def run(apk,schema,output):
    ui.OUT=output
    ui.root_device()
    ui.adb("install","-r",apk)
    ui.adb("shell","pm","clear",ui.PACKAGE)
    helper=DrawingInput()
    helper.prepare()
    ui.tree=helper.tree
    set_screen(540,1150,200)
    start_notes()
    ui.adb("shell","am","force-stop",ui.PACKAGE)
    fixture=output/"fixture"
    object_id, members, queue=workspace.seed(schema,fixture)
    start_notes()
    ui.tap_when_ready("Меню")
    ui.tap_when_ready(workspace.NOTEBOOK)
    ui.tap_when_ready(workspace.OBJECT)
    column_control(workspace.STAGES[0],"Добавить")
    ui.tap_when_ready("Новая задача")
    create_card(BOARD_TASK)
    verify_placement(BOARD_TASK,workspace.STAGES[0])
    ui.snapshot("01-created-in-queue",ui.PACKAGE,required_text=BOARD_TASK)

    ui.tap_when_ready("Список")
    ui.wait_for_control(BOARD_TASK)
    ui.tap_when_ready("Новая задача")
    create_card(LIST_TASK)
    ui.wait_for_control(LIST_TASK)
    ui.snapshot("02-created-in-object-list",ui.PACKAGE,required_text=LIST_TASK)
    ui.adb("shell","am","force-stop",ui.PACKAGE)

    database,_,_=running.copy_database(fixture)
    try:
        owner,payload=database.execute("SELECT notebookId,boardPayload FROM notebook_objects WHERE id=?",(object_id,)).fetchone()
        created=database.execute("SELECT title,syncId,isTask,notebookId FROM notes WHERE title IN (?,?)",(BOARD_TASK,LIST_TASK)).fetchall()
        assert len(created)==2
        ids={}
        for title,identity,is_task,notebook in created:
            assert is_task==1 and notebook==owner
            row=database.execute("SELECT objectId,notebookId FROM notebook_object_assignments WHERE noteSyncId=?",(identity,)).fetchone()
            assert row==(object_id,owner)
            ids[title]=identity
        placements=json.loads(payload)["board"]["placements"]
        assert set(placements)==members|{ids[BOARD_TASK]}
        assert placements[ids[BOARD_TASK]]["columnId"]==queue
    finally:
        database.close()
        shutil.rmtree(fixture)
    return {"status":"pass","apk_sha256":hashlib.sha256(apk.read_bytes()).hexdigest(),
            "object_and_notebook_preserved":True,"queue_target_respected":True,"list_addition_preserved":True}


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk",required=True,type=Path)
    parser.add_argument("--schema-json",required=True,type=Path)
    parser.add_argument("--output",required=True,type=Path)
    args=parser.parse_args()
    args.output.mkdir(parents=True,exist_ok=True)
    try:
        result=run(args.apk,args.schema_json,args.output)
        (args.output/"result.json").write_text(json.dumps(result,indent=2)+"\n")
    finally:
        shutil.rmtree(args.output/"fixture",ignore_errors=True)
        ui.adb("shell","wm","size","reset")
        ui.adb("shell","wm","density","reset")


if __name__=="__main__":
    main()
