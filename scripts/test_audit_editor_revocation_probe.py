import unittest,xml.etree.ElementTree as ET
import audit_editor_revocation_probe as p
import release_editor_access_probe as release

class PublicPrivacyEvidenceTest(unittest.TestCase):
    def test_task_id_uses_only_current_explicit_notels_main_record(self):
        raw='Hist ActivityRecord{x u0 com.notessync.app/.MainActivity t7}\n mResumedActivity: ActivityRecord{x u0 com.notessync.app/.MainActivity t19}'
        self.assertEqual(19,p.task_id(raw))
        self.assertEqual(21,p.task_id('topResumedActivity=ActivityRecord{x u0 com.notessync.app/com.notessync.app.MainActivity t21}'))
    def test_background_or_wrong_package_is_not_a_valid_current_task(self):
        for raw in ['Hist ActivityRecord{x u0 com.notessync.app/.MainActivity t7}',
                    'mResumedActivity: ActivityRecord{x u0 evil/.MainActivity t19}',
                    'mResumedActivity: ActivityRecord{x u0 com.notessync.app/.Other t19}']:
            with self.assertRaises(AssertionError):p.task_id(raw)
    def test_ambiguous_current_tasks_fail_closed(self):
        raw='\n'.join('mResumedActivity: ActivityRecord{x u0 com.notessync.app/.MainActivity t%d}'%n for n in [3,4])
        with self.assertRaises(AssertionError):p.task_id(raw)
    def root(self):
        return ET.fromstring('<hierarchy root-package="com.notessync.app" nonce="'+'a'*32+'"><node text="AUDIT_PRIVATE_BODY_123" bounds="[0,20][240,80]"/></hierarchy>')
    def test_fresh_current_fixture_text_requires_exact_match_and_real_bounds(self):
        r=self.root();self.assertTrue(p.visible(r,p.BODY));self.assertFalse(p.visible(r,p.BODY+' extra'))
        r[0].set('bounds','[0,20][0,20]');self.assertFalse(p.visible(r,p.BODY))
    def test_stale_or_wrong_package_xml_cannot_claim_exposure_or_clearance(self):
        for key,value in [('nonce',''),('root-package','evil')]:
            r=self.root();r.set(key,value)
            with self.assertRaises(AssertionError):p.visible(r,p.BODY)

class ActualBadgingEvidenceTest(unittest.TestCase):
    # Actual first3 aapt2 lines from immutable72APK SHA9447d8c0...; no build or SDK compile.
    actual="package: name='com.notessync.app' versionCode='95' versionName='1.10.72'\nminSdkVersion:'26'\ntargetSdkVersion:'35'\n"
    def test_actual_minSdk_field_and_legacy_sdk_spelling_enforce_same26(self):
        for value in [self.actual,self.actual.replace('minSdkVersion','sdkVersion')]:
            self.assertEqual(26,p.assert_badging(value)['min_sdk'])
    def test_wrong_conflicting_missing_or_debuggable_input_fails_closed(self):
        cases=[self.actual.replace("minSdkVersion:'26'","minSdkVersion:'25'"),
               self.actual.replace("targetSdkVersion:'35'","targetSdkVersion:'34'"),
               self.actual+"sdkVersion:'26'\n",self.actual+"application-debuggable\n",
               self.actual.replace("versionCode='95'","versionCode='94'"),
               self.actual.replace("minSdkVersion:'26'\n",'')]
        for value in cases:
            with self.assertRaises(AssertionError):p.assert_badging(value)

class PublicIntentFlagEvidenceTest(unittest.TestCase):
    def test_android28_supported_numeric_flags_keep_new_and_multiple_task_bits(self):
        option,value=p.new_task_flags()
        self.assertEqual('-f',option)
        self.assertEqual(0x18000000,int(value,0))
        self.assertTrue(int(value,0)&0x10000000)
        self.assertTrue(int(value,0)&0x08000000)
        self.assertNotIn('--activity-new-task',p.new_task_flags())


class ReleaseTaskFocusReadinessTest(unittest.TestCase):
    dump = 'ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)\nDisplay #0 (activities from top to bottom):\n'

    def test_transient_pause_never_uses_background_task_as_the_resumed_task(self):
        pending = self.dump + ' mLastPausedActivity: ActivityRecord{x u0 com.notessync.app/.MainActivity t43}\n'
        self.assertIsNone(release.task_id(pending, awaiting_focus=True))
        with self.assertRaises(AssertionError):
            release.task_id(pending)
        ready = pending + ' mResumedActivity: ActivityRecord{x u0 com.notessync.app/.MainActivity t43}\n'
        self.assertEqual(43, release.task_id(ready, awaiting_focus=True))

    def test_invalid_or_ambiguous_resumed_records_still_fail_immediately(self):
        for raw in ('device offline', self.dump + ' mResumedActivity: ActivityRecord{x u0 com.notessync.app/.MainActivity}',
                    self.dump + ' mResumedActivity: ActivityRecord{x u0 com.notessync.app/.MainActivity t43}\n'
                    ' topResumedActivity: ActivityRecord{y u0 com.notessync.app/.MainActivity t44}'):
            with self.subTest(raw=raw), self.assertRaises(AssertionError):
                release.task_id(raw, awaiting_focus=True)


if __name__=='__main__':unittest.main()
