import unittest,xml.etree.ElementTree as ET
import audit_posted_reminder_probe as p


class ActiveNotificationIdentityTest(unittest.TestCase):
    # Header/extras syntax from independently inspected immutable72 running-api28 raw record.
    # Substitute only ordinary tag and fixture text; not an Android execution claim.
    def record(self,tag='notels:reminder:12',text=p.OWNER,package=p.ui.PACKAGE):
        return ('    NotificationRecord(0x0752edc8: pkg='+package+' user=UserHandle{0} id=0 tag='+tag+' importance=3 key=0|'+package+'|0|'+tag+'|10067: Notification(channel=reminders))\n'
                '      extras={\n          android.text=String ('+text+')\n      }\n')
    def test_exact_tag_and_actual_text_extra(self):
        result=p.records(self.record());self.assertEqual(p.OWNER,result['notels:reminder:12']['text'])
    def test_generic_unicode_control_and_unrelated_alert_are_independent(self):
        values=p.records(self.record(text=p.GENERIC)+self.record('notels:reminder:13',p.UNRELATED))
        self.assertEqual({p.GENERIC,p.UNRELATED},{x['text'] for x in values.values()})
        # Serial fixtures must contain only the declared three reminder controls.
        # Preserve positive and failure cases for the new emulator-only preparation.
        import release_posted_reminder_privacy_probe as corrective
        import tempfile,json
        from pathlib import Path
        from unittest.mock import patch
        for replies,accepted,calls in [(['1','Success\n'],True,2),(['0'],False,1),(['1','Failed'],False,2)]:
            with tempfile.TemporaryDirectory() as temp,patch.object(corrective,'OUT',Path(temp)),patch.object(corrective.ui,'adb',side_effect=replies) as adb:
                proof=Path(temp)/'fixture-isolation.json'
                if accepted:
                    corrective.isolate_disposable_fixture()
                    value=json.loads(proof.read_text())
                    self.assertEqual(value['argv'],['shell','pm','clear',p.ui.PACKAGE])
                    self.assertEqual(value['result'],'Success')
                    self.assertTrue(value['before_application_launch'])
                else:
                    with self.assertRaises(AssertionError):corrective.isolate_disposable_fixture()
                    self.assertFalse(proof.exists())
                self.assertEqual(adb.call_count,calls)
                self.assertEqual(adb.call_args_list[0].args,('shell','getprop','ro.kernel.qemu'))
                if calls==2:self.assertEqual(adb.call_args_list[1].args,('shell','pm','clear',p.ui.PACKAGE))
    def test_wrong_package_tag_kind_zero_or_archived_line_cannot_count(self):
        for raw in [self.record(package='other.pkg'),self.record(tag='notels:running:12'),self.record(tag='notels:reminder:0'),
                    'Archive: '+self.record().strip(),self.record(package=p.ui.PACKAGE+'.other')]:
            self.assertEqual({},p.records(raw))
    def test_duplicate_current_tag_is_fatal(self):
        with self.assertRaises(AssertionError):p.records(self.record()+self.record())
    def test_missing_ambiguous_or_wrong_numeric_identity_is_fatal(self):
        for raw in [self.record().replace('android.text=String','android.text=null'),
                    self.record().replace('      }','          android.text=String (second)\n      }'),
                    self.record().replace(' id=0 ',' id=1 ')]:
            with self.assertRaises(AssertionError):p.records(raw)


