"""Disposable Android SQL diagnostic, not a NoteLS APK stage gate. Compile only on GHA."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import uuid

import live_hierarchy_probe as live
import release_settings_gc_probe as ui

SOURCE = 'b165e4877d49ed883284ace95ceabb3d6ff46974'
SCHEMA_SHA = 'd659439889b91b9830ffa6c62e8d504d6194bd6322636d5d4bde50f8b65b0698'
NOTE_DAO_SHA = '3a12ef5dd7145b82ed5e96a6fe33a6e9da7630afd8749c0d5949ca88fe928a1c'
JAVA = r'''
package com.notessync.fixtureprobe;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.res.Resources;
import android.database.Cursor;
import android.database.sqlite.SQLiteBlobTooBigException;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.os.Bundle;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Iterator;
import org.json.JSONArray;
import org.json.JSONObject;

public final class ProbeInstrumentation extends Instrumentation {
    private Bundle arguments;
    @Override public void onCreate(Bundle args) { super.onCreate(args); arguments=args; start(); }
    private static byte[] bytes(File path) throws Exception {
        try (FileInputStream in=new FileInputStream(path); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] buffer=new byte[32768]; int n;
            while ((n=in.read(buffer))!=-1) { out.write(buffer,0,n); if(out.size()>4*1024*1024) throw new IllegalStateException("Fixture too large"); }
            return out.toByteArray();
        }
    }
    private static String hash(byte[] bytes) throws Exception {
        byte[] value=MessageDigest.getInstance("SHA-256").digest(bytes); StringBuilder out=new StringBuilder();
        for(byte b:value) out.append(String.format(java.util.Locale.ROOT,"%02x",b&255)); return out.toString();
    }
    private static String hash(String value) throws Exception { return hash(value.getBytes(StandardCharsets.UTF_8)); }
    private static void check(boolean ok,String message) { if(!ok)throw new IllegalStateException(message); }
    private static ContentValues values(JSONObject row) throws Exception {
        ContentValues out=new ContentValues(); Iterator<String> keys=row.keys();
        while(keys.hasNext()) { String key=keys.next(); Object value=row.get(key);
            if(value==JSONObject.NULL)out.putNull(key); else if(value instanceof Number)out.put(key,((Number)value).longValue());
            else if(value instanceof String)out.put(key,(String)value); else throw new IllegalStateException("Fixture type");
        } return out;
    }
    private static JSONObject readParent(SQLiteDatabase db,JSONObject input) throws Exception {
        JSONObject expected=input.getJSONObject("note");
        try(Cursor cursor=db.rawQuery("SELECT * FROM notes WHERE id = ?",new String[]{Long.toString(expected.getLong("id"))})) {
            check(cursor.moveToFirst(),"Missing parent");
            check(cursor.getString(cursor.getColumnIndexOrThrow("syncId")).equals(expected.getString("syncId")),"Parent identity");
            String body=cursor.getString(cursor.getColumnIndexOrThrow("content"));
            check(hash(body).equals(hash(expected.getString("content"))),"Parent body changed");
            check(cursor.getLong(cursor.getColumnIndexOrThrow("notebookId"))==expected.getLong("notebookId"),"Parent notebook");
            check(cursor.getLong(cursor.getColumnIndexOrThrow("createdAt"))==expected.getLong("createdAt"),"Parent creation");
            check(cursor.getLong(cursor.getColumnIndexOrThrow("updatedAt"))==expected.getLong("updatedAt"),"Parent revision");
            check(cursor.getCount()==1,"Parent count");
            return new JSONObject().put("body_sha256",hash(body)).put("body_utf8",body.getBytes(StandardCharsets.UTF_8).length);
        }
    }
    private static JSONObject readDrawing(SQLiteDatabase db,JSONObject input) throws Exception {
        try(Cursor cursor=db.rawQuery("SELECT * FROM note_drawings WHERE noteId = ?",new String[]{Long.toString(input.getJSONObject("note").getLong("id"))})) {
            check(cursor.moveToFirst()&&cursor.getCount()==1,"Missing child"); String raw=cursor.getString(cursor.getColumnIndexOrThrow("data"));
            check(hash(raw).equals(hash(input.getString("drawing_raw"))),"Drawing changed");
            check(cursor.getLong(cursor.getColumnIndexOrThrow("byteCount"))==raw.getBytes(StandardCharsets.UTF_8).length,"Drawing byteCount");
            return new JSONObject().put("drawing_sha256",hash(raw)).put("drawing_utf8",raw.getBytes(StandardCharsets.UTF_8).length);
        }
    }
    private static JSONObject snapshot(SQLiteDatabase db,JSONObject input,boolean withDrawing) throws Exception {
        db.beginTransactionNonExclusive();
        try(Cursor cursor=db.rawQuery(input.getString("sync_query"),new String[]{Long.toString(Long.MIN_VALUE)})) {
            check(cursor.moveToFirst()&&cursor.getCount()==1,"Snapshot count");
            String body=cursor.getString(cursor.getColumnIndexOrThrow("content"));
            String ink=cursor.getString(cursor.getColumnIndexOrThrow("linkedDrawingData"));
            check(hash(body).equals(hash(input.getJSONObject("note").getString("content"))),"Snapshot body changed");
            check(hash(ink).equals(hash(withDrawing?input.getString("drawing_raw"):"")),"Snapshot child changed");
            check(cursor.getString(cursor.getColumnIndexOrThrow("linkedNotebookSyncId")).equals(input.getJSONObject("book").getString("syncId")),"Snapshot notebook");
            check(cursor.getString(cursor.getColumnIndexOrThrow("syncId")).equals(input.getJSONObject("note").getString("syncId")),"Snapshot identity");
            db.setTransactionSuccessful();
            return new JSONObject().put("body_sha256",hash(body)).put("drawing_sha256",hash(ink));
        } finally { db.endTransaction(); }
    }
    @Override public void onStart() {
        Bundle status=new Bundle(); JSONObject result=new JSONObject();
        try {
            String nonce=arguments.getString("nonce","");check(nonce.matches("[0-9a-f]{32}"),"Missing nonce");
            File base=getContext().getExternalFilesDir(null);check(base!=null,"No owned directory");
            byte[] raw=bytes(new File(base,"cursor-fixture.json")); JSONObject input=new JSONObject(new String(raw,StandardCharsets.UTF_8));
            Resources resources=Resources.getSystem();int key=resources.getIdentifier("config_cursorWindowSize","integer","android");check(key!=0,"Missing native config");
            result.put("nonce",nonce).put("api",Build.VERSION.SDK_INT).put("fixture_sha256",hash(raw))
                .put("query_sha256",hash(input.getString("sync_query"))).put("source",input.getString("source"))
                .put("schema_sha256",input.getString("schema_sha256")).put("configured_window_kib",resources.getInteger(key))
                .put("default_cursor_unchanged",true).put("query_inside_transaction",true)
                .put("actual_notels_apk_executed",false);
            try(SQLiteDatabase db=SQLiteDatabase.create(null)) {
                db.setForeignKeyConstraintsEnabled(true);JSONArray ddl=input.getJSONArray("ddl");
                for(int i=0;i<ddl.length();i++)db.execSQL(ddl.getString(i));
                db.insertOrThrow("notebooks",null,values(input.getJSONObject("book")));
                db.insertOrThrow("notes",null,values(input.getJSONObject("note")));
                result.put("without_drawing",snapshot(db,input,false));
                ContentValues drawing=new ContentValues();drawing.put("noteId",input.getJSONObject("note").getLong("id"));
                drawing.put("data",input.getString("drawing_raw"));drawing.put("byteCount",input.getString("drawing_raw").getBytes(StandardCharsets.UTF_8).length);
                db.insertOrThrow("note_drawings",null,drawing);
                result.put("parent_control",readParent(db,input)).put("child_control",readDrawing(db,input));
                JSONObject combined=new JSONObject();
                try {combined.put("snapshot",snapshot(db,input,true)).put("outcome","readable");}
                catch(SQLiteBlobTooBigException error) {combined.put("outcome","cursor_row_too_large").put("exception",error.getClass().getName()).put("message",error.getMessage());}
                result.put("combined",combined).put("parent_after",readParent(db,input)).put("child_after",readDrawing(db,input));
                result.put("controls_passed",3).put("status","observations_only_NOT_stage_pass");
            }
            try(FileOutputStream out=new FileOutputStream(new File(base,"cursor-result.json"))) {out.write(result.toString(2).getBytes(StandardCharsets.UTF_8));}
            status.putString("status","success");status.putString("nonce",nonce);finish(Activity.RESULT_OK,status);
        } catch(Throwable error) {status.putString("status","failure");status.putString("failure",error.toString());finish(Activity.RESULT_CANCELED,status);}
    }
}
'''

def digest(data):
    return hashlib.sha256(data).hexdigest()

def fixture(root):
    root=Path(root)
    schema_bytes=(root/'app/schemas/com.notessync.app.data.local.AppDatabase/21.json').read_bytes()
    assert digest(schema_bytes)==SCHEMA_SHA
    schema=json.loads(schema_bytes)['database']
    assert schema['identityHash']=='0610c5e174dadda504b83c49ec634110'
    # This fixture documents immutable72 SQL, never the corrected production reader.
    source_bytes=(root/'scripts/fixtures/cursor-window-note-dao-b165.snapshot.txt').read_bytes()
    assert digest(source_bytes)==NOTE_DAO_SHA
    source=source_bytes.decode('utf-8')
    assert source.count('suspend fun getSyncSnapshotSince(')==1
    annotation=source.split('suspend fun getSyncSnapshotSince(',1)[0].rsplit('@Query(',1)[1]
    sql=''.join(json.loads(s) for s in re.findall(r'"(?:\\.|[^"\\])*"',annotation))
    assert sql.startswith('SELECT notes.*') and sql.count('LEFT JOIN note_drawings')==1 and ':since' in sql
    entities={e['tableName']:e for e in schema['entities']}
    def row(table):
        return {f['columnName']:None if not f['notNull'] else ('' if f['affinity']=='TEXT' else 0) for f in entities[table]['fields']}
    book=row('notebooks');book.update(id=7,syncId='f3687362-fddc-4c88-b3a1-0ed5f053c689',name='Cursor audit',createdAt=100,updatedAt=200,dirty=1)
    note=row('notes');note.update(id=42,syncId='36604a08-c143-4385-a629-eac984308048',title='Readable large note',content='n'*(2*1024*1024-64*1024),notebookId=7,createdAt=100,updatedAt=200,dirty=1,taskColor='violet')
    drawing={'version':1,'height':25000,'strokes':[{'id':f'row-{i:03d}-'+'x'*72,'points':[{'x':9999,'y':24999}]*(95 if i==255 else 31),'color':0xff202124,'width':60} for i in range(256)]}
    ink=json.dumps(drawing,separators=(',',':'))
    assert len(ink.encode())==201576 and sum(len(s['points']) for s in drawing['strokes'])==8000
    ddl=[]
    for entity in entities.values():
        ddl.extend(s.replace('${TABLE_NAME}',entity['tableName']) for s in [entity['createSql']]+[i['createSql'] for i in entity['indices']])
    return {'source':SOURCE,'schema_sha256':SCHEMA_SHA,'ddl':ddl,'sync_query':sql,'book':book,'note':note,'drawing_raw':ink}

def verify_result(result, expected, nonce, api):
    assert result['status']=='observations_only_NOT_stage_pass' and result['nonce']==nonce and result['api']==api
    raw=json.dumps(expected,ensure_ascii=False,separators=(',',':')).encode()
    assert result['fixture_sha256']==digest(raw) and result['query_sha256']==digest(expected['sync_query'].encode())
    assert result['source']==SOURCE and result['schema_sha256']==SCHEMA_SHA
    assert result['default_cursor_unchanged'] is True and result['query_inside_transaction'] is True and result['actual_notels_apk_executed'] is False
    assert result['controls_passed']==3
    body=digest(expected['note']['content'].encode());ink=digest(expected['drawing_raw'].encode())
    assert result['without_drawing']=={'body_sha256':body,'drawing_sha256':digest(b'')}
    for key in ['parent_control','parent_after']:
        assert result[key]=={'body_sha256':body,'body_utf8':2031616}
    for key in ['child_control','child_after']:
        assert result[key]=={'drawing_sha256':ink,'drawing_utf8':201576}
    combined=result['combined']
    if combined['outcome']=='cursor_row_too_large':
        assert combined['exception']=='android.database.sqlite.SQLiteBlobTooBigException'
        assert 'Row too big to fit into CursorWindow' in combined['message']
    else:
        assert combined['outcome']=='readable' and combined['snapshot']=={'body_sha256':body,'drawing_sha256':ink}
    return combined['outcome']

def main():
    parser=argparse.ArgumentParser();parser.add_argument('--output',required=True);args=parser.parse_args()
    assert os.environ.get('GITHUB_ACTIONS')=='true','Compile/run disposable APK only in GHA'
    root=Path(__file__).resolve().parents[1];out=Path(args.output);out.mkdir(parents=True,exist_ok=True)
    ui.OUT=out
    ui.root_device()
    api=int(ui.adb('shell','getprop','ro.build.version.sdk').strip());assert api in [28,35]
    data=fixture(root);raw=json.dumps(data,ensure_ascii=False,separators=(',',':')).encode();nonce=uuid.uuid4().hex
    helper=live.LiveHierarchy();original=live.JAVA
    try:
        live.JAVA=JAVA;helper.prepare()
    finally:
        live.JAVA=original
    try:
        remote=f'/sdcard/Android/data/{live.PACKAGE}/files'
        ui.adb('shell','mkdir','-p',remote);ui.adb('shell','rm','-f',remote+'/cursor-result.json')
        with tempfile.TemporaryDirectory(prefix='cursor-fixture-') as folder:
            path=Path(folder)/'cursor-fixture.json';path.write_bytes(raw);ui.adb('push',path,remote+'/cursor-fixture.json')
        status=ui.adb('shell','am','instrument','-w','-e','nonce',nonce,live.PACKAGE+'/.ProbeInstrumentation')
        (out/'instrumentation.txt').write_text(status)
        assert 'INSTRUMENTATION_CODE: -1' in status and 'status=success' in status and 'nonce='+nonce in status,status
        text=ui.adb('shell','cat',remote+'/cursor-result.json');result=json.loads(text)
        outcome=verify_result(result,data,nonce,api)
        (out/'cursor-result.json').write_text(text)
        (out/'fixture-manifest.json').write_text(json.dumps({'source':SOURCE,'schema_sha256':SCHEMA_SHA,'fixture_sha256':digest(raw),'query':data['sync_query'],'query_sha256':digest(data['sync_query'].encode()),'body_utf8':2031616,'drawing_utf8':201576,'nonce':nonce,'api':api,'outcome':outcome,'actual_notels_apk_executed':False},indent=2)+'\n')
        print(json.dumps({'api':api,'outcome':outcome,'controls':3,'actual_notels_apk_executed':False}))
    finally:
        ui.adb('uninstall',live.PACKAGE)
        if helper.temporary is not None: helper.temporary.cleanup()

if __name__=='__main__':main()
