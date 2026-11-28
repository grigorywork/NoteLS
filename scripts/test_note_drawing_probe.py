"""Host regression guards for the drawing release proof; no Android/SDK execution."""
import contextlib
import io
import json
import unittest
import xml.etree.ElementTree as ET
from unittest.mock import patch
import drawing_input_probe as inject
import release_note_drawing_probe as drawing


class DrawingProbeGuards(unittest.TestCase):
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
