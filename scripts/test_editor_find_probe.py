import copy
import math
import unittest
from editor_find_probe import verify_capture
from release_editor_find_probe import exact_query_empty, fixture_body
import xml.etree.ElementTree as ET


def report():
    return {'status': 'success', 'nonce': 'a' * 32, 'package': 'com.notessync.app', 'body_sha256': 'b' * 64,
        'offset': 12, 'counter': '2 / 3', 'query': 'needle', 'query_focused': True, 'literal': 'NEEDLE',
        'character_location_key': 'android.view.accessibility.extra.DATA_TEXT_CHARACTER_LOCATION_KEY',
        'glyph': [20, 210, 40, 230], 'body_bounds': [10, 200, 400, 600],
        'query_bounds': [10, 20, 400, 90], 'counter_bounds': [100, 95, 180, 150],
        'dates_visible': False, 'ime_bounds': [0, 670, 420, 900]}


class EditorFindProbeTest(unittest.TestCase):
    def check(self, value): verify_capture(value, 'a' * 32, 'b' * 64, 12, '2 / 3')
    def test_actual_native_contract_requires_focused_query_and_valid_character_location(self):
        self.check(report())
        for field, value in [('query_focused', False), ('dates_visible', True), ('character_location_key', 'untrusted'),
                             ('nonce', 'c' * 32), ('body_sha256', 'd' * 64), ('offset', 13)]:
            bad = report(); bad[field] = value
            with self.subTest(field=field), self.assertRaises(AssertionError): self.check(bad)
    def test_selected_glyph_must_fit_body_below_search_and_above_keyboard_without_dates(self):
        for bounds in [[20, 100, 40, 120], [20, 590, 40, 620], [0, 210, 40, 230], [20, 210, 20, 230]]:
            bad = report(); bad['glyph'] = bounds
            with self.subTest(bounds=bounds), self.assertRaises(AssertionError): self.check(bad)
        bad = report(); bad['ime_bounds'] = [0, 220, 420, 900]
        with self.assertRaises(AssertionError): self.check(bad)
    def test_floating_infinite_and_boolean_bounds_cannot_masquerade_as_geometry(self):
        for value in [math.nan, math.inf, -math.inf, True]:
            bad = report(); bad['glyph'][0] = value
            with self.subTest(value=value), self.assertRaises(AssertionError): self.check(bad)
    def test_no_old_count_query_or_other_package_is_accepted(self):
        for field, value in [('counter', '1 / 3'), ('query', 'private'), ('literal', 'other'), ('package', 'com.android.systemui')]:
            bad = copy.deepcopy(report()); bad[field] = value
            with self.subTest(field=field), self.assertRaises(AssertionError): self.check(bad)
    def test_empty_query_must_be_uniquely_focused_in_actual_app_window(self):
        root = ET.fromstring('<hierarchy root-package="com.notessync.app"><node class="android.widget.EditText" focused="true" text=""/><node text="0 / 0"/></hierarchy>')
        self.assertTrue(exact_query_empty(root))
        root[0].set('text', 'old private query'); self.assertFalse(exact_query_empty(root))
        root[0].set('text', ''); root.append(ET.fromstring('<node class="android.widget.EditText" focused="true" text=""/>'))
        self.assertFalse(exact_query_empty(root))
        root.set('root-package', 'other')
        with self.assertRaises(AssertionError): exact_query_empty(root)
    def test_fixture_has_far_apart_case_distinct_occurrences_and_bounded_text(self):
        body = fixture_body()
        self.assertEqual(3, body.lower().count('needle')); self.assertEqual(2, body.count('needle'))
        self.assertGreater(body.index('NEEDLE') - body.index('needle'), 1000)
        self.assertGreater(body.rindex('needle') - body.index('NEEDLE'), 1000)
        self.assertLess(len(body), 10000)


if __name__ == '__main__': unittest.main()
