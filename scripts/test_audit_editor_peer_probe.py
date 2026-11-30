import tempfile,unittest
from pathlib import Path
from unittest.mock import patch
import audit_editor_peer_probe as p

class FrozenFixtureReadTest(unittest.TestCase):
    def states(self):
        return '/proc/4123/task/4123/status:State:\tT (stopped)\n/proc/4123/task/4125/status:State:\tT (stopped)\n'
    def test_requires_all_unique_stopped_threads_and_main_pid(self):
        self.assertEqual(['4123','4125'],p.frozen_threads(self.states(),'4123'))
        bad=[self.states().replace('T (stopped)','S (sleeping)',1),self.states().replace('/4123/','/9999/',1),
             self.states().splitlines()[1],self.states()+self.states().splitlines()[0],self.states().replace('T (stopped)','t (tracing stop)'), '']
        for raw in bad:
            with self.assertRaises(AssertionError):p.frozen_threads(raw,'4123')
    def test_untrusted_pid_and_multiple_processes_rejected(self):
        for raw in ['','0','4123 4125','4123;echo bad','-2','4123\n4125']:
            with self.assertRaises(AssertionError):p.single_pid(raw)
        self.assertEqual('4123',p.single_pid('4123\n'))
    def test_read_failure_always_resumes_exact_same_process_without_db_write(self):
        calls=[]
        def adb(*args):
            calls.append(args)
            if args[:2]==('shell','pidof'):return '4123\n'
            if args[:3]==('shell','kill','-STOP') or args[:3]==('shell','kill','-CONT'):return ''
            if len(args)==2 and args[0]=='shell' and args[1].startswith('grep -H'):return self.states()
            if args[0]=='pull':raise OSError('synthetic pull failure')
            self.fail('Unexpected command '+str(args))
        with tempfile.TemporaryDirectory() as folder,patch.object(p,'OUT',Path(folder)),patch.object(p.ui,'adb',side_effect=adb):
            with self.assertRaisesRegex(OSError,'synthetic pull failure'):p.read_live('failure',7)
        self.assertEqual(1,sum(x[:3]==('shell','kill','-STOP') for x in calls))
        self.assertEqual(1,sum(x[:3]==('shell','kill','-CONT') for x in calls))
        self.assertEqual(('shell','kill','-CONT','4123'),calls[-2])
        self.assertEqual(('shell','pidof',p.ui.PACKAGE),calls[-1])
        self.assertFalse(any(x[0]=='push' or any('UPDATE ' in str(a) for a in x) for x in calls))

class MetadataObservationGuardsTest(unittest.TestCase):
    def base(self):return {'id':7,'syncId':'synthetic','notebookId':3,'title':'title','content':'A','isTask':1,'createdAt':100,'updatedAt':200,'dirty':0,'isFavorite':0,'isDeleted':0,'isPurged':0}
    def test_expected_metadata_and_body_observations_allowed(self):
        old=self.base();p.invariant(old,old|{'content':'A PEER_B','updatedAt':201,'dirty':1,'isFavorite':1})
        # Actual failed final snapshot: body B is visible while the title is above the IME viewport.
        # Exercise only the post-commit capture preparation; every original invariant remains above.
        import release_editor_peer_save_probe as corrective
        import json,xml.etree.ElementTree as ET
        root=ET.fromstring((Path(__file__).parent/'fixtures/peer-api28-final-keyboard-body.xml').read_text())
        body='Original_plain_peer PEER_B'
        for shown in [True,False]:
            calls=[]
            def adb(*args):
                calls.append(args)
                if args==('shell','dumpsys','input_method'):return 'mInputShown='+str(shown).lower()
                if args==('shell','pidof',corrective.ui.PACKAGE):return '3372'
                if args==('shell','input','keyevent','KEYCODE_BACK'):return ''
                if args==('shell','input','swipe',540,343,540,553,250):return ''
                self.fail('Unexpected snapshot-preparation command '+str(args))
            with tempfile.TemporaryDirectory() as folder,patch.object(corrective,'OUT',Path(folder)),patch.object(corrective.ui,'adb',side_effect=adb):
                corrective.prepare_final_snapshot('case',root,'3372',body)
                proof=json.loads((Path(folder)/'case-final-viewport.json').read_text())
            self.assertEqual(shown,proof['keyboard_shown'])
            self.assertEqual(int(shown),sum(x[:3]==('shell','input','keyevent') for x in calls))
            self.assertEqual(1,sum(x[:3]==('shell','input','swipe') for x in calls))
            self.assertEqual([0,238,1080,658],proof['body_bounds'])
            self.assertFalse(any('text' in x or 'push' in x for x in calls))
        for raw,pid in [('unrecognized-native-state','3372'),('mInputShown=true','9999')]:
            def invalid(*args):
                if args==('shell','dumpsys','input_method'):return raw
                if args==('shell','pidof',corrective.ui.PACKAGE):return '3372'
                return ''
            with tempfile.TemporaryDirectory() as folder,patch.object(corrective,'OUT',Path(folder)),patch.object(corrective.ui,'adb',side_effect=invalid):
                with self.assertRaises(AssertionError):corrective.prepare_final_snapshot('bad',root,pid,body)
    def test_wrong_identity_owner_title_deleted_and_earlier_revision_rejected(self):
        old=self.base()
        for values in [{'syncId':'other'},{'id':8},{'notebookId':None},{'title':'other'},{'isTask':0},{'createdAt':101},{'isDeleted':1},{'isPurged':1},{'updatedAt':199}]:
            with self.assertRaises(AssertionError):p.invariant(old,old|values)

if __name__=='__main__':unittest.main()
