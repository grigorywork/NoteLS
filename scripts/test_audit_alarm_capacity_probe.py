import unittest,xml.etree.ElementTree as ET,tempfile
from pathlib import Path
from unittest.mock import patch
import audit_alarm_capacity_probe as p


class AlarmCapacityEvidenceTest(unittest.TestCase):
    # Actual immutable72 native28/35 header shapes, replacing only subtask action.
    legacy='    RTC_WAKEUP #0: Alarm{e2f2aaa type 0 when 1795958952000 com.notessync.app}\n      tag=*walarm*:com.notessync.app.ALARM\n'
    modern='    RTC_WAKEUP #8: Alarm{853d3a4 type 0 origWhen 1795959363000 whenElapsed 1096790 com.notessync.app}\n      tag=*walarm*:com.notessync.app.ALARM\n'
    def test_both_observed_platform_shapes_capture_exact_requested_epoch(self):
        self.assertEqual([1795958952000,1795959363000],[r['at'] for r in p.active_alarms(self.legacy+self.modern)])
    def test_other_packages_and_history_text_do_not_count(self):
        for raw in [self.legacy.replace(' com.notessync.app}',' com.notessync.app.other}'),self.legacy.replace(' com.notessync.app}',' android}'),
                    self.legacy.replace('    RTC_WAKEUP #0:','History: RTC_WAKEUP #0:')]:self.assertEqual([],p.active_alarms(raw))
    def test_duplicate_object_wrong_action_wrong_type_and_missing_epoch_are_fatal(self):
        for raw in [self.legacy+self.legacy,self.legacy.replace('app.ALARM','app.OTHER'),self.legacy.replace('RTC_WAKEUP','RTC'),
                    self.legacy.replace(' when 1795958952000',' when missing')]:
            with self.assertRaises(AssertionError):p.active_alarms(raw)
    def test_cleanup_waits_for_service_publication_using_existing_bounded_wait(self):
        live='Current Alarm Manager state:\n'+self.modern
        empty='Current Alarm Manager state:\n  0 pending alarms:\n'
        with patch.object(p.ui,'adb',side_effect=[live,empty]) as adb:
            self.assertEqual(empty,p.wait_no_target_alarms());self.assertEqual(2,adb.call_count)
            self.assertTrue(all(c.args==('shell','dumpsys','alarm') for c in adb.call_args_list))
        # The serial corrective run actually inherited nine previous-probe notes
        # and two notebooks. Isolate before launch; failed/non-emulator clearing
        # must never become an accepted empty baseline.
        import release_alarm_recovery_probe as corrective
        import json
        for replies,accepted,calls in [(['1','Success\n',''],True,3),(['0'],False,1),(['1','Failed'],False,2)]:
            with tempfile.TemporaryDirectory() as temp,patch.object(corrective,'OUT',Path(temp)),patch.object(corrective.ui,'adb',side_effect=replies) as adb:
                proof=Path(temp)/'fixture-isolation.json'
                if accepted:
                    corrective.isolate_disposable_fixture()
                    value=json.loads(proof.read_text())
                    self.assertEqual(value['argv'],['shell','pm','clear',p.ui.PACKAGE])
                    self.assertEqual(value['result'],'Success')
                    self.assertEqual(value['collapse_argv'],['shell','cmd','statusbar','collapse'])
                    self.assertEqual(value['collapse_result'],'')
                    self.assertTrue(value['before_application_launch'])
                else:
                    with self.assertRaises(AssertionError):corrective.isolate_disposable_fixture()
                    self.assertFalse(proof.exists())
                self.assertEqual(adb.call_count,calls)
                self.assertEqual(adb.call_args_list[0].args,('shell','getprop','ro.kernel.qemu'))
                if calls>=2:self.assertEqual(adb.call_args_list[1].args,('shell','pm','clear',p.ui.PACKAGE))
                if calls==3:self.assertEqual(adb.call_args_list[2].args,('shell','cmd','statusbar','collapse'))
    def test_malformed_dump_is_not_zero_alarms(self):
        with patch.object(p.ui,'adb',return_value='not a native alarm dump'):
            with self.assertRaises(AssertionError):p.wait_no_target_alarms()


class DurableRecoveryPrefsEvidenceTest(unittest.TestCase):
    value='<map><boolean name="pending" value="true"/><long name="cursor" value="0"/><long name="revision" value="1"/></map>'
    def test_pending_and_complete_keep_long_cursor_and_revision(self):
        self.assertEqual({'pending':True,'cursor':0,'revision':1},p.prefs(self.value))
        self.assertEqual({'pending':False,'cursor':501,'revision':1},p.prefs(self.value.replace('value="true"','value="false"').replace('name="cursor" value="0"','name="cursor" value="501"')))
    def test_duplicate_missing_unknown_or_wrong_typed_recovery_cannot_claim_success(self):
        for raw in [self.value.replace('</map>','<boolean name="pending" value="false"/></map>'),
                    self.value.replace('<long name="revision" value="1"/>',''),self.value.replace('</map>','<long name="other" value="1"/></map>'),
                    self.value.replace('<long name="cursor"','<int name="cursor"'),self.value.replace('value="true"','value="yes"')]:
            with self.assertRaises(AssertionError):p.prefs(raw)

class ActualHomeCaptureRegressionTest(unittest.TestCase):
    def root(self):
        path=Path(__file__).parent/'fixtures/alarm-capacity-native7-api28-home.xml'
        if not path.exists():path=Path('scripts/fixtures/alarm-capacity-native7-api28-home.xml')
        return ET.parse(path).getroot()
    def test_actual_failed_home_has_Menu_description_and_no_visible_text(self):
        root=self.root()
        self.assertFalse(any('Меню' in n.get('text','') and p.ui.bounds(n) for n in root.iter()))
        p.assert_home(root)
    def test_wrong_package_nonce_label_or_geometry_cannot_be_captured_as_home(self):
        for kind in ['package','nonce','label','bounds']:
            root=self.root()
            if kind=='package':root.set('root-package','other.pkg')
            elif kind=='nonce':root.set('nonce','')
            else:
                menu=next(n for n in root.iter() if n.get('content-desc')=='Меню')
                if kind=='label':menu.set('content-desc','Other')
                else:menu.set('bounds','[0,0][0,0]')
            with self.assertRaises(AssertionError):p.assert_home(root)
    def test_snapshot_checks_its_recorded_XML_with_no_shared_helper_change(self):
        root=self.root()
        with tempfile.TemporaryDirectory() as temp,patch.object(p,'OUT',Path(temp)),patch.object(p.ui,'snapshot') as capture:
            ET.ElementTree(root).write(Path(temp)/'home.xml')
            p.snapshot_home('home')
            capture.assert_called_once_with('home',expected_package=p.ui.PACKAGE)
    def test_wrong_recorded_XML_is_fatal_even_if_capture_returned(self):
        root=self.root();root.set('root-package','other.pkg')
        with tempfile.TemporaryDirectory() as temp,patch.object(p,'OUT',Path(temp)),patch.object(p.ui,'snapshot'):
            ET.ElementTree(root).write(Path(temp)/'home.xml')
            with self.assertRaises(AssertionError):p.snapshot_home('home')


if __name__=='__main__':unittest.main()
