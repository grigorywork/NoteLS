"""Regression for the actual API35 redundant direct-read NoRoot failure."""
import unittest
import hashlib
import xml.etree.ElementTree as ET
from unittest.mock import Mock, patch
import release_editor_find_probe as probe

class FindReadinessTest(unittest.TestCase):
    def root(self):
        return ET.fromstring('<hierarchy root-package="com.notessync.app"><node class="android.widget.EditText" focused="true" text=""/><node text="0 / 0"/></hierarchy>')

    def captured_frame(self):
        root = ET.Element('hierarchy', {'root-package': probe.ui.PACKAGE})
        common = {'package': probe.ui.PACKAGE, 'bounds': '[1,1][2,2]'}
        ET.SubElement(root, 'node', common, **{'class': 'android.widget.EditText', 'text': 'needle first'})
        ET.SubElement(root, 'node', common, **{'class': 'android.widget.EditText', 'focused': 'true', 'text': 'needle'})
        ET.SubElement(root, 'node', common, text='1 / 3')
        return root, hashlib.sha256(b'needle first').hexdigest()

    def test_observed_no_root_then_fresh_empty_query_preserves_the_exact_assertion(self):
        error = AssertionError('No fresh valid non-idle UI hierarchy after5 attempts')
        error.__cause__ = AssertionError('No live active or focused window root; windows=0 activeRoot=null')
        root = self.root()
        with patch.object(probe.ui, 'tree', side_effect=[error, root]) as tree, patch.object(probe.running.time, 'sleep'):
            self.assertIs(root, probe.fresh_find_root())
            self.assertTrue(probe.exact_query_empty(root))
            self.assertEqual(2, tree.call_count)

    def test_ready_root_missing_query_is_not_retried_or_accepted(self):
        root = self.root(); root[0].set('text', 'stale query')
        with patch.object(probe.ui, 'tree', return_value=root) as tree:
            self.assertFalse(probe.exact_query_empty(probe.fresh_find_root()))
            tree.assert_called_once_with()

    def test_wrong_package_and_non_readiness_failures_are_fatal(self):
        root = self.root(); root.set('root-package', 'other')
        with patch.object(probe.ui, 'tree', return_value=root) as tree, self.assertRaises(AssertionError):
            probe.fresh_find_root()
        tree.assert_called_once_with()
        for message in ['Private fixture leaked', 'Identity changed', 'Stale nonce', 'Malformed hierarchy']:
            with self.subTest(message=message), patch.object(probe.ui, 'tree', side_effect=AssertionError(message)) as tree:
                with self.assertRaisesRegex(AssertionError, message): probe.fresh_find_root()
                tree.assert_called_once_with()

    def test_original_fifteen_second_readiness_deadline_is_not_extended(self):
        error = AssertionError('No live active or focused window root; windows=0 activeRoot=null')
        with patch.object(probe.ui, 'tree', side_effect=error), patch.object(probe.running.time, 'sleep'), \
                patch.object(probe.running.time, 'monotonic', side_effect=[0, 0, 14.9, 15]):
            with self.assertRaisesRegex(AssertionError, 'Find hierarchy unavailable'): probe.fresh_find_root()

    def test_glyph_at_keyboard_edge_waits_for_a_fresh_successful_capture(self):
        pending = AssertionError('INSTRUMENTATION_RESULT: failure=java.lang.IllegalStateException: '
                                 'Selected glyph outside current editor viewport above the keyboard\n')
        capture = Mock(side_effect=[pending, {'counter': '3 / 3'}])
        with patch.object(probe.running.time, 'sleep'), \
                patch.object(probe.running.time, 'monotonic', side_effect=[0, 0, 14.9]):
            self.assertEqual({'counter': '3 / 3'}, probe.await_selected_glyph(capture, 'unused', '3 / 3'))
            self.assertEqual(2, capture.call_count)

        incomplete = AssertionError('INSTRUMENTATION_RESULT: failure=java.lang.IllegalStateException: '
                                    'Actual body, focused query or match count missing\n')
        exact, body_sha = self.captured_frame()
        capture = Mock(side_effect=[incomplete, {'counter': '1 / 3'}])
        with patch.object(probe.ui, 'tree', return_value=exact) as tree, patch.object(probe.running.time, 'sleep'):
            self.assertEqual({'counter': '1 / 3'}, probe.await_selected_glyph(capture, body_sha, '1 / 3'))
            tree.assert_called_once_with()
            self.assertEqual(2, capture.call_count)

        unlisted_ime = AssertionError('failure=java.lang.IllegalStateException: Query keyboard missing\n')
        capture = Mock(side_effect=[unlisted_ime, {'counter': '1 / 3'}])
        with patch.object(probe.ui, 'tree', return_value=exact), patch.object(probe.ui, 'adb',
                return_value='mInputShown=true mIsInputViewShown=true') as input_method, patch.object(probe.running.time, 'sleep'):
            self.assertEqual({'counter': '1 / 3'}, probe.await_selected_glyph(capture, body_sha, '1 / 3'))
            input_method.assert_called_once_with('shell', 'dumpsys', 'input_method')
            self.assertEqual(2, capture.call_count)

    def test_missing_keyboard_and_lost_focus_fail_without_waiting(self):
        exact, body_sha = self.captured_frame()
        for message in ('Query keyboard missing', 'Search navigation stole query focus'):
            failure = AssertionError(f'INSTRUMENTATION_RESULT: failure=java.lang.IllegalStateException: {message}\n')
            capture = Mock(side_effect=failure)
            with self.subTest(message=message), patch.object(probe.ui, 'tree', return_value=exact), \
                    patch.object(probe.ui, 'adb', return_value='mInputShown=true mIsInputViewShown=false'), \
                    self.assertRaisesRegex(AssertionError, message):
                probe.await_selected_glyph(capture, body_sha, '1 / 3')
            capture.assert_called_once_with()

        incomplete = 'Actual body, focused query or match count missing'
        for node, attr, wrong in ((0, 'text', 'other body'), (1, 'focused', 'false'), (2, 'text', '2 / 3')):
            root, body_sha = self.captured_frame()
            root[node].set(attr, wrong)
            capture = Mock(side_effect=AssertionError(f'failure=java.lang.IllegalStateException: {incomplete}\n'))
            with self.subTest(wrong=wrong), patch.object(probe.ui, 'tree', return_value=root), self.assertRaisesRegex(AssertionError, incomplete):
                probe.await_selected_glyph(capture, body_sha, '1 / 3')
            capture.assert_called_once_with()

if __name__ == '__main__': unittest.main()
