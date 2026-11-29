"""Actual API35 notification window after a missing-root snapshot; no SDK/emulator execution."""
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET
import release_settings_gc_probe as probe

class SnapshotReadinessTest(unittest.TestCase):
    def actual(self):
        return ET.parse(Path(__file__).parent/'fixtures/notification-transient-root-api35.xml').getroot()
    def no_root(self):
        cause=AssertionError('No live active or focused window root; windows=0 activeRoot=null')
        error=AssertionError('No fresh valid non-idle UI hierarchy after5 attempts');error.__cause__=cause
        return error
    def test_observed_no_root_then_fresh_notification_snapshot_uses_same_xml(self):
        root=self.actual()
        with tempfile.TemporaryDirectory() as folder,patch.object(probe,'OUT',Path(folder)),patch.object(probe,'tree',side_effect=[self.no_root(),root]) as tree,patch.object(probe,'adb',return_value=b'png') as adb,patch.object(probe.time,'sleep'):
            probe.snapshot('notification')
            self.assertEqual(ET.parse(Path(folder)/'notification.xml').getroot().attrib,root.attrib)
            self.assertEqual((Path(folder)/'notification.png').read_bytes(),b'png');self.assertEqual(tree.call_count,2)
            adb.assert_called_once_with('exec-out','screencap','-p',binary=True)
    def test_persistent_no_root_keeps_existing_fifteen_second_deadline(self):
        with tempfile.TemporaryDirectory() as folder,patch.object(probe,'OUT',Path(folder)),patch.object(probe,'tree',side_effect=self.no_root()) as tree,patch.object(probe,'adb') as adb,patch.object(probe.time,'monotonic',side_effect=[0,0,15]),patch.object(probe.time,'sleep'):
            with self.assertRaisesRegex(AssertionError,'Fresh live control missing'):probe.snapshot('notification')
            self.assertFalse((Path(folder)/'notification.xml').exists());adb.assert_not_called();self.assertEqual(tree.call_count,1)
    def test_missing_package_cannot_create_an_empty_default_snapshot(self):
        with tempfile.TemporaryDirectory() as folder,patch.object(probe,'OUT',Path(folder)),patch.object(probe,'tree',return_value=ET.Element('hierarchy')),patch.object(probe,'adb',return_value=b'png') as adb,patch.object(probe.time,'monotonic',side_effect=[0,0,15]),patch.object(probe.time,'sleep'):
            with self.assertRaisesRegex(AssertionError,'Fresh live control missing'):probe.snapshot('notification')
            adb.assert_not_called()
    def test_explicit_systemui_rejects_current_app_before_notification_window(self):
        root=self.actual();wrong=ET.fromstring(ET.tostring(root));wrong.set('root-package',probe.PACKAGE)
        with tempfile.TemporaryDirectory() as folder,patch.object(probe,'OUT',Path(folder)),patch.object(probe,'tree',side_effect=[wrong,root]) as tree,patch.object(probe,'adb',return_value=b'png'),patch.object(probe.time,'sleep'):
            probe.snapshot('notification',expected_package='com.android.systemui')
            self.assertEqual(tree.call_count,2);self.assertEqual(ET.parse(Path(folder)/'notification.xml').getroot().get('root-package'),'com.android.systemui')
    def test_stale_privacy_identity_captures_are_fatal_without_snapshot(self):
        for message in ['Stale or empty live hierarchy','Private fixture leaked','Identity changed']:
            with self.subTest(message=message),tempfile.TemporaryDirectory() as folder,patch.object(probe,'OUT',Path(folder)),patch.object(probe,'tree',side_effect=AssertionError(message)) as tree,patch.object(probe,'adb') as adb:
                with self.assertRaisesRegex(AssertionError,message):probe.snapshot('notification')
                self.assertEqual(tree.call_count,1);adb.assert_not_called()
    def test_ready_default_current_window_still_needs_exactly_one_capture(self):
        root=self.actual()
        with tempfile.TemporaryDirectory() as folder,patch.object(probe,'OUT',Path(folder)),patch.object(probe,'tree',return_value=root) as tree,patch.object(probe,'adb',return_value=b'png') as adb:
            probe.snapshot('notification');tree.assert_called_once_with();adb.assert_called_once_with('exec-out','screencap','-p',binary=True)

if __name__=='__main__':unittest.main()
