"""Actual failed-run popup XML and pure geometry; no SDK/emulator/APK execution."""
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path
import release_calendar_typography_probe as probe

class PopupGeometryTest(unittest.TestCase):
    def actual(self):
        return ET.parse(Path(__file__).parent/'fixtures/calendar-font-popup-api28.xml').getroot()
    def activity(self):
        root=self.actual()
        ET.SubElement(root,'node',{'text':'Настройки','clickable':'false'})
        return root
    def test_actual_popup_with_android_content_id_is_accepted(self):
        root=self.actual()
        self.assertEqual(root[0].get('resource-id'),'android:id/content')
        self.assertTrue(probe.popup_visible(root));self.assertTrue(probe.paths(root,'Как в приложении'))
        self.assertEqual(probe.scroll_bounds(root,popup=True),[96,587,816,1499])
    def test_activity_scroll_with_font_options_is_rejected(self):
        root=self.activity()
        self.assertFalse(probe.popup_visible(root));self.assertIsNone(probe.scroll_bounds(root,popup=True))
        self.assertIsNotNone(probe.scroll_bounds(root))
    def test_popup_swipe_stays_entirely_inside_actual_viewport(self):
        box=probe.scroll_bounds(self.actual(),popup=True)
        x,lower,upper=probe.swipe_points(box)
        self.assertTrue(box[0]<x<box[2]);self.assertTrue(box[1]<upper<lower<box[3])
    def test_short_widget_popup_needs_no_scroll(self):
        root=self.actual()
        for node in root.iter():
            if node.get('scrollable')=='true':node.set('scrollable','false')
            if node.get('text'):node.set('text','Стандартный' if node.get('text')=='Как в приложении' else 'Моноширинный')
        self.assertTrue(probe.popup_visible(root));self.assertIsNone(probe.scroll_bounds(root,popup=True))
    def test_other_package_is_rejected(self):
        root=self.actual();root.set('root-package','com.android.launcher3')
        self.assertFalse(probe.popup_visible(root));self.assertIsNone(probe.scroll_bounds(root,popup=True))
    def test_non_radio_control_is_rejected(self):
        root=self.actual();ET.SubElement(root,'node',{'clickable':'true','checkable':'false'})
        self.assertFalse(probe.popup_visible(root))
    def test_empty_tree_is_rejected(self):
        self.assertFalse(probe.popup_visible(ET.Element('hierarchy',{'root-package':probe.ui.PACKAGE})))

class CalendarGridGeometryTest(unittest.TestCase):
    def actual(self):
        return ET.parse(Path(__file__).parent/'fixtures/calendar-month-grid-api28.xml').getroot()
    def test_actual_month_grid_is_selected_instead_of_independent_day_list(self):
        self.assertEqual(probe.calendar_grid_bounds(self.actual()),[30,496,930,1554])
    def test_month_grid_swipe_remains_inside_actual_grid(self):
        box=probe.calendar_grid_bounds(self.actual());x,lower,upper=probe.swipe_points(box)
        self.assertTrue(box[0]<x<box[2]);self.assertTrue(box[1]<upper<lower<box[3])
    def test_calendar_toolbar_does_not_imply_fixture_visible(self):
        root=self.actual();self.assertTrue(probe.paths(root,'Показать дела дня'))
        self.assertFalse(any('Typography visible' in node.get('text','') for node in root.iter()))
    def test_grid_is_required_and_ambiguity_is_rejected(self):
        import copy
        root=self.actual();grid=next(n for n in root.iter() if probe.ui.bounds(n)==[30,496,930,1554])
        root.append(copy.deepcopy(grid))
        with self.assertRaises(AssertionError):probe.calendar_grid_bounds(root)
        with self.assertRaises(AssertionError):probe.calendar_grid_bounds(ET.Element('hierarchy'))

