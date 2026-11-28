"""Expected-window navigation after the actual Android35 calendar-reset restart."""
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path
from unittest.mock import patch
import release_settings_gc_probe as probe


class SettingsNavigationTest(unittest.TestCase):
    def actual(self):
        return ET.parse(Path(__file__).parent/'fixtures/calendar-reset-home-api35.xml').getroot()

    def control(self, label):
        root=ET.Element('hierarchy',{'root-package':probe.PACKAGE})
        ET.SubElement(root,'node',{'text':label,'clickable':'true','bounds':'[10,20][110,120]'})
        return root

    def no_root(self):
        cause=AssertionError('INSTRUMENTATION_RESULT: failure=java.lang.IllegalStateException: No live active or focused window root')
        error=AssertionError('No fresh valid non-idle UI hierarchy after5 attempts');error.__cause__=cause
        return error

    def test_actual_home_after_observed_restart_failure_is_ready(self):
        root=self.actual()
        with patch.object(probe,'tree',side_effect=[self.no_root(),root]),patch.object(probe.time,'sleep'):
            self.assertIs(probe.wait_for_control('Действия со списком'),root)

    def test_navigation_uses_fresh_readiness_for_each_expected_screen(self):
        with tempfile.TemporaryDirectory() as folder,patch.object(probe,'OUT',Path(folder)), \
                patch.object(probe,'tree',side_effect=[self.no_root(),self.actual(),self.control('Настройки'),self.control('Внешний вид')]), \
                patch.object(probe,'adb',return_value='Starting: Intent\nStatus: ok\nComplete\n') as adb,patch.object(probe.time,'sleep'):
            probe.open_settings()
            taps=[c.args for c in adb.call_args_list if c.args[:3]==('shell','input','tap')]
            self.assertEqual(len(taps),3)
            self.assertEqual(taps[1:], [('shell','input','tap',60,70)]*2)
            self.assertIn('Status: ok',(Path(folder)/'settings-launch.txt').read_text())

    def test_failed_launch_stops_before_reading_or_clicking(self):
        with tempfile.TemporaryDirectory() as folder,patch.object(probe,'OUT',Path(folder)), \
                patch.object(probe,'adb',return_value='Error: Activity not started') as adb,patch.object(probe,'tree') as tree:
            with self.assertRaisesRegex(AssertionError,'Settings launch failed'):probe.open_settings()
            tree.assert_not_called();self.assertEqual(adb.call_count,1)

    def test_nonclickable_label_is_not_used_as_an_action(self):
        root=self.control('Настройки');root[0].set('clickable','false')
        with patch.object(probe,'tree',return_value=root),patch.object(probe,'adb') as adb:
            with self.assertRaisesRegex(AssertionError,'no clickable target'):probe.tap_when_ready('Настройки')
            adb.assert_not_called()

    def test_ordinary_fresh_uiautomator_package_still_requires_exact_owner(self):
        root=self.control('Настройки');root.attrib.clear();root[0].set('package',probe.PACKAGE)
        with patch.object(probe,'tree',return_value=root):self.assertIs(probe.wait_for_control('Настройки'),root)


if __name__ == '__main__':
    unittest.main()
