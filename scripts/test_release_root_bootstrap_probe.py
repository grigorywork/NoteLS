"""Privilege-state checks for the observed adbd closed/offline bootstrap failure."""
import json
import subprocess
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
import release_settings_gc_probe as probe

class RootBootstrapTest(unittest.TestCase):
    def run_root(self,code=0,diagnostic='adbd is already running as root',uid='0',post_qemu='1'):
        with tempfile.TemporaryDirectory() as folder,patch.object(probe,'OUT',Path(folder)), \
                patch.object(probe,'adb',side_effect=['','1','',uid,post_qemu]) as adb, \
                patch.object(probe.subprocess,'run',return_value=SimpleNamespace(returncode=code,stdout='',stderr=diagnostic)) as run:
            value=probe.root_device()
            self.assertEqual(json.loads((Path(folder)/'adb-root.json').read_text()),value)
            run.assert_called_once_with(['adb','root'],capture_output=True,text=True,timeout=40)
            self.assertEqual(adb.call_args_list[0].args,('wait-for-device',))
            self.assertEqual(adb.call_args_list[2].args,('wait-for-device',))
            return value

    def test_success_requires_actual_root_uid(self):
        self.assertEqual(self.run_root()['uid'],0)

    def test_actual_closed_rpc_can_recover_only_after_root_uid_check(self):
        value=self.run_root(1,'adb: unable to connect for root: closed\nadb: device offline')
        self.assertEqual(value['root_returncode'],1);self.assertTrue(value['qemu_verified'])

    def test_device_offline_rpc_is_also_bounded_by_same_reconnect_and_uid(self):
        self.assertEqual(self.run_root(1,'adb: device offline')['uid'],0)

    def test_root_command_success_without_root_uid_is_not_accepted(self):
        with self.assertRaisesRegex(AssertionError,'did not regain root'):self.run_root(uid='2000')

    def test_closed_rpc_without_root_uid_is_not_accepted(self):
        with self.assertRaisesRegex(AssertionError,'did not regain root'):self.run_root(1,'closed',uid='2000')

    def test_wrong_device_after_reconnect_is_not_accepted(self):
        with self.assertRaisesRegex(AssertionError,'not an emulator'):self.run_root(post_qemu='0')

    def test_physical_device_guard_runs_before_root_command(self):
        with patch.object(probe,'adb',side_effect=['','0']),patch.object(probe.subprocess,'run') as run:
            with self.assertRaisesRegex(AssertionError,'require an emulator'):probe.root_device()
            run.assert_not_called()

    def test_other_root_errors_remain_fatal_before_reconnect(self):
        with patch.object(probe,'adb',side_effect=['','1']) as adb, \
                patch.object(probe.subprocess,'run',return_value=SimpleNamespace(returncode=1,stdout='',stderr='permission denied')):
            with self.assertRaises(subprocess.CalledProcessError):probe.root_device()
            self.assertEqual(adb.call_count,2)

if __name__=='__main__':unittest.main()
