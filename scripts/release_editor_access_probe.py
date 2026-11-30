"""Verify current-session editor revocation through public UI and OS tasks on the exact release input."""
import argparse,base64,hashlib,json,re,shutil,sqlite3
from pathlib import Path
import xml.etree.ElementTree as ET
import release_settings_gc_probe as ui
import release_running_task_probe as running
from release_subtasks_probe import replace_database
from live_hierarchy_probe import LiveHierarchy

APK_SHA=None
SOURCE=None
BOOK='AuditPrivateBook'
TITLE='AUDIT_PRIVATE_TITLE'
BODY='AUDIT_PRIVATE_BODY_123'
PASSWORD='AuditPass572' # disposable synthetic fixture, never a user credential
OUT=Path('editor-access-release')

def new_task_flags():
    # Public Intent flags; Android28 parseCommandArgs supports -f, not --activity-new-task.
    return ('-f',hex(0x10000000 | 0x08000000))

def assert_badging(raw):
    assert "package: name='com.notessync.app' versionCode='96' versionName='1.10.73'" in raw
    assert 'application-debuggable' not in raw
    minimum=re.findall(r"(?m)^(?:sdkVersion|minSdkVersion):'(\d+)'$",raw)
    target=re.findall(r"(?m)^targetSdkVersion:'(\d+)'$",raw)
    assert minimum==['26'] and target==['35'],'Exact candidate73 min26/target35 required'
    return {'min_sdk':26,'target_sdk':35,'version':'1.10.73','code':96,'non_debuggable':True}

def task_id(raw):
    rows=[line for line in raw.splitlines() if re.search(r'(?:mResumedActivity|topResumedActivity)\s*[:=]',line)
          and re.search(r'\bcom\.notessync\.app/(?:\.MainActivity|com\.notessync\.app\.MainActivity)\s+t\d+\b',line)]
    ids={int(re.search(r'\bt(\d+)\b',line).group(1)) for line in rows}
    assert len(ids)==1,'Expected one current MainActivity task, no fallback to background task'
    return ids.pop()

def visible(root,label):
    assert root.tag=='hierarchy' and root.get('root-package')==ui.PACKAGE
    assert re.fullmatch('[a-f0-9]{32}',root.get('nonce','')),'Fresh live XML nonce required'
    return any(n.get('text')==label and ui.bounds(n) for n in root.iter())

def editor_closed(root):
    if not visible(root, 'Запись недоступна'): return False
    # Check all attached text, including clipped nodes and content descriptions.
    return not any(secret in (n.get(key) or '') for n in root.iter()
        for key in ['text', 'content-desc'] for secret in [TITLE, BODY])

