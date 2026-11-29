"""Host-only strict proof parsing; actual Android execution is a separate gate."""
import unittest
import xml.etree.ElementTree as ET
import release_ui_motion_probe as motion


class MotionProbeGuards(unittest.TestCase):
    def root(self, package='com.notessync.app', checked='true', system=False, checkable='true', nonce='a' * 32):
        return ET.fromstring(f'''<hierarchy root-package="{package}" nonce="{nonce}"><node text="Настройки"/>
          <node checkable="{checkable}" checked="{checked}" bounds="[10,200][310,260]"><node text="Плавные переходы"/></node>
          {('<node text="Системные анимации отключены" bounds="[10,280][310,310]"/>') if system else ''}</hierarchy>''')

    def test_actual_switch_state_and_system_override_are_independent(self):
        state = motion.control(self.root(checked='true', system=True))
        self.assertTrue(state['checked']); self.assertTrue(state['system_disabled'])
        state = motion.control(self.root(checked='false'))
        self.assertFalse(state['checked']); self.assertFalse(state['system_disabled'])

    def test_wrong_window_and_missing_fresh_nonce_are_fatal(self):
        for root in [self.root(package='com.android.launcher'), self.root(nonce='stale')]:
            with self.assertRaises(AssertionError): motion.control(root)

    def test_noncheckable_or_malformed_switch_cannot_be_a_pass(self):
        for root in [self.root(checkable='false'), self.root(checked='unknown')]:
            with self.assertRaises(AssertionError): motion.control(root)

    def test_missing_control_requires_readiness_not_a_default_on_claim(self):
        root = self.root(); root.remove(root[1])
        self.assertIsNone(motion.control(root))

    def test_boolean_disk_value_is_not_inferred_from_ui_or_absent_key(self):
        self.assertIsNone(motion.preference_xml('<map/>'))
        self.assertFalse(motion.preference_xml('<map><boolean name="ui_animations" value="false"/></map>'))
        self.assertTrue(motion.preference_xml('<map><boolean name="ui_animations" value="true"/></map>'))

    def test_wrong_type_duplicate_and_invalid_persisted_values_fail(self):
        for text in ['<string name="ui_animations">false</string>', '<boolean name="ui_animations" value="0"/>',
                     '<boolean name="ui_animations" value="true"/><boolean name="ui_animations" value="false"/>']:
            with self.assertRaises(AssertionError): motion.preference_xml('<map>' + text + '</map>')

    def test_motion_disk_evidence_preserves_exact_element_and_excludes_unrelated_values(self):
        raw = '<map><string name="unrelated">do-not-export</string><boolean name="ui_animations" value="false"/></map>'
        filtered = motion.preference_evidence(raw)
        self.assertNotIn('do-not-export', filtered)
        self.assertFalse(motion.preference_xml(filtered))
        self.assertEqual(1, len(ET.fromstring(filtered)))
        self.assertIsNone(motion.preference_xml(motion.preference_evidence('<map/>')))

    def test_zero_and_null_scale_are_distinct_and_invalid_values_rejected(self):
        self.assertEqual(0, motion.scale_value('0.0')); self.assertEqual(1, motion.scale_value('null'))
        for value in ['NaN', 'inf', '-1']:
            with self.assertRaises(AssertionError): motion.scale_value(value)

    def test_system_status_without_visible_bounds_is_not_evidence(self):
        root = self.root(system=True); root[-1].set('bounds', '[0,0][0,0]')
        with self.assertRaises(AssertionError): motion.control(root)


if __name__ == '__main__': unittest.main()