class HostLaunchArgumentsTest(unittest.TestCase):
    def tokens(self,position=33,nonce='native-nonce'):
        import shlex
        return shlex.split(probe.host_launch_command('month',nonce,'default',1.0,position))
    def test_multiword_expected_prefix_and_later_integer_extra_survive_device_shell(self):
        tokens=self.tokens()
        self.assertEqual(tokens[tokens.index('expected')+1],'Typography visible')
        self.assertEqual(tokens[-3:],['--ei','position','33'])
        self.assertEqual(tokens[tokens.index('nonce')+1],'native-nonce')
    def test_shell_metacharacters_remain_one_nonce_value(self):
        value="nonce'; echo not-a-command"
        self.assertEqual(self.tokens(nonce=value)[self.tokens().index('nonce')+1],value)
    def test_grid_boundaries_remain_typed_integer_extras(self):
        for position in [0,41]:self.assertEqual(self.tokens(position)[-3:],['--ei','position',str(position)])
    def test_invalid_or_missing_grid_position_is_still_rejected(self):
        for position in [-1,42,None,True,'33']:
            with self.assertRaises(AssertionError):self.tokens(position)

class CalendarFixtureViewportTest(unittest.TestCase):
    def actual(self):
        return ET.parse(Path(__file__).parent/'fixtures/calendar-partial-day-preview-api28.xml').getroot()
    def visible(self):
        root=self.actual();grid,_=probe.calendar_grid_node(root)
        ET.SubElement(grid,'node',{'text':'Typography visible 😀 Кириллица','bounds':'[100,600][350,660]'})
        return root
    def test_actual_clipped_day_list_fixture_does_not_count_as_visible_month_grid(self):
        root=self.actual()
        matches=[n for n in root.iter() if 'Typography visible' in n.get('text','')]
        self.assertEqual(len(matches),1);self.assertEqual(probe.ui.bounds(matches[0]),[168,1761,936,1776])
        self.assertEqual(probe.calendar_fixture_bounds(root),[])
    def test_complete_grid_fixture_is_accepted(self):
        self.assertEqual(probe.calendar_fixture_bounds(self.visible()),[[100,600,350,660]])
    def test_tagged_grid_that_fits_waits_for_real_fixture_without_swiping(self):
        from unittest.mock import patch
        roots = [self.actual(), self.visible(), self.visible()]
        for root in roots:
            grid, _ = probe.calendar_grid_node(root)
            grid.set('resource-id', 'calendar-month-grid')
            grid.set('scrollable', 'false')
        with patch.object(probe.ui, 'tree', side_effect=roots), patch.object(probe.ui, 'adb') as adb, \
                patch.object(probe.time, 'sleep'):
            root, gestures = probe.reveal_calendar_fixture()
        self.assertEqual(probe.calendar_fixture_bounds(root), [[100,600,350,660]])
        self.assertEqual(gestures, [])
        adb.assert_not_called()
    def test_grid_boundary_clipped_fixture_is_rejected(self):
        root=self.actual();grid,box=probe.calendar_grid_node(root)
        ET.SubElement(grid,'node',{'text':'Typography visible','bounds':f'[100,{box[3]-15}][350,{box[3]}]'})
        self.assertEqual(probe.calendar_fixture_bounds(root),[])
    def test_independent_day_list_node_is_rejected_even_with_overlapping_coordinates(self):
        root=self.actual();node=next(n for n in root.iter() if 'Typography visible' in n.get('text',''))
        node.set('bounds','[100,600][350,660]')
        self.assertEqual(probe.calendar_fixture_bounds(root),[])
    def test_scroll_reveals_actual_grid_and_waits_for_stable_visible_bounds(self):
        from unittest.mock import patch
        with patch.object(probe.ui,'tree',side_effect=[self.actual(),self.visible(),self.visible()]),patch.object(probe.ui,'adb') as adb,patch.object(probe.time,'sleep'):
            root,gestures=probe.reveal_calendar_fixture()
        self.assertEqual(len(gestures),1);self.assertEqual(probe.calendar_fixture_bounds(root),[[100,600,350,660]])
        self.assertEqual(adb.call_count,1);self.assertEqual(adb.call_args.args[:3],('shell','input','swipe'))
        self.assertEqual(gestures[0]['viewport'],[30,496,930,1554])
    def test_private_text_is_rejected_even_when_offscreen(self):
        from unittest.mock import patch
        root=self.visible();ET.SubElement(root,'node',{'text':'PRIVATE_CALENDAR_SECRET','bounds':'[0,1900][30,1920]'})
        with patch.object(probe.ui,'tree',return_value=root),patch.object(probe.ui,'adb') as adb:
            with self.assertRaises(AssertionError):probe.reveal_calendar_fixture()
        adb.assert_not_called()


