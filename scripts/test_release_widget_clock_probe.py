import unittest,datetime,copy
from zoneinfo import ZoneInfo
import release_widget_clock_probe as p
class ClockNativeEvidenceGuardsTest(unittest.TestCase):
    def report(self,mode):
        now=1795996800000
        date=datetime.datetime.fromtimestamp(now/1000,ZoneInfo('UTC')).date()+datetime.timedelta(days=1)
        return {'nonce':'a'*32,'mode':mode,'status':'success','host_pid':1234,'native_now':now,'zone':'UTC',
            'next_midnight':int(datetime.datetime.combine(date,datetime.time(),ZoneInfo('UTC')).timestamp()*1000),
            'widget_id':17,'owned_ids':[17],'updates':0 if mode=='stale' else 1,'stale_visible':mode=='stale','title':'Month'}
    def test_counter_and_source_nonce_are_required_not_only_status(self):
        value=self.report('watch');p.report_valid(value,'a'*32,'watch')
        for change in [{'nonce':'b'*32},{'updates':0},{'stale_visible':True},{'title':p.OLD},{'owned_ids':[18]},{'status':'failure'}]:
            with self.assertRaises(AssertionError):p.report_valid(value|change,'a'*32,'watch')
        # Actual Android35 helper failure must remain fatal AND retain its raw
        # current-nonce report, rather than losing it during helper cleanup.
        import json,tempfile,subprocess
        from pathlib import Path
        from unittest.mock import patch
        raw=(Path(__file__).parent/'fixtures/widget-clock-api35-bound-name-not-found.json').read_text()
        failed=json.loads(raw)
        result=subprocess.CompletedProcess(['adb'],0,raw,'')
        with tempfile.TemporaryDirectory() as temp,patch.object(p,'OUT',Path(temp)),patch.object(p.subprocess,'run',return_value=result):
            with self.assertRaises(KeyError):p.receive('bind','bound',failed['nonce'])
            self.assertEqual((Path(temp)/'bound-raw-report.json').read_text(),raw)
        # Narrow visibility of the actual widget provider is not a permission
        # grant or a query-all-packages capability.
        import widget_clock_host_probe as host
        import xml.etree.ElementTree as ET
        root=ET.fromstring(host.MANIFEST)
        android='{http://schemas.android.com/apk/res/android}'
        self.assertEqual([node.get(android+'name') for node in root.findall('./queries/package')],['com.notessync.app'])
        self.assertEqual(len(root.findall('./queries')),1)
        self.assertEqual(root.findall('./uses-permission'),[])
        self.assertEqual(root.find('uses-sdk').get(android+'targetSdkVersion'),'35')
    def test_stale_negative_control_requires_zero_callbacks_and_visible_stale_view(self):
        value=self.report('stale');p.report_valid(value,'a'*32,'stale')
        for change in [{'updates':1},{'stale_visible':False}]:
            with self.assertRaises(AssertionError):p.report_valid(value|change,'a'*32,'stale')
    def test_native_next_midnight_is_recomputed_independently(self):
        value=self.report('bind')
        with self.assertRaises(AssertionError):p.report_valid(value|{'next_midnight':value['next_midnight']+1},'a'*32,'bind')
    def test_public_delete_requires_no_remaining_host_ids(self):
        value=self.report('delete')|{'widget_id':-1,'owned_ids':[]};p.report_valid(value,'a'*32,'delete')
        with self.assertRaises(AssertionError):p.report_valid(value|{'owned_ids':[17]},'a'*32,'delete')
    def test_armed_watch_proves_no_provider_update_before_the_explicit_clock_event(self):
        value={'status':'armed','mode':'watch','nonce':'a'*32,'host_pid':1234,'widget_id':17,'updates':0,'stale_visible':True}
        p.armed_valid(value,'a'*32,1234,17)
        for change in [{'status':'success'},{'mode':'bind'},{'nonce':'b'*32},{'host_pid':1235},{'widget_id':18},{'updates':1},{'stale_visible':False}]:
            with self.assertRaises(AssertionError):p.armed_valid(value|change,'a'*32,1234,17)
    def test_rtc_nonwakeup_epoch_from_supported_native_dump_shapes(self):
        legacy='Current Alarm Manager state:\n    RTC #0: Alarm{abc type 1 when 1795996800000 com.notessync.app}\n      tag=*alarm*:'+p.ACTION+'\n'
        modern=legacy.replace('when 1795996800000','origWhen 1795996800000 whenElapsed 1234')
        self.assertEqual([1795996800000],p.boundary_alarms(legacy));self.assertEqual([1795996800000],p.boundary_alarms(modern))
        for raw in [legacy.replace('RTC #','RTC_WAKEUP #').replace('type 1','type 0'),legacy+legacy]:
            with self.assertRaises(AssertionError):p.boundary_alarms(raw)
    def test_wrong_package_action_and_non_native_text_cannot_be_boundary(self):
        raw='Current Alarm Manager state:\n    RTC #0: Alarm{abc type 1 when 1795996800000 other.package}\n      tag=*alarm*:'+p.ACTION+'\n'
        self.assertEqual([],p.boundary_alarms(raw))
        with self.assertRaises(AssertionError):p.boundary_alarms('no service dump')
