"""Pure XML/geometry checks; no SDK, emulator or APK execution."""
import unittest
import xml.etree.ElementTree as ET
import release_calendar_typography_probe as probe

class PopupGeometryTest(unittest.TestCase):
    def root(self,activity=False):
        root=ET.Element('hierarchy',{'root-package':probe.ui.PACKAGE})
        if activity:ET.SubElement(root,'node',{'resource-id':'android:id/content'})
        ET.SubElement(root,'node',{'scrollable':'true','bounds':'[120,480][900,1440]'})
        return root
    def test_activity_scroll_is_never_accepted_as_an_open_font_popup(self):
        self.assertIsNone(probe.scroll_bounds(self.root(True),popup=True))
        self.assertIsNotNone(probe.scroll_bounds(self.root(True)))
    def test_popup_swipe_stays_entirely_inside_its_own_viewport(self):
        box=probe.scroll_bounds(self.root(),popup=True)
        x,lower,upper=probe.swipe_points(box)
        self.assertTrue(box[0]<x<box[2]);self.assertTrue(box[1]<upper<lower<box[3])
        self.assertGreater(1920*.78,box[3]) # The old screen-wide start would be outside this popup.
    def test_short_popup_does_not_need_a_scrollable_viewport(self):
        root=self.root();node=next(root.iter('node'));node.set('scrollable','false');node.set('text','Стандартный')
        self.assertTrue(probe.popup_visible(root));self.assertIsNone(probe.scroll_bounds(root,popup=True))
    def test_other_package_scroll_cannot_be_a_font_menu(self):
        root=self.root();root.set('root-package','com.android.launcher3')
        self.assertIsNone(probe.scroll_bounds(root,popup=True))

if __name__=='__main__':unittest.main()