def main():
    global OUT, SOURCE, APK_SHA
    p=argparse.ArgumentParser();p.add_argument('--apk',required=True);p.add_argument('--output',required=True)
    p.add_argument('--source',required=True);p.add_argument('--apk-sha256',required=True);p.add_argument('--signed-run',required=True)
    a=p.parse_args();assert re.fullmatch('[a-f0-9]{40}',a.source) and re.fullmatch('[a-f0-9]{64}',a.apk_sha256) and re.fullmatch('[0-9]+',a.signed_run)
    SOURCE=a.source;APK_SHA=a.apk_sha256;OUT=Path(a.output);OUT.mkdir(parents=True,exist_ok=True);ui.OUT=OUT
    assert hashlib.sha256(Path(a.apk).read_bytes()).hexdigest()==APK_SHA
    helper=LiveHierarchy();helper.prepare();ui.tree=helper.tree;ui.root_device()
    ui.adb('install','-r',a.apk)
    api=int(ui.adb('shell','getprop','ro.build.version.sdk').strip());assert api in [28,35]
    launch=ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity');assert 'Status: ok' in launch
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    conn,remote,target=running.copy_database(OUT/'fixture-input');conn.row_factory=sqlite3.Row
    assert conn.execute('PRAGMA user_version').fetchone()[0]==21
    assert conn.execute('SELECT identity_hash FROM room_master_table WHERE id=42').fetchone()[0]=='0610c5e174dadda504b83c49ec634110'
    salt=bytes(range(16));encoded=base64.b64encode(hashlib.pbkdf2_hmac('sha256',PASSWORD.encode(),salt,120000,32)).decode()
    book=running.insert(conn,'notebooks',{'syncId':f'privacy-book-{api}','name':BOOK,'isProtected':1,
        'passwordHash':encoded,'passwordSalt':base64.b64encode(salt).decode(),'createdAt':1000000,'updatedAt':2000000})
    note=running.insert(conn,'notes',{'syncId':f'privacy-note-{api}','notebookId':book,'title':TITLE,'content':BODY,
        'createdAt':1000000,'updatedAt':2000000})
    before={'note':dict(conn.execute('SELECT * FROM notes WHERE id=?',(note,)).fetchone()),
            'book':dict(conn.execute('SELECT * FROM notebooks WHERE id=?',(book,)).fetchone())}
    replace_database(conn,target,remote)
    raw=ui.adb('shell','am','start','-W','-n',ui.PACKAGE+'/.MainActivity');(OUT/'first-start.txt').write_text(raw)
    assert 'Status: ok' in raw and 'Error:' not in raw
    ui.wait_for_control('Меню');ui.tap('Меню');ui.wait_for_control(BOOK);ui.tap(BOOK)
    ui.wait_for_control('Пароль');ui.tap('Пароль');ui.adb('shell','input','text',PASSWORD);ui.tap('Подтвердить')
    ui.wait_for_control(TITLE);ui.tap(TITLE)
    ui.wait_for_root(ui.PACKAGE,lambda r:visible(r,TITLE) and visible(r,BODY),description='unlocked private editor')
    ui.snapshot('private-before',expected_package=ui.PACKAGE,required_text=BODY)
    pid=running.process_id();assert re.fullmatch(r'\d+',pid)
    (OUT/'first-pid.txt').write_text(pid+'\n')
    first=ui.adb('shell','dumpsys','activity','activities');first_id=task_id(first);(OUT/'first-task.txt').write_text(first)
    raw=ui.adb('shell','am','start','-W',*new_task_flags(),'-n',ui.PACKAGE+'/.MainActivity')
    (OUT/'second-start.txt').write_text(raw);assert 'Status: ok' in raw and 'Error:' not in raw
    ui.wait_for_control('Меню');second=ui.adb('shell','dumpsys','activity','activities')
    second_id=task_id(second);assert first_id!=second_id and running.process_id()==pid
    (OUT/'second-task.txt').write_text(second);(OUT/'second-pid.txt').write_text(running.process_id()+'\n')
    ui.tap('Меню');ui.wait_for_control(BOOK);ui.tap('Действия с блокнотом');ui.wait_for_control('Заблокировать')
    menu=ui.wait_for_root(ui.PACKAGE,lambda r:ui.match_path(r,'Заблокировать') is not None,description='public notebook lock menu')
    ET.ElementTree(menu).write(OUT/'lock-menu.xml',encoding='utf-8')
    ui.tap('Заблокировать')
    ui.wait_for_control(BOOK);ui.tap(BOOK)
    locked=ui.wait_for_root(ui.PACKAGE,lambda r:ui.match_path(r,'Пароль') is not None and
        ui.match_path(r,'Подтвердить') is not None and ui.match_path(r,'Открыть «'+BOOK+'»') is not None,
        description='public lock action requires fresh password')
    assert not visible(locked,BODY)
    ui.snapshot('second-locked',expected_package=ui.PACKAGE,required_text='Открыть «'+BOOK+'»')
    ui.tap('Отмена')
    focus=ui.adb('shell','am','task','focus',first_id);(OUT/'return-focus.txt').write_text(focus)
    running.wait(lambda:task_id(ui.adb('shell','dumpsys','activity','activities'))==first_id,'Original OS task was not focused')
    assert running.process_id()==pid
    root=ui.wait_for_root(ui.PACKAGE,editor_closed,description='current original activity masks revoked private content')
    ui.snapshot('private-after',expected_package=ui.PACKAGE,required_text='Запись недоступна')
    after_xml=ET.parse(OUT/'private-after.xml').getroot()
    assert editor_closed(after_xml), 'Fresh recorded original task still contains revoked private content'
    exposed={'title_visible':visible(after_xml,TITLE),'body_visible':visible(after_xml,BODY)}
    assert not any(exposed.values())
    final_tasks=ui.adb('shell','dumpsys','activity','activities');assert task_id(final_tasks)==first_id
    (OUT/'return-task.txt').write_text(final_tasks);(OUT/'return-pid.txt').write_text(running.process_id()+'\n')
    assert running.process_id()==pid
    ui.adb('shell','am','force-stop',ui.PACKAGE)
    conn,_,_=running.copy_database(OUT/'fixture-final');conn.row_factory=sqlite3.Row
    after={'note':dict(conn.execute('SELECT * FROM notes WHERE id=?',(note,)).fetchone()),
           'book':dict(conn.execute('SELECT * FROM notebooks WHERE id=?',(book,)).fetchone())};conn.close()
    assert after==before,'Public session lock/navigation must not change fixture rows'
    (OUT/'rows.json').write_text(json.dumps({'before':before,'after':after},indent=2))
    for folder in OUT.glob('fixture-*'):shutil.rmtree(folder)
    result={'status':'success','api':api,'source':SOURCE,'apk_sha256':APK_SHA,
        'public_password_unlock_and_notebook_lock':True,'lock_confirmed_by_real_password_dialog':True,
        'first_task':first_id,'second_task':second_id,'same_pid':pid,'returned_original_task':True,
        'whole_note_and_book_rows_unchanged':True,'after_revocation':exposed,'actual_android_emulator':True,
        'minified_installed_apk':True,'signed_run_id':a.signed_run,'revoked_editor_content_absent':True,'physical_phone':False,'ordinary_launcher_duplication_measured':False}
    (OUT/'editor-access-result.json').write_text(json.dumps(result,indent=2));print(json.dumps(result))

if __name__=='__main__':
    try:main()
    except BaseException as e:
        OUT.mkdir(parents=True,exist_ok=True)
        (OUT/'privacy-failure.json').write_text(json.dumps({'type':type(e).__name__,'message':str(e)}))
        for label,args in [('activity',['shell','dumpsys','activity','activities']),('crash',['shell','logcat','-b','crash','-d'])]:
            try:(OUT/('failure-'+label+'.txt')).write_text(ui.adb(*args))
            except Exception:pass
        try:ui.snapshot('privacy-failure')
        except Exception:pass
        raise
