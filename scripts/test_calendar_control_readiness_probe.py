"""Observed API35 no-root publication must not bypass the existing finite UI readiness wait."""
from pathlib import Path
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET
import release_calendar_typography_probe as probe

NO_ROOT='INSTRUMENTATION_RESULT: failure=java.lang.IllegalStateException: No live active or focused window root; windows=0 activeRoot=null\nINSTRUMENTATION_RESULT: status=failure\nINSTRUMENTATION_CODE: 0\n'

class CalendarControlReadinessTest(unittest.TestCase):
    def actual(self):
        return ET.parse(Path(__file__).parent/'fixtures/calendar-control-ready-api35.xml').getroot()

    def missing_root(self):
        error=AssertionError('No fresh valid non-idle UI hierarchy after5 attempts')
        error.__cause__=AssertionError(NO_ROOT)
        return error

    def test_observed_no_root_then_actual_ready_controls_taps_exact_visible_row(self):
        root=self.actual()
        with patch.object(probe.ui,'tree',side_effect=[self.missing_root(),root]) as capture,patch.object(probe.ui,'adb') as adb,patch.object(probe.running.time,'sleep'):
            box=probe.tap('Стандартный')
        self.assertEqual(capture.call_count,2)
        adb.assert_called_once_with('shell','input','tap',(box[0]+box[2])//2,(box[1]+box[3])//2)

    def test_foreign_window_with_identical_labels_is_fatal_before_tap(self):
        root=self.actual();root.set('root-package','com.android.launcher3')
        with patch.object(probe.ui,'tree',return_value=root),patch.object(probe.ui,'adb') as adb:
            with self.assertRaisesRegex(AssertionError,'Wrong calendar control window'):probe.tap('Стандартный')
        adb.assert_not_called()

    def test_identity_and_stale_capture_failures_are_never_retried(self):
        for message in ['Identity changed','Stale or empty live hierarchy','Private fixture leaked']:
            with self.subTest(message=message),patch.object(probe.ui,'tree',side_effect=AssertionError(message)) as capture,patch.object(probe.ui,'adb') as adb:
                with self.assertRaisesRegex(AssertionError,message):probe.tap('Стандартный')
            self.assertEqual(capture.call_count,1);adb.assert_not_called()

    def test_missing_root_remains_fatal_at_existing_fifteen_second_deadline(self):
        with patch.object(probe.ui,'tree',side_effect=self.missing_root()),patch.object(probe.ui,'adb') as adb,patch.object(probe.running.time,'monotonic',side_effect=[0,0,14.9,15]),patch.object(probe.running.time,'sleep'):
            with self.assertRaisesRegex(AssertionError,'Fresh calendar control hierarchy missing'):probe.tap('Стандартный')
        adb.assert_not_called()

    def test_dismissed_popup_remains_fatal_without_click_or_scroll(self):
        with patch.object(probe.ui,'tree',return_value=self.actual()),patch.object(probe.ui,'adb') as adb:
            with self.assertRaisesRegex(AssertionError,'Font popup dismissed'):probe.tap('Моноширинный',popup=True)
        adb.assert_not_called()

    def test_scroll_budget_and_gesture_duration_remain_twenty_four_and350ms(self):
        with patch.object(probe.ui,'tree',return_value=self.actual()),patch.object(probe.ui,'adb') as adb:
            with self.assertRaisesRegex(AssertionError,'Reachable control missing'):probe.tap('Absent control')
        self.assertEqual(adb.call_count,24)
        self.assertTrue(all(c.args[:3]==('shell','input','swipe') and c.args[-1]==350 for c in adb.call_args_list))

if __name__=='__main__':unittest.main()
