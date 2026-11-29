"""Actual API35 drawing controls after a windowless capture; common find/tap readiness guards."""
from pathlib import Path
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET
import release_settings_gc_probe as probe

class SharedControlReadinessTest(unittest.TestCase):
    def actual(self):
        return ET.parse(Path(__file__).parent/'fixtures/drawing-control-ready-api35.xml').getroot()

    def missing_root(self):
        cause=AssertionError('INSTRUMENTATION_RESULT: failure=java.lang.IllegalStateException: No live active or focused window root; windows=0 activeRoot=null')
        error=AssertionError('No fresh valid non-idle UI hierarchy after5 attempts');error.__cause__=cause
        return error

    def test_observed_no_root_then_actual_redo_control_is_found(self):
        root=self.actual()
        with patch.object(probe,'tree',side_effect=[self.missing_root(),root]) as capture,patch.object(probe.time,'sleep'):
            found,path,box=probe.find('Повторить')
        self.assertIs(found,root);self.assertEqual(capture.call_count,2)
        self.assertTrue(path and box and box[0]<box[2] and box[1]<box[3])

    def test_identical_foreign_controls_are_not_accepted_as_current_app(self):
        foreign=self.actual();foreign.set('root-package','com.android.launcher3');root=self.actual()
        with patch.object(probe,'tree',side_effect=[foreign,root]) as capture,patch.object(probe.time,'sleep'):
            found,_,_=probe.find('Повторить')
        self.assertIs(found,root);self.assertEqual(capture.call_count,2)

    def test_stale_privacy_identity_errors_remain_fatal_without_retry(self):
        for message in ['Identity changed','Private fixture leaked','Stale or empty live hierarchy']:
            with self.subTest(message=message),patch.object(probe,'tree',side_effect=AssertionError(message)) as capture:
                with self.assertRaisesRegex(AssertionError,message):probe.find('Повторить')
            self.assertEqual(capture.call_count,1)

    def test_known_no_root_still_fails_at_existing_fifteen_second_deadline(self):
        with patch.object(probe,'tree',side_effect=self.missing_root()),patch.object(probe.time,'monotonic',side_effect=[0,0,14.9,15]),patch.object(probe.time,'sleep'):
            with self.assertRaisesRegex(AssertionError,'Fresh live control missing'):probe.find('Повторить')

    def test_scroll_budget_remains_nine_gestures_of350ms(self):
        with patch.object(probe,'tree',return_value=self.actual()),patch.object(probe,'adb',return_value='Physical size: 1080x1920') as adb:
            with self.assertRaisesRegex(AssertionError,'Visible control missing'):probe.find('Absent control',scroll=True)
        swipes=[c.args for c in adb.call_args_list if c.args[:3]==('shell','input','swipe')]
        self.assertEqual(len(swipes),9);self.assertTrue(all(c[-1]==350 for c in swipes))

    def test_missing_control_in_ready_window_is_not_reported_as_success(self):
        with patch.object(probe,'tree',return_value=self.actual()) as capture:
            with self.assertRaisesRegex(AssertionError,'Visible control missing'):probe.find('Absent control')
        self.assertEqual(capture.call_count,1)

if __name__=='__main__':unittest.main()
