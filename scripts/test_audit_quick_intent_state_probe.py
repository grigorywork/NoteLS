import unittest,xml.etree.ElementTree as ET
import audit_quick_intent_state_probe as p
from quick_intent_caller import JAVA,MANIFEST

# Layout shapes from actual earlier API28/35 dumps; values synthetic, not a new actual QuickNote proof.
def fixture(api=28,uid=10123,package=p.CALLER,task=42):
    spaces=' ' if api==28 else '  '
    return f'''Activity dump
  mResumedActivity: ActivityRecord{{123 u0 com.notessync.app/.widget.QuickNoteActivity t{task}}}

    * Hist{spaces}#0: ActivityRecord{{123 u0 com.notessync.app/.widget.QuickNoteActivity t{task}}}
      packageName=com.notessync.app processName=com.notessync.app
      launchedFromUid={uid} launchedFromPackage={package} userId=0
      app=ProcessRecord{{456 789:com.notessync.app/u0a45}}
      Intent {{ cmp=com.notessync.app/.widget.QuickNoteActivity }}
'''
class CallerGuards(unittest.TestCase):
    def test_both_actual_layout_shapes_parse_expected_separate_uid(self):
        for api in [28,35]:self.assertEqual({'task':42,'launched_from_uid':10123,'launched_from_package':p.CALLER},p.launch_record(fixture(api),10123))
    def test_root_shell_and_wrong_package_never_count_as_normal_caller(self):
        for uid,package in [(0,p.CALLER),(2000,'com.android.shell'),(10123,'wrong.package')]:
            with self.assertRaises(AssertionError):p.launch_record(fixture(uid=uid,package=package),10123)
    def test_missing_current_activity_never_accepts_old_history(self):
        raw=fixture().replace('mResumedActivity','mOldActivity')
        with self.assertRaises(AssertionError):p.launch_record(raw,10123)
    def test_only_resumed_target_record_is_used(self):
        raw=fixture()+'\n    * Hist #1: ActivityRecord{old u0 com.notessync.app/.widget.QuickNoteActivity t41}\n      launchedFromUid=0 launchedFromPackage=com.android.shell\n'
        self.assertEqual(42,p.launch_record(raw,10123)['task'])
    def test_package_uid_exact_and_not_shell(self):
        self.assertEqual(10123,p.package_uid('package:'+p.CALLER+' uid:10123\n',p.CALLER))
        for text in ['package:wrong uid:10123\n','package:'+p.CALLER+' uid:0\n',('package:'+p.CALLER+' uid:10123\n')*2]:
            with self.assertRaises(AssertionError):p.package_uid(text,p.CALLER)
    def test_day_list_payload_is_not_textfield_evidence(self):
        r=ET.fromstring('<hierarchy nonce="'+'a'*32+'"><node class="android.widget.TextView" text="'+p.PAYLOAD+'" bounds="[0,0][50,50]"/></hierarchy>')
        self.assertFalse(p.visible(r,p.PAYLOAD,edit=True));self.assertTrue(p.visible(r,p.PAYLOAD))
        r[0].set('class','android.widget.EditText');self.assertTrue(p.visible(r,p.PAYLOAD,edit=True))
    def test_nonce_and_synthetic_fixture_boundary(self):
        with self.assertRaises(AssertionError):p.visible(ET.fromstring('<hierarchy/>'),'x')
        self.assertIn('quick-intent-(public|protected)-(28|35)',JAVA)
        self.assertNotIn('uses-permission',MANIFEST);self.assertNotIn('sharedUserId',MANIFEST)
if __name__=='__main__':unittest.main()
