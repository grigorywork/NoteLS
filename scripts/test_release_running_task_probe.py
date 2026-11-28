"""Host-only regressions for the observed Android 35 notification-shade transition."""
import copy
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path
from unittest.mock import patch
import release_running_task_probe as probe


class NotificationReadinessTest(unittest.TestCase):
    def actual(self):
        return ET.parse(Path(__file__).parent/'fixtures/subtask-shade-api35.xml').getroot()

    def no_root(self):
        try:
            raise AssertionError('INSTRUMENTATION_RESULT: failure=java.lang.IllegalStateException: No live active or focused window root')
        except AssertionError as cause:
            error = AssertionError('No fresh valid non-idle UI hierarchy after 5 attempts')
            error.__cause__ = cause
            return error

    def expanded(self, title='Subtask typed'):
        root = ET.Element('hierarchy', {'root-package':'com.android.systemui'})
        row = ET.SubElement(root, 'node')
        ET.SubElement(row, 'node', {'text':title})
        ET.SubElement(row, 'node', {'text':'Пауза','clickable':'true','bounds':'[100,200][300,300]'})
        return root

    def test_observed_no_root_then_actual_fresh_shade_is_ready(self):
        root = self.actual()
        with patch.object(probe.ui, 'tree', side_effect=[self.no_root(),root]), patch.object(probe.time,'sleep'):
            self.assertIs(probe.notification_tree('Subtask typed'), root)

    def test_wrong_window_and_missing_target_never_become_ready(self):
        wrong = copy.deepcopy(self.actual());wrong.set('root-package','com.android.launcher3')
        root = self.actual()
        with patch.object(probe.ui,'tree',side_effect=[wrong,self.expanded('Other task'),root]), patch.object(probe.time,'sleep'):
            self.assertIs(probe.notification_tree('Subtask typed'),root)

    def test_invalid_or_stale_capture_remains_fatal(self):
        for message in ['Stale nonce','Invalid hierarchy','INSTRUMENTATION_RESULT: status=failure different error']:
            with self.subTest(message=message), patch.object(probe.ui,'tree',side_effect=AssertionError(message)):
                with self.assertRaisesRegex(AssertionError,message):probe.notification_tree('Subtask typed')

    def test_same_fifteen_second_deadline_fails_without_any_tap(self):
        with patch.object(probe.ui,'tree',side_effect=self.no_root()) as tree, patch.object(probe.ui,'adb') as adb, \
                patch.object(probe.time,'monotonic',side_effect=[0,0,14.9,15]), patch.object(probe.time,'sleep'):
            with self.assertRaisesRegex(AssertionError,'Fresh SystemUI task notification missing'):
                probe.notification_tree('Subtask typed')
            self.assertEqual(tree.call_count,2);adb.assert_not_called()

    def test_actual_collapsed_group_expands_then_only_requested_action_is_tapped(self):
        with patch.object(probe.ui,'tree',side_effect=[self.no_root(),self.actual(),self.expanded()]), \
                patch.object(probe.ui,'adb',return_value='') as adb, patch.object(probe.time,'sleep'):
            probe.tap_notification_action('Subtask typed','Пауза',{'Subtask countdown','Защищённая запись'})
            taps=[call.args for call in adb.call_args_list if call.args[:3]==('shell','input','tap')]
            self.assertEqual(len(taps),2)
            self.assertEqual(taps[-1],('shell','input','tap',200,250))

    def test_other_notification_action_is_never_selected(self):
        root=self.expanded('Subtask countdown')
        ET.SubElement(root,'node',{'text':'Subtask typed','clickable':'true','bounds':'[0,400][300,500]'})
        with patch.object(probe,'notification_tree',return_value=root),patch.object(probe.ui,'adb',return_value='Physical size: 1080x1920') as adb:
            with self.assertRaisesRegex(AssertionError,'Unique action missing'):
                probe.tap_notification_action('Subtask typed','Пауза',{'Subtask countdown'})
            self.assertFalse(any(c.args[:3]==('shell','input','tap') for c in adb.call_args_list))


if __name__ == '__main__':
    unittest.main()
