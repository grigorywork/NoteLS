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

if __name__=='__main__':unittest.main()
