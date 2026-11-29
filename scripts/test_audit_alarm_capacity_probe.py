import unittest
import audit_alarm_capacity_probe as p


class AlarmCapacityEvidenceTest(unittest.TestCase):
    # Actual immutable72 native28/35 header shapes, replacing only subtask action.
    legacy='    RTC_WAKEUP #0: Alarm{e2f2aaa type 0 when 1795958952000 com.notessync.app}\n      tag=*walarm*:com.notessync.app.ALARM\n'
    modern='    RTC_WAKEUP #8: Alarm{853d3a4 type 0 origWhen 1795959363000 whenElapsed 1096790 com.notessync.app}\n      tag=*walarm*:com.notessync.app.ALARM\n'
    def test_both_observed_platform_shapes_capture_exact_requested_epoch(self):
        self.assertEqual([1795958952000,1795959363000],[r['at'] for r in p.active_alarms(self.legacy+self.modern)])
    def test_other_packages_and_history_text_do_not_count(self):
        for raw in [self.legacy.replace(' com.notessync.app}',' com.notessync.app.other}'),self.legacy.replace(' com.notessync.app}',' android}'),
                    self.legacy.replace('    RTC_WAKEUP #0:','History: RTC_WAKEUP #0:')]:self.assertEqual([],p.active_alarms(raw))
    def test_duplicate_object_wrong_action_wrong_type_and_missing_epoch_are_fatal(self):
        for raw in [self.legacy+self.legacy,self.legacy.replace('app.ALARM','app.OTHER'),self.legacy.replace('RTC_WAKEUP','RTC'),
                    self.legacy.replace(' when 1795958952000',' when missing')]:
            with self.assertRaises(AssertionError):p.active_alarms(raw)


class DurableRecoveryPrefsEvidenceTest(unittest.TestCase):
    value='<map><boolean name="pending" value="true"/><long name="cursor" value="0"/><long name="revision" value="1"/></map>'
    def test_pending_and_complete_keep_long_cursor_and_revision(self):
        self.assertEqual({'pending':True,'cursor':0,'revision':1},p.prefs(self.value))
        self.assertEqual({'pending':False,'cursor':501,'revision':1},p.prefs(self.value.replace('value="true"','value="false"').replace('name="cursor" value="0"','name="cursor" value="501"')))
    def test_duplicate_missing_unknown_or_wrong_typed_recovery_cannot_claim_success(self):
        for raw in [self.value.replace('</map>','<boolean name="pending" value="false"/></map>'),
                    self.value.replace('<long name="revision" value="1"/>',''),self.value.replace('</map>','<long name="other" value="1"/></map>'),
                    self.value.replace('<long name="cursor"','<int name="cursor"'),self.value.replace('value="true"','value="yes"')]:
            with self.assertRaises(AssertionError):p.prefs(raw)


if __name__=='__main__':unittest.main()
