import json,hashlib,tempfile,unittest
from contextlib import closing
import sqlite3
from pathlib import Path
from copy import deepcopy
import corrective_outcomes as p
from corrective_release_binding import assert_badging, bind, require_schema, PIN
S=Path(__file__).parent
class ActualUnsafeReleaseRejectionTest(unittest.TestCase):
    def fixture(self,name):
        raw=(S/'fixtures/corrective72'/str(name+'.json')).read_bytes()
        manifest=json.loads((S/'fixtures/corrective72-manifest.json').read_text())
        self.assertEqual(hashlib.sha256(raw).hexdigest(),manifest[name]['json_sha256']);return json.loads(raw)
    def test_actual72_large_cursor_crash_is_not_corrective_open_success(self):
        value=self.fixture('large72')
        with self.assertRaises(AssertionError):p.large(value)
    def test_actual72_public_reserved_intent_overwrite_is_rejected(self):
        with self.assertRaises(AssertionError):p.quick(self.fixture('quick72')['cases'])
    def test_actual72_peer_overwrite_is_rejected_even_if_success_boolean_is_forged(self):
        cases=self.fixture('peer72')['cases']
        for row in cases:row['peer_body_preserved']=True
        with self.assertRaises(AssertionError):p.peer(cases)
    def test_actual72_system_notification_title_is_rejected_even_if_boolean_is_forged(self):
        value=self.fixture('posted72');value['owner_text_masked_or_cancelled']=True
        with self.assertRaises(AssertionError):p.posted(value)
    def test_actual35_quota_missing_pending_false_rejected_even_if_boolean_is_forged(self):
        value=self.fixture('capacity72');value['missing_after_recovery_marked_complete']=False
        with self.assertRaises(AssertionError):p.capacity(value)
    def test_actual28_full_publication_positive_control_is_retained(self):p.capacity(self.fixture('capacity28positive'))
    def test_pending_partial_publication_is_accepted_without_claiming_all_alarms_scheduled(self):
        value=self.fixture('capacity72');value['recovery']['pending']=True;value['missing_after_recovery_marked_complete']=False;p.capacity(value)
    def test_binding_rejects_old_version_wrong_signature_and_actual_different_apk_bytes(self):
        with tempfile.TemporaryDirectory() as d:
            apk=Path(d)/'synthetic-bytes';apk.write_bytes(b'NOT_AN_APK');binding=Path(d)/'binding.json'
            value={'status':'independent_input_verified_NOT_runtime_pass','source':'a'*40,'apk_sha256':hashlib.sha256(apk.read_bytes()).hexdigest(),'certificate_sha256':PIN,'non_debuggable':True,'version':'1.10.73','code':96,'room':21,'signed_run_id':'123'}
            for mutation in [{'version':'1.10.72'},{'code':95},{'certificate_sha256':'0'*64},{'apk_sha256':'0'*64},{'source':'invalid'},{'signed_run_id':'0'}]:
                binding.write_text(json.dumps(value|mutation))
                with self.assertRaises(AssertionError):bind(apk,binding)
            newer = value | {'version': '1.10.74', 'code': 97, 'room': 22}
            binding.write_text(json.dumps(newer))
            self.assertEqual((newer['source'], newer['apk_sha256']), bind(apk, binding))
            badging = "package: name='com.notessync.app' versionCode='97' versionName='1.10.74'\nsdkVersion:'26'\ntargetSdkVersion:'35'\n"
            self.assertEqual(22, assert_badging(badging)['room'])
            binding.write_text(json.dumps(newer | {'room': 21}))
            with self.assertRaises(AssertionError): bind(apk, binding)
            latest = value | {'version': '1.10.93', 'code': 114, 'room': 26}
            binding.write_text(json.dumps(latest))
            self.assertEqual((latest['source'], latest['apk_sha256']), bind(apk, binding))
            self.assertEqual(26, assert_badging(badging.replace("'97'", "'114'").replace("'1.10.74'", "'1.10.93'"))['room'])
            binding.write_text(json.dumps(latest | {'room': 24}))
            with self.assertRaises(AssertionError): bind(apk, binding)
        with closing(sqlite3.connect(':memory:')) as db:
            db.execute('PRAGMA user_version = 26')
            db.execute('CREATE TABLE room_master_table(id INTEGER PRIMARY KEY, identity_hash TEXT)')
            db.execute('INSERT INTO room_master_table VALUES(42, ?)', ('b71981405a3349c561335e713f65fae7',))
            require_schema(db, 26)
            with self.assertRaises(AssertionError): require_schema(db, 24)
            db.execute('UPDATE room_master_table SET identity_hash = ?', ('0' * 32,))
            with self.assertRaises(AssertionError): require_schema(db, 26)
