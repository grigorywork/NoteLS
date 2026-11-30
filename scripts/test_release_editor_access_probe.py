import pathlib,unittest,xml.etree.ElementTree as ET
import release_editor_access_probe as p
S=pathlib.Path(__file__).parent
class FixedEditorEvidenceGuards(unittest.TestCase):
 def safe(self):return ET.fromstring('<hierarchy root-package="com.notessync.app" nonce="'+'a'*32+'"><node text="Запись недоступна" bounds="[20,30][300,80]"/></hierarchy>')
 def test_actual_unsafe_signed72_snapshot_is_rejected(self):
  self.assertFalse(p.editor_closed(ET.parse(S/'editor-access-actual72-unsafe.xml').getroot()))
 def test_an_added_generic_label_cannot_hide_the_actual_old_private_nodes(self):
  root=ET.parse(S/'editor-access-actual72-unsafe.xml').getroot();ET.SubElement(root,'node',{'text':'Запись недоступна','bounds':'[10,20][300,80]'})
  self.assertFalse(p.editor_closed(root))
 def test_fresh_generic_control_without_private_content_is_accepted(self):self.assertTrue(p.editor_closed(self.safe()))
 def test_any_clipped_text_or_accessibility_description_with_private_marker_is_rejected(self):
  for key in ['text','content-desc']:
   for secret in [p.TITLE,p.BODY]:
    root=self.safe();ET.SubElement(root,'node',{key:'prefix '+secret+' suffix','bounds':'[0,0][0,0]'});self.assertFalse(p.editor_closed(root))
 def test_empty_wrong_window_or_stale_capture_is_not_clearance(self):
  root=self.safe();root.remove(root[0]);self.assertFalse(p.editor_closed(root))
  root=self.safe();root[0].set('bounds','[0,0][0,0]');self.assertFalse(p.editor_closed(root))
  for key,value in [('nonce',''),('root-package','com.android.launcher3')]:
   root=self.safe();root.set(key,value)
   with self.assertRaises(AssertionError):p.editor_closed(root)
 def test_badging_accepts_only_candidate_version_code_nondebug_min26target35(self):
  raw="package: name='com.notessync.app' versionCode='96' versionName='1.10.73'\nminSdkVersion:'26'\ntargetSdkVersion:'35'\n"
  self.assertEqual(96,p.assert_badging(raw)['code'])
  for value in [raw.replace("versionCode='96'","versionCode='95'"),raw.replace("versionName='1.10.73'","versionName='1.10.72'"),raw+"application-debuggable\n",raw+"sdkVersion:'26'\n",raw.replace("minSdkVersion:'26'","minSdkVersion:'25'")]:
   with self.assertRaises(AssertionError):p.assert_badging(value)
if __name__=='__main__':unittest.main()
