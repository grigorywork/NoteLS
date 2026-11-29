"""Host regression guards for the drawing release proof; no Android/SDK execution."""
import contextlib
import io
import json
import tempfile
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET
from unittest.mock import patch
import drawing_input_probe as inject
import release_note_drawing_probe as drawing


class DrawingProbeGuards(unittest.TestCase):
    def test_actual_api35_system_back_regions_are_not_treated_as_drawable(self):
        window='''InsetsSource id=1 type=systemGestures frame=[0,0][78,1920] visible=true flags= sideHint=LEFT
InsetsSource id=2 type=systemGestures frame=[1002,0][1080,1920] visible=true flags= sideHint=RIGHT'''
        self.assertEqual({'left':78,'right':1002},drawing.horizontal_gesture_regions(window,1080,35,'2'))
        with self.assertRaises(AssertionError):drawing.horizontal_gesture_regions('',1080,35,'2')
        self.assertEqual({'left':0,'right':1080},drawing.horizontal_gesture_regions('',1080,28,'0'))

    def test_input_region_rejects_the_actual_old_canvas_edge_and_records_safe_near_edge_input(self):
        window='''InsetsSource id=1 type=systemGestures frame=[0,0][78,1920] visible=true flags= sideHint=LEFT
InsetsSource id=2 type=systemGestures frame=[1002,0][1080,1920] visible=true flags= sideHint=RIGHT'''
        def adb(*args):
            return window if args[1:]==('dumpsys','window') else 'Physical size: 1080x1920' if args[1:]==('wm','size') else '2'
        def root(left,right):
            return ET.fromstring(f'<hierarchy root-package="com.notessync.app"><node content-desc="Полотно рисунка" bounds="[{left},1241][{right},1622]"/></hierarchy>')
        with tempfile.TemporaryDirectory() as folder, patch.object(drawing,'OUT',Path(folder)), patch.object(drawing.ui,'adb',side_effect=adb):
            with patch.object(drawing.ui,'tree',return_value=root(42,1038)):
                with self.assertRaisesRegex(AssertionError,'Canvas overlaps'):drawing.input_region('finger',[62,1261,699,1488],35)
            with patch.object(drawing.ui,'tree',return_value=root(120,960)):
                result=drawing.input_region('finger',[140,1261,699,1488],35)
                self.assertTrue(result['canvas_outside_system_back'])
                recorded=ET.fromstring((Path(folder)/'finger-before-input.xml').read_bytes())
                self.assertEqual('[120,1241][960,1622]',next(n for n in recorded.iter() if n.get('content-desc')=='Полотно рисунка').get('bounds'))
                self.assertEqual({'left':78,'right':1002},result['system_gestures'])

    def root(self,package='com.notessync.app',bottom=800):
        return ET.fromstring(f'''<hierarchy root-package="{package}"><node content-desc="Полотно рисунка" bounds="[10,200][310,{bottom}]"/><node text="Вставить" bounds="[0,600][50,640]"/><node text="Создано" bounds="[0,650][100,700]"/></hierarchy>''')

    def test_exposed_paper_clips_input_before_toolbar_and_keeps_margin(self):
        with patch.object(drawing.ui,'tree',return_value=self.root()):
            self.assertEqual([30,220,290,572],drawing.paper())

    def test_wrong_window_or_too_small_exposed_canvas_is_not_input_target(self):
        for root in [self.root('com.android.launcher'),self.root(bottom=240)]:
            with patch.object(drawing.ui,'tree',return_value=root):self.assertIsNone(drawing.paper())

    def test_vector_verification_rejects_wrong_bytes_duplicate_or_out_of_bounds_points(self):
        valid={'version':1,'height':7500,'strokes':[{'id':'a','width':60,'points':[{'x':100,'y':200},{'x':900,'y':1000}]}]}
        def row(value):
            raw=json.dumps(value);return {'data':raw,'byteCount':len(raw.encode())}
        self.assertEqual(valid,drawing.vectors(row(valid),1))
        bad=row(valid);bad['byteCount']=1
        with self.assertRaises(AssertionError):drawing.vectors(bad,1)
        valid['strokes'][0]['points'][0]['x']=10001
        with self.assertRaises(AssertionError):drawing.vectors(row(valid),1)

    def test_instrumentation_success_without_current_nonce_is_not_a_pass(self):
        helper=inject.DrawingInput();helper.prepared=True
        with patch.object(inject.ui,'adb',return_value='INSTRUMENTATION_CODE: -1\nstatus=success\nnonce=stale\ntool=stylus\nending=up'):
            with self.assertRaises(AssertionError):helper.stroke('stylus',[1,2,20,30])

    def test_tool_or_cancel_mismatch_is_not_a_pass(self):
        helper=inject.DrawingInput();helper.prepared=True
        for mismatch in ['tool=finger\nending=up','tool=stylus\nending=cancel']:
            def result(*args):return 'INSTRUMENTATION_CODE: -1\nstatus=success\nnonce='+args[args.index('nonce')+1]+'\n'+mismatch
            with patch.object(inject.ui,'adb',side_effect=result):
                with self.assertRaises(AssertionError):helper.stroke('stylus',[1,2,20,30])

    def test_valid_current_synthetic_stylus_evidence_and_invalid_input_stops_before_adb(self):
        helper=inject.DrawingInput();helper.prepared=True
        def result(*args):return 'INSTRUMENTATION_CODE: -1\nstatus=success\nnonce='+args[args.index('nonce')+1]+'\ntool=stylus\nending=up'
        with patch.object(inject.ui,'adb',side_effect=result):
            event=helper.stroke('stylus',[1,2,20,30]);self.assertFalse(event['physical_stylus_measured']);self.assertEqual('stylus',event['tool'])
        with patch.object(inject.ui,'adb') as adb:
            with self.assertRaises(AssertionError):helper.stroke('unknown',[1,2,20,30])
            with self.assertRaises(AssertionError):helper.stroke('finger',[20,2,1,30])
            adb.assert_not_called()


if __name__=='__main__':unittest.main()