class OwnerScopedActionTest(unittest.TestCase):
    def root(self,child=False):
        def row(name,x):
            button=('<node clickable="true" bounds="['+str(x)+',10]['+str(x+30)+',50]"><node content-desc="Действия с блокнотом"/></node>' if child else
                    '<node clickable="true" content-desc="Действия с блокнотом" bounds="['+str(x)+',10]['+str(x+30)+',50]"/>')
            return '<node><node text="'+name+'"/>'+button+'</node>'
        return ET.fromstring('<hierarchy root-package="'+p.ui.PACKAGE+'" nonce="'+'a'*32+'">'+row(p.BOOK,20)+row(p.OTHER_BOOK,90)+'</hierarchy>')
    def test_owner_and_unrelated_buttons_never_mix(self):
        root=self.root();self.assertEqual([20,10,50,50],p.owner_action(root,p.BOOK));self.assertEqual([90,10,120,50],p.owner_action(root,p.OTHER_BOOK))
    def test_accessibility_description_inside_clickable_owner_button(self):
        self.assertEqual([20,10,50,50],p.owner_action(self.root(True),p.BOOK))
        # Native input-window evidence is stronger than app accessibility alone
        # immediately after collapsing SystemUI. Reuse the actual28/35 dumps.
        import posted_menu_input_readiness as readiness
        import tempfile,json
        from pathlib import Path
        from types import SimpleNamespace
        from unittest.mock import Mock,call
        folder=Path(__file__).parent/'fixtures'
        raw28=(folder/'posted-menu-input-api28.txt').read_text()
        raw35=(folder/'posted-menu-input-api35.txt').read_text()
        for raw,pid in [(raw28,7583),(raw35,9190)]:
            self.assertEqual(readiness.input_receiver(raw,75,148,pid)['owner_pid'],pid)
            self.assertIsNone(readiness.input_receiver(raw.replace('com.notessync.app/com.notessync.app.MainActivity','other.pkg/other.pkg.MainActivity'),75,148,pid))
            with self.assertRaises(AssertionError):readiness.input_receiver(raw,75,148,999)
        self.assertIsNone(readiness.input_receiver(raw28.replace('DispatchFrozen: 0','DispatchFrozen: 1'),75,148,7583))
        self.assertIsNone(readiness.input_receiver(raw35.replace('DispatchFrozen: false','DispatchFrozen: true'),75,148,9190))
        # An expanded foreign system input region above the focused app must
        # block the tap, even when accessibility already exposes the app Menu.
        blocked=raw28.replace('touchableRegion=[0,0][1080,63]','touchableRegion=[0,0][1080,1920]')
        self.assertNotEqual(blocked,raw28)
        self.assertIsNone(readiness.input_receiver(blocked,75,148,7583))
        with self.assertRaises(AssertionError):readiness.input_receiver('not native input',75,148,7583)
        root=ET.parse(folder/'posted-menu-input-api28.xml').getroot()
        def wait(package,accepts,seconds,description):
            self.assertEqual((package,seconds),(p.ui.PACKAGE,15))
            self.assertTrue(accepts(root));return root
        ui=SimpleNamespace(match_path=p.ui.match_path,bounds=p.ui.bounds,wait_for_root=Mock(side_effect=wait),adb=Mock(side_effect=[raw28,'']))
        with tempfile.TemporaryDirectory() as temp:
            readiness.open_menu(ui,Path(temp),'7583')
            self.assertEqual(ui.adb.call_args_list,[call('shell','dumpsys','input'),call('shell','input','tap',75,148)])
            self.assertEqual(ui.wait_for_root.call_count,1)
            report=json.loads((Path(temp)/'menu-input-ready.json').read_text())
            self.assertEqual(report['touch_injections'],1)
            self.assertEqual(report['root_nonce'],root.get('nonce'))
            self.assertEqual(report['receiver']['owner_pid'],7583)
    def test_wrong_root_or_stale_capture_is_fatal(self):
        for key,value in [('root-package','other.pkg'),('nonce','')]:
            root=self.root();root.set(key,value)
            with self.assertRaises(AssertionError):p.owner_action(root,p.BOOK)
    def test_missing_owner_invalid_geometry_and_unscoped_ambiguous_controls_fail(self):
        cases=[self.root(),self.root(),self.root()]
        cases[0][0][0].set('text','other name')
        cases[1][0][1].set('bounds','[20,10][20,50]')
        # Flatten both notebook labels and buttons into the common ancestor.
        flat=ET.Element('node')
        for row in list(cases[2]):
            for node in list(row):flat.append(node)
            cases[2].remove(row)
        cases[2].append(flat)
        for root in cases:
            with self.assertRaises(AssertionError):p.owner_action(root,p.BOOK)


if __name__=='__main__':unittest.main()
