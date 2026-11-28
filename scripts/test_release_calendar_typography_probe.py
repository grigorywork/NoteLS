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

if __name__=='__main__':unittest.main()