class CalendarGridReadinessTest(unittest.TestCase):
    def actual(self):
        return ET.parse(Path(__file__).parent/'fixtures/calendar-month-transient-root-api35.xml').getroot()
    def no_root(self):
        error=AssertionError('No fresh valid non-idle UI hierarchy after5 attempts')
        error.__cause__=AssertionError('No live active or focused window root; windows=1 activeRoot=null window[1173,type=3,active=false,focused=false]')
        return error
    def test_actual_transient_missing_root_then_fresh_calendar_preserves_stable_fixture(self):
        from unittest.mock import patch
        root=self.actual()
        self.assertTrue(probe.calendar_fixture_bounds(root))
        with patch.object(probe.ui,'tree',side_effect=[self.no_root(),root,root]) as tree,patch.object(probe.ui,'adb') as adb,patch.object(probe.time,'sleep'):
            fresh,gestures=probe.reveal_calendar_fixture()
        self.assertIs(fresh,root);self.assertEqual(gestures,[]);self.assertEqual(tree.call_count,3);adb.assert_not_called()
    def test_permanent_no_root_fails_within_existing_fifteen_second_deadline(self):
        from unittest.mock import patch
        with patch.object(probe.ui,'tree',side_effect=self.no_root()) as tree,patch.object(probe.ui,'adb') as adb,patch.object(probe.time,'monotonic',side_effect=[0,0,15]),patch.object(probe.time,'sleep'):
            with self.assertRaisesRegex(AssertionError,'Fresh calendar month-grid hierarchy missing'):probe.reveal_calendar_fixture()
        self.assertEqual(tree.call_count,1);adb.assert_not_called()
    def test_stale_or_malformed_capture_is_fatal_without_scroll(self):
        from unittest.mock import patch
        with patch.object(probe.ui,'tree',side_effect=AssertionError('Stale or empty live hierarchy')) as tree,patch.object(probe.ui,'adb') as adb:
            with self.assertRaisesRegex(AssertionError,'Stale or empty'):probe.reveal_calendar_fixture()
        self.assertEqual(tree.call_count,1);adb.assert_not_called()
    def test_wrong_package_cannot_supply_calendar_shaped_controls(self):
        from unittest.mock import patch
        root=self.actual();root.set('root-package','com.android.launcher3')
        with patch.object(probe.ui,'tree',return_value=root),patch.object(probe.ui,'adb') as adb,patch.object(probe.time,'sleep'):
            with self.assertRaisesRegex(AssertionError,'Wrong calendar month-grid window'):probe.reveal_calendar_fixture()
        adb.assert_not_called()
    def test_private_text_remains_fatal_on_fresh_actual_calendar(self):
        from unittest.mock import patch
        root=self.actual();ET.SubElement(root,'node',{'text':'PRIVATE_CALENDAR_SECRET'})
        with patch.object(probe.ui,'tree',return_value=root),patch.object(probe.ui,'adb') as adb:
            with self.assertRaisesRegex(AssertionError,'Calendar exposed protected fixture'):probe.reveal_calendar_fixture()
        adb.assert_not_called()
    def test_fresh_non_month_view_remains_fatal(self):
        from unittest.mock import patch
        root=self.actual()
        for node in root.iter():
            if node.get('content-desc')=='Показать дела дня':node.set('content-desc','Показать месяц')
        with patch.object(probe.ui,'tree',return_value=root),patch.object(probe.ui,'adb') as adb:
            with self.assertRaisesRegex(AssertionError,'Month view changed'):probe.reveal_calendar_fixture()
        adb.assert_not_called()

if __name__=='__main__':unittest.main()
