"""Host-only rejection of stale, missing and non-contrasting preview evidence."""
import copy
import json
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET
import release_launcher_artwork_probe as artwork
import launcher_artwork_probe as helper


class LauncherArtworkGuards(unittest.TestCase):
    def captured_launcher(self, api):
        folder=Path(__file__).parent/'fixtures'/'launcher-artwork'
        fixture=json.loads((folder/f'api{api}.json').read_text())
        return fixture,ET.parse(folder/f'api{api}.xml').getroot()

    def test_actual_api28_paper_icon_is_rejected_even_when_old_label_gate_passes(self):
        fixture,root=self.captured_launcher(28);report=fixture['report']
        self.assertTrue(artwork.launcher_note(root,report['root_package']))
        self.assertFalse(artwork.valid_launcher_pixels(report,root,report['root_package'],93,2.625))
        self.assertEqual(0,report['matched_dark_samples'])

    def test_actual_api35_outlined_glass_is_a_positive_pixel_match(self):
        fixture,root=self.captured_launcher(35);report=fixture['report']
        self.assertTrue(artwork.valid_launcher_pixels(report,root,report['root_package'],93,2.625))
        self.assertEqual((24,18),(report['reference_dark_samples'],report['matched_dark_samples']))

    def test_actual_nexus_pixels_require_precise_alignment_without_looser_contrast(self):
        fixture,root=self.captured_launcher('28-nexus-refinement')
        before=fixture['coarse_report'];after=fixture['report']
        self.assertFalse(artwork.valid_launcher_pixels(before,root,before['root_package'],93,2.625))
        self.assertTrue(artwork.valid_launcher_pixels(after,root,after['root_package'],93,2.625))
        self.assertEqual((7,20),(before['matched_dark_samples'],after['matched_dark_samples']))
        self.assertEqual(24,after['reference_dark_samples'])

    def test_refinement_stays_inside_its_bounded_native_pixel_neighbourhood(self):
        fixture,root=self.captured_launcher('28-nexus-refinement')
        for key,value in [('refinement_radius_px',10),('coarse_bounds',[237,1140,366,1269])]:
            report=copy.deepcopy(fixture['report']);report[key]=value
            with self.assertRaises(AssertionError):artwork.valid_launcher_pixels(report,root,report['root_package'],93,2.625)

    def test_actual_aosp_contour_match_must_not_be_discarded_for_closer_pink_texture(self):
        fixture,root=self.captured_launcher('28-aosp-constraint')
        invalid=fixture['old_invalid_report'];valid=fixture['report']
        self.assertLess(invalid['mean_absolute_rgb_error'],valid['mean_absolute_rgb_error'])
        self.assertFalse(artwork.valid_launcher_pixels(invalid,root,invalid['root_package'],93,2.625))
        self.assertTrue(artwork.valid_launcher_pixels(valid,root,valid['root_package'],93,2.625))
        self.assertEqual((7,19),(invalid['matched_dark_samples'],valid['matched_dark_samples']))

    def test_actual_captured_rgb_samples_recompute_error_and_contour_counts(self):
        for api in [28,35,'28-nexus-refinement','28-aosp-constraint']:
            fixture,_=self.captured_launcher(api);report=fixture['report'];samples=fixture['rgb_samples']
            error=sum(sum(abs(row[c]-row[c+3]) for c in range(3)) for row in samples)
            dark=[row for row in samples if row[0]<125 and row[1]<80 and row[2]<145]
            matched=sum(row[3]<125 and row[4]<80 and row[5]<145 for row in dark)
            self.assertEqual((len(samples),error,len(dark),matched),(report['samples'],report['error_sum'],report['reference_dark_samples'],report['matched_dark_samples']))

    def test_launcher_low_rgb_error_without_the_dark_contour_is_not_readiness(self):
        fixture,root=self.captured_launcher(35);report=fixture['report']
        report['matched_dark_samples']=0;report['ready']=False
        self.assertFalse(artwork.valid_launcher_pixels(report,root,report['root_package'],93,2.625))
        report['ready']=True
        with self.assertRaises(AssertionError):artwork.valid_launcher_pixels(report,root,report['root_package'],93,2.625)

    def test_launcher_wrong_window_stale_nonce_and_selected_resource_are_fatal(self):
        fixture,root=self.captured_launcher(35)
        for key,value in [('root_package','com.notessync.app'),('nonce','f'*32),('resource','com.notessync.app:mipmap/launcher_paper'),('version_code',92)]:
            report=copy.deepcopy(fixture['report']);report[key]=value
            with self.assertRaises(AssertionError):artwork.valid_launcher_pixels(report,root,fixture['report']['root_package'],93,2.625)

    def test_launcher_impossible_pixel_counts_and_off_node_region_are_fatal(self):
        fixture,root=self.captured_launcher(35)
        for key,value in [('error_sum',-1),('matched_dark_samples',25),('samples',577),('grid',12),('bounds',[0,0,124,124]),('mean_absolute_rgb_error',0),('reference_dark_samples',0)]:
            report=copy.deepcopy(fixture['report']);report[key]=value
            with self.assertRaises(AssertionError):artwork.valid_launcher_pixels(report,root,report['root_package'],93,2.625)

    def root(self):
        return ET.fromstring('<hierarchy root-package="com.notessync.app" nonce="'+'a'*32+'"><node class="android.widget.ScrollView" bounds="[0,0][360,640]"><node content-desc="Значок: Розовое стекло" checkable="true" checked="true" bounds="[16,100][344,180]"/></node></hierarchy>')

    def report(self):
        layout=artwork.preview_region(self.root(),1)
        return layout,{'status':'success','root_package':'com.notessync.app','nonce':'b'*32,'ui_nonce':layout['ui_nonce'],
                       'roi':layout['roi'],'screen_width':360,'screen_height':640,'dark_pixels':40,'pink_pixels':500,'ready':True}

    def test_region_excludes_labels_rounded_corners_and_requires_selected_visible_row(self):
        root=self.root();layout=artwork.preview_region(root,1)
        self.assertEqual([16,108,80,172],layout['slot'])
        self.assertTrue(layout['slot'][0]<layout['roi'][0]<layout['roi'][2]<layout['slot'][2])
        root[0][0].set('checked','false');self.assertIsNone(artwork.preview_region(root,1))
        root[0][0].set('checked','true');root[0][0].set('bounds','[16,600][344,680]')
        self.assertIsNone(artwork.preview_region(root,1))

    def test_wrong_window_and_stale_nonce_are_not_readiness(self):
        for attr,value in [('root-package','com.android.launcher3'),('nonce','old')]:
            root=self.root();root.set(attr,value)
            with self.assertRaises(AssertionError):artwork.preview_region(root,1)

    def test_positive_pixels_require_both_pink_texture_and_dark_contour(self):
        layout,report=self.report();self.assertTrue(artwork.valid_preview(report,layout))
        for key in ['dark_pixels','pink_pixels']:
            bad=copy.deepcopy(report);bad[key]=0;bad['ready']=False
            self.assertFalse(artwork.valid_preview(bad,layout))
            bad['ready']=True
            with self.assertRaises(AssertionError):artwork.valid_preview(bad,layout)

    def test_wrong_ui_capture_or_region_and_impossible_counts_are_fatal(self):
        layout,report=self.report()
        for key,value in [('ui_nonce','c'*32),('roi',[0,0,10,10]),('dark_pixels',10000000),('nonce','stale')]:
            bad=copy.deepcopy(report);bad[key]=value
            with self.assertRaises(AssertionError):artwork.valid_preview(bad,layout)

    def test_helper_manifest_exposes_only_requested_package_and_preserves_live_root_guard(self):
        manifest=ET.fromstring(helper.MANIFEST)
        self.assertEqual(['com.notessync.app'],[n.get('{http://schemas.android.com/apk/res/android}name') for n in manifest.findall('queries/package')])
        self.assertIn('No live active or focused window root',helper.JAVA)
        self.assertEqual(1,helper.JAVA.count('private void renderIcon()'))
        self.assertEqual(1,helper.JAVA.count('private void renderPreview('))

    def test_launcher_and_planner_windows_require_actual_package_and_controls(self):
        root=self.root();root.set('root-package','com.android.launcher3')
        self.assertFalse(artwork.launcher_note(root,'com.android.launcher3'))
        with self.assertRaises(AssertionError):artwork.calendar(root)
        root=self.root();self.assertFalse(artwork.calendar(root))

    def default_icon(self,rounded):
        return {'version_code':108,'system_round_icon_config':rounded,'system_round_icon_config_id':0x1110267,
                'system_round_icon_config_name':'android:bool/config_useRoundIcon',
                'default_resource':'com.notessync.app:mipmap/'+('ic_launcher_round' if rounded else 'ic_launcher'),
                'default_icon_dark_pixels':0}

    def test_observed_api35_round_resource_matches_actual_true_framework_flag(self):
        # Native diagnostic46231995623 reported this exact effective name/flag/id.
        helper.validate_default_icon(self.default_icon(True))

    def test_standard_resource_requires_false_framework_flag(self):
        helper.validate_default_icon(self.default_icon(False))
        wrong=self.default_icon(True);wrong['default_resource']='com.notessync.app:mipmap/ic_launcher'
        with self.assertRaises(AssertionError):helper.validate_default_icon(wrong)

    def test_round_resource_is_not_unconditionally_allowed(self):
        wrong=self.default_icon(False);wrong['default_resource']='com.notessync.app:mipmap/ic_launcher_round'
        with self.assertRaises(AssertionError):helper.validate_default_icon(wrong)

    def test_unknown_default_resource_or_contour_still_fails(self):
        for key,value in [('default_resource','com.notessync.app:mipmap/launcher_glass'),('default_icon_dark_pixels',1)]:
            wrong=self.default_icon(True);wrong[key]=value
            with self.assertRaises(AssertionError):helper.validate_default_icon(wrong)

    def test_missing_or_nonboolean_framework_policy_is_fatal(self):
        for key,value in [('system_round_icon_config',1),('system_round_icon_config_id',0),
                          ('system_round_icon_config_name','android:bool/other_flag')]:
            wrong=self.default_icon(True);wrong[key]=value
            with self.assertRaises(AssertionError):helper.validate_default_icon(wrong)

    def test_new_application_artwork_requires_matching_visible_gradient(self):
        for rounded in (True, False):
            report = dict(self.default_icon(rounded), version_code=109, default_icon_dark_pixels=11,
                          default_matches_gradient=True)
            helper.validate_default_icon(report)
            for key, value in (('default_icon_dark_pixels', 0), ('default_matches_gradient', False)):
                with self.assertRaises(AssertionError):
                    helper.validate_default_icon(dict(report, **{key: value}))


if __name__=='__main__':unittest.main()
