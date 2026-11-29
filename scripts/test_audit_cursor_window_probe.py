"""Negative controls for accepting independent Android cursor diagnostic evidence."""
import copy
import json
from pathlib import Path
import sqlite3
import unittest
import audit_cursor_window_probe as probe

class CursorDiagnosticEvidenceTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.fixture=probe.fixture(Path(__file__).resolve().parents[1])
        body=probe.digest(cls.fixture['note']['content'].encode())
        ink=probe.digest(cls.fixture['drawing_raw'].encode())
        cls.result={'status':'observations_only_NOT_stage_pass','nonce':'a'*32,'api':28,
            'fixture_sha256':probe.digest(json.dumps(cls.fixture,ensure_ascii=False,separators=(',',':')).encode()),
            'query_sha256':probe.digest(cls.fixture['sync_query'].encode()),'source':probe.SOURCE,'schema_sha256':probe.SCHEMA_SHA,
            'default_cursor_unchanged':True,'query_inside_transaction':True,'actual_notels_apk_executed':False,
            'controls_passed':3,'without_drawing':{'body_sha256':body,'drawing_sha256':probe.digest(b'')},
            'parent_control':{'body_sha256':body,'body_utf8':2031616},'parent_after':{'body_sha256':body,'body_utf8':2031616},
            'child_control':{'drawing_sha256':ink,'drawing_utf8':201576},'child_after':{'drawing_sha256':ink,'drawing_utf8':201576},
            'combined':{'outcome':'cursor_row_too_large','exception':'android.database.sqlite.SQLiteBlobTooBigException',
                        'message':'Row too big to fit into CursorWindow requiredPos=0, totalRows=1'}}

    def test_historical_source_is_exactly_pinned_to_the_recorded_original72(self):
        root=Path(__file__).resolve().parents[1]
        raw=(root/'scripts/fixtures/cursor-window-note-dao-b165.snapshot.txt').read_bytes()
        self.assertEqual(probe.SOURCE,'b165e4877d49ed883284ace95ceabb3d6ff46974')
        self.assertEqual(probe.digest(raw),'3a12ef5dd7145b82ed5e96a6fe33a6e9da7630afd8749c0d5949ca88fe928a1c')
        self.assertEqual(self.fixture['source'],probe.SOURCE)

    def test_authoritative_schema_and_exact_extracted_query_accept_fixture(self):
        with sqlite3.connect(':memory:') as db:
            db.execute('PRAGMA foreign_keys=ON')
            for statement in self.fixture['ddl']:db.execute(statement)
            for table,key in [('notebooks','book'),('notes','note')]:
                row=self.fixture[key]
                db.execute('INSERT INTO '+table+'('+','.join(row)+') VALUES('+','.join('?' for _ in row)+')',list(row.values()))
            db.row_factory=sqlite3.Row
            rows=db.execute(self.fixture['sync_query'],{'since':-2**63}).fetchall()
            self.assertEqual(len(rows),1)
            self.assertEqual(rows[0]['linkedNotebookSyncId'],self.fixture['book']['syncId'])
            self.assertEqual(rows[0]['content'],self.fixture['note']['content'])
            self.assertEqual(rows[0]['linkedDrawingData'],'')

    def test_both_native_observation_outcomes_are_recorded_without_claiming_apk_pass(self):
        self.assertEqual(probe.verify_result(self.result,self.fixture,'a'*32,28),'cursor_row_too_large')
        readable=copy.deepcopy(self.result)
        readable['combined']={'outcome':'readable','snapshot':{'body_sha256':self.result['parent_control']['body_sha256'],
                                                            'drawing_sha256':self.result['child_control']['drawing_sha256']}}
        self.assertEqual(probe.verify_result(readable,self.fixture,'a'*32,28),'readable')

    def test_stale_nonce_wrong_api_or_changed_query_cannot_be_accepted(self):
        for field,value in [('nonce','b'*32),('api',35),('query_sha256','0'*64),('fixture_sha256','0'*64)]:
            changed=copy.deepcopy(self.result);changed[field]=value
            with self.subTest(field=field),self.assertRaises(AssertionError):
                probe.verify_result(changed,self.fixture,'a'*32,28)

    def test_failure_in_positive_controls_or_after_query_data_cannot_be_hidden(self):
        for field in ['parent_control','parent_after','child_control','child_after']:
            changed=copy.deepcopy(self.result)
            changed[field][next(key for key in changed[field] if key.endswith('sha256'))]='0'*64
            with self.subTest(field=field),self.assertRaises(AssertionError):
                probe.verify_result(changed,self.fixture,'a'*32,28)

    def test_arbitrary_sql_exception_or_apk_claim_is_rejected(self):
        changed=copy.deepcopy(self.result);changed['combined']['exception']='android.database.sqlite.SQLiteException'
        with self.assertRaises(AssertionError):probe.verify_result(changed,self.fixture,'a'*32,28)
        changed=copy.deepcopy(self.result);changed['actual_notels_apk_executed']=True
        with self.assertRaises(AssertionError):probe.verify_result(changed,self.fixture,'a'*32,28)

if __name__=='__main__':unittest.main()
