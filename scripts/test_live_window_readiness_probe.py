"""No-window publication must use existing finite retry/readiness bounds."""
import unittest
from unittest.mock import patch
import live_hierarchy_probe as live
import release_running_task_probe as running

NO_ROOT='INSTRUMENTATION_RESULT: failure=java.lang.IllegalStateException: No live active or focused window root; windows=0 activeRoot=null\nINSTRUMENTATION_RESULT: status=failure\nINSTRUMENTATION_CODE: 0\n'
class LiveWindowReadinessTest(unittest.TestCase):
    def error(self):
        error=AssertionError('No fresh valid non-idle UI hierarchy after5 attempts')
        error.__cause__=AssertionError(NO_ROOT)
        return error

    def capture(self,statuses,stale=False):
        state={'nonces':[]}
        def adb(*args):
            if args[:3]==('shell','am','instrument'):
                state['nonces'].append(args[6])
                return statuses[len(state['nonces'])-1]
            if args[:2]==('shell','cat'):
                nonce='stale' if stale else state['nonces'][-1]
                return '<hierarchy nonce="'+nonce+'"><node package="com.notessync.app"/></hierarchy>'
            return ''
        helper=live.LiveHierarchy();helper.prepared=True
        return helper,adb,state

    def test_existing_wait_retries_observed_windowless_capture_then_success(self):
        values=iter([self.error(),{'created':'committed','modified':'committed'}])
        def check():
            value=next(values)
            if isinstance(value,Exception):raise value
            return value
        with patch.object(running.time,'sleep'):
            self.assertEqual(running.wait(check,'footer missing'),{'created':'committed','modified':'committed'})

    def test_five_capture_budget_paces_windowless_service_snapshots(self):
        success='INSTRUMENTATION_RESULT: status=success\nINSTRUMENTATION_CODE: -1\n'
        helper,adb,state=self.capture([NO_ROOT,NO_ROOT,success])
        with patch.object(live.ui,'adb',side_effect=adb),patch('time.sleep') as sleep:
            root=helper.tree()
            self.assertEqual(root.get('nonce'),state['nonces'][-1])
            self.assertEqual(len(state['nonces']),3)
            self.assertEqual([c.args for c in sleep.call_args_list],[(.2,),(.2,)])

    def test_unavailable_window_still_has_exactly_five_fresh_attempts(self):
        helper,adb,state=self.capture([NO_ROOT]*5)
        with patch.object(live.ui,'adb',side_effect=adb),patch('time.sleep'):
            with self.assertRaisesRegex(AssertionError,'after5 attempts'):helper.tree()
        self.assertEqual(len(state['nonces']),5);self.assertEqual(len(set(state['nonces'])),5)

    def test_stale_nonce_is_never_accepted_or_treated_as_windowless(self):
        success='INSTRUMENTATION_RESULT: status=success\nINSTRUMENTATION_CODE: -1\n'
        helper,adb,state=self.capture([success]*5,stale=True)
        with patch.object(live.ui,'adb',side_effect=adb),patch('time.sleep') as sleep:
            with self.assertRaisesRegex(AssertionError,'after5 attempts'):helper.tree()
            sleep.assert_not_called()
        self.assertEqual(len(state['nonces']),5)

    def test_private_or_identity_assertion_is_not_retried(self):
        for message in ['Private fixture leaked','Identity changed','Stale or empty live hierarchy']:
            with self.subTest(message=message):
                error=AssertionError(message)
                def check():raise error
                with self.assertRaisesRegex(AssertionError,message):running.wait(check,'not ready')

    def test_existing_fifteen_second_deadline_remains_fatal(self):
        def check():raise self.error()
        with patch.object(running.time,'monotonic',side_effect=[0,0,14.9,15]),patch.object(running.time,'sleep'):
            with self.assertRaisesRegex(AssertionError,'footer still missing'):
                running.wait(check,'footer still missing')

if __name__=='__main__':unittest.main()
