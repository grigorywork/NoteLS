"""Actual failed API35 settings window and same-run visible Glass row; host only."""
from pathlib import Path
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET
import release_launcher_icon_probe as probe

class LauncherControlReadinessTest(unittest.TestCase):
    def actual(self,name='transient-root'):
        return ET.parse(Path(__file__).parent/f'fixtures/launcher-settings-{name}-api35.xml').getroot()
    def no_root(self):
        cause=AssertionError('No live active or focused window root; windows=0 activeRoot=null')
        error=AssertionError('No fresh valid non-idle UI hierarchy after5 attempts');error.__cause__=cause
        return error
    def test_actual_no_root_then_settings_scrolls_to_whole_glass_row(self):
        initial=self.actual();ready=self.actual('glass-ready')
        box,viewport=probe.icon_target(ready,'Розовое стекло');self.assertIsNotNone(box)
        with patch.object(probe.ui,'tree',side_effect=[self.no_root(),initial,ready]) as tree,patch.object(probe.ui,'adb',return_value='Physical size: 1080x1920') as adb,patch.object(probe.time,'sleep'):
            value=probe.tap_icon('Розовое стекло')
        self.assertEqual(tree.call_count,3);self.assertEqual(value['row_bounds'],box);self.assertEqual(value['viewport_bounds'],viewport)
        swipes=[c.args for c in adb.call_args_list if c.args[:3]==('shell','input','swipe')];self.assertEqual(len(swipes),1);self.assertEqual(swipes[0][-1],350)
        taps=[c.args for c in adb.call_args_list if c.args[:3]==('shell','input','tap')];self.assertEqual(taps,[('shell','input','tap',*value['tap'])])
    def test_persistent_no_root_obeys_existing_fifteen_second_deadline(self):
        with patch.object(probe.ui,'tree',side_effect=self.no_root()) as tree,patch.object(probe.ui,'adb') as adb,patch.object(probe.time,'monotonic',side_effect=[0,0,15]),patch.object(probe.time,'sleep'):
            with self.assertRaisesRegex(AssertionError,'Fresh launcher icon settings hierarchy missing'):probe.tap_icon('Розовое стекло')
        self.assertEqual(tree.call_count,1);adb.assert_not_called()
    def test_wrong_package_with_matching_icon_row_is_fatal_without_tap(self):
        root=self.actual('glass-ready');root.set('root-package','com.android.launcher3')
        with patch.object(probe.ui,'tree',return_value=root),patch.object(probe.ui,'adb') as adb:
            with self.assertRaisesRegex(AssertionError,'Wrong launcher icon settings window'):probe.tap_icon('Розовое стекло')
        adb.assert_not_called()
    def test_identity_privacy_stale_errors_remain_fatal_without_retries(self):
        for message in ['Identity changed','Private fixture leaked','Stale or empty live hierarchy']:
            with self.subTest(message=message),patch.object(probe.ui,'tree',side_effect=AssertionError(message)) as tree,patch.object(probe.ui,'adb') as adb:
                with self.assertRaisesRegex(AssertionError,message):probe.tap_icon('Розовое стекло')
            self.assertEqual(tree.call_count,1);adb.assert_not_called()
    def test_absent_icon_keeps_nine_scrolls_of350ms_without_success(self):
        with patch.object(probe.ui,'tree',return_value=self.actual()) as tree,patch.object(probe.ui,'adb',return_value='Physical size: 1080x1920') as adb:
            with self.assertRaisesRegex(AssertionError,'Fully visible icon choice missing'):probe.tap_icon('Розовое стекло')
        self.assertEqual(tree.call_count,9);swipes=[c.args for c in adb.call_args_list if c.args[:3]==('shell','input','swipe')]
        self.assertEqual(len(swipes),9);self.assertTrue(all(c[-1]==350 for c in swipes));self.assertFalse(any(c.args[:3]==('shell','input','tap') for c in adb.call_args_list))
    def test_clipped_actual_row_cannot_be_tapped_under_navigation_bar(self):
        root=self.actual('glass-ready');path=probe.ui.match_path(root,'Значок: Розовое стекло')
        row=next(n for n in reversed(path) if n.get('checkable')=='true');box,viewport=probe.icon_target(root,'Розовое стекло')
        row.set('bounds',f'[{box[0]},{viewport[3]-20}][{box[2]},{viewport[3]+100}]')
        with patch.object(probe.ui,'tree',return_value=root),patch.object(probe.ui,'adb',return_value='Physical size: 1080x1920') as adb:
            with self.assertRaisesRegex(AssertionError,'Fully visible icon choice missing'):probe.tap_icon('Розовое стекло')
        self.assertFalse(any(c.args[:3]==('shell','input','tap') for c in adb.call_args_list))

if __name__=='__main__':unittest.main()
