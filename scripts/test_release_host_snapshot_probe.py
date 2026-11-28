"""Fresh expected host-window/nonce gate around actual native screenshot capture."""
import copy
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path
from unittest.mock import patch
import release_settings_gc_probe as probe

HOST='com.notessync.calendarhostprobe'
class HostSnapshotTest(unittest.TestCase):
    def actual(self):
        return ET.parse(Path(__file__).parent/'fixtures/calendar-host-window-api35.xml').getroot()

    def ready(self,nonce='current'):
        root=self.actual();ET.SubElement(root,'node',{'content-desc':'fixture-host:'+nonce})
        return root

    def no_root(self):
        error=AssertionError('No fresh valid non-idle UI hierarchy after5 attempts')
        error.__cause__=AssertionError('No live active or focused window root; windows=0 activeRoot=null')
        return error

    def test_no_root_transition_then_current_host_snapshot_uses_same_fresh_tree(self):
        root=self.ready()
        with tempfile.TemporaryDirectory() as folder,patch.object(probe,'OUT',Path(folder)), \
                patch.object(probe,'tree',side_effect=[self.no_root(),root]) as tree, \
                patch.object(probe,'adb',return_value=b'png') as adb,patch.object(probe.time,'sleep'):
            probe.snapshot('host',expected_package=HOST,expected_nonce='current',required_text='Typography visible')
            saved=ET.parse(Path(folder)/'host.xml').getroot()
            self.assertEqual(saved.attrib,root.attrib);self.assertEqual(tree.call_count,2)
            self.assertTrue(any(n.get('content-desc')=='fixture-host:current' for n in saved.iter()))
            self.assertEqual((Path(folder)/'host.png').read_bytes(),b'png')
            adb.assert_called_once_with('exec-out','screencap','-p',binary=True)

    def test_actual_old_host_without_current_event_nonce_is_not_accepted(self):
        with patch.object(probe,'tree',return_value=self.actual()), \
                patch.object(probe.time,'monotonic',side_effect=[0,0,15]),patch.object(probe.time,'sleep'):
            with self.assertRaisesRegex(AssertionError,'Fresh live control missing'):
                probe.wait_for_root(HOST,lambda r:any(n.get('content-desc')=='fixture-host:current' for n in r.iter()))

    def test_wrong_window_and_previous_host_nonce_are_not_used(self):
        wrong=self.ready();wrong.set('root-package',probe.PACKAGE)
        current=self.ready()
        with tempfile.TemporaryDirectory() as folder,patch.object(probe,'OUT',Path(folder)), \
                patch.object(probe,'tree',side_effect=[wrong,self.ready('previous'),current]) as tree, \
                patch.object(probe,'adb',return_value=b'png'),patch.object(probe.time,'sleep'):
            probe.snapshot('host',expected_package=HOST,expected_nonce='current',required_text='Typography visible')
            self.assertEqual(tree.call_count,3)

    def test_host_without_public_fixture_waits_for_actual_attached_text(self):
        empty=self.ready()
        for n in empty.iter():
            if 'Typography visible' in n.get('text',''):n.set('text','')
        with tempfile.TemporaryDirectory() as folder,patch.object(probe,'OUT',Path(folder)), \
                patch.object(probe,'tree',side_effect=[empty,self.ready()]) as tree, \
                patch.object(probe,'adb',return_value=b'png'),patch.object(probe.time,'sleep'):
            probe.snapshot('host',expected_package=HOST,expected_nonce='current',required_text='Typography visible')
            self.assertEqual(tree.call_count,2)

    def test_bad_capture_remains_fatal_and_writes_no_screenshot(self):
        with patch.object(probe,'tree',side_effect=AssertionError('Stale or empty live hierarchy')),patch.object(probe,'adb') as adb:
            with self.assertRaisesRegex(AssertionError,'Stale or empty'):
                probe.snapshot('host',expected_package=HOST,expected_nonce='current')
            adb.assert_not_called()

    def test_legacy_snapshot_does_not_change_capture_or_fallback_policy(self):
        root=self.actual()
        with tempfile.TemporaryDirectory() as folder,patch.object(probe,'OUT',Path(folder)), \
                patch.object(probe,'tree',return_value=root) as tree,patch.object(probe,'adb',return_value=b'png'):
            probe.snapshot('legacy');tree.assert_called_once_with()

if __name__=='__main__':unittest.main()
