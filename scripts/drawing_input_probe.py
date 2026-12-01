"""Disposable UiAutomation pointer injector. Compile and execute ONLY on GHA emulators."""
import json
import uuid
import live_hierarchy_probe as live
import release_settings_gc_probe as ui

# Reuse the temporary fixture package/toolchain, never NoteLS instrumentation or signing material.
JAVA = live.JAVA.replace('private String nonce;', '''private String nonce;
    private Bundle arguments;''').replace('super.onCreate(arguments);', '''super.onCreate(arguments);
        this.arguments = arguments;''').replace('AccessibilityNodeInfo root = liveRoot(automation);', '''
            if ("stroke".equals(arguments.getString("operation", ""))) {
                injectStroke(automation);
                result.putString("status", "success"); result.putString("nonce", nonce);
                result.putString("tool", arguments.getString("tool")); result.putString("ending", arguments.getString("ending"));
                finish(Activity.RESULT_OK, result); return;
            }
            AccessibilityNodeInfo root = liveRoot(automation);''').replace('    private AccessibilityNodeInfo liveRoot', r'''
    private void injectStroke(UiAutomation automation) {
        int x1 = Integer.parseInt(arguments.getString("x1"));
        int y1 = Integer.parseInt(arguments.getString("y1"));
        int x2 = Integer.parseInt(arguments.getString("x2"));
        int y2 = Integer.parseInt(arguments.getString("y2"));
        int screenWidth = getContext().getResources().getDisplayMetrics().widthPixels;
        int screenHeight = getContext().getResources().getDisplayMetrics().heightPixels;
        if (Math.min(x1,x2)<0 || Math.min(y1,y2)<0 || Math.max(x1,x2)>=screenWidth || Math.max(y1,y2)>=screenHeight)
            throw new IllegalArgumentException("Stroke must stay inside display bounds");
        boolean stylus = "stylus".equals(arguments.getString("tool"));
        boolean mouse = "mouse".equals(arguments.getString("tool"));
        if (!stylus && !mouse && !"finger".equals(arguments.getString("tool"))) throw new IllegalArgumentException("Unsupported tool");
        boolean cancel = "cancel".equals(arguments.getString("ending"));
        if (!cancel && !"up".equals(arguments.getString("ending"))) throw new IllegalArgumentException("Unsupported ending");
        int hold = Integer.parseInt(arguments.getString("hold", "0"));
        int linger = Integer.parseInt(arguments.getString("linger", "0"));
        if (hold < 0 || hold > 1500 || linger < 0 || linger > 1500)
            throw new IllegalArgumentException("Input hold outside fixture range");
        long down = SystemClock.uptimeMillis();
        android.view.MotionEvent.PointerProperties properties = new android.view.MotionEvent.PointerProperties();
        properties.id=0; properties.toolType=stylus ? android.view.MotionEvent.TOOL_TYPE_STYLUS :
            mouse ? android.view.MotionEvent.TOOL_TYPE_MOUSE : android.view.MotionEvent.TOOL_TYPE_FINGER;
        int source=stylus ? android.view.InputDevice.SOURCE_STYLUS :
            mouse ? android.view.InputDevice.SOURCE_MOUSE : android.view.InputDevice.SOURCE_TOUCHSCREEN;
        for (int index=0;index<=10;index++) {
            android.view.MotionEvent.PointerCoords coords=new android.view.MotionEvent.PointerCoords();
            float fraction = linger == 0 ? index/10f : Math.min(index, 9)/9f;
            coords.x=x1+(x2-x1)*fraction; coords.y=y1+(y2-y1)*fraction; coords.pressure=1f; coords.size=0.1f;
            int action=index==0 ? android.view.MotionEvent.ACTION_DOWN :
                index==10 ? (cancel ? android.view.MotionEvent.ACTION_CANCEL : android.view.MotionEvent.ACTION_UP) : android.view.MotionEvent.ACTION_MOVE;
            int buttons = mouse && index < 10 ? android.view.MotionEvent.BUTTON_PRIMARY : 0;
            android.view.MotionEvent event=android.view.MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,1,
                new android.view.MotionEvent.PointerProperties[]{properties},new android.view.MotionEvent.PointerCoords[]{coords},0,buttons,1f,1f,0,0,source,0);
            if (event.getToolType(0)!=properties.toolType || event.getSource()!=source) throw new IllegalStateException("Native motion event tool/source mismatch");
            try { if (!automation.injectInputEvent(event,true)) throw new IllegalStateException("Input injection rejected"); }
            finally { event.recycle(); }
            if(index<10)SystemClock.sleep(index == 0 ? 16 + hold : index == 9 ? 16 + linger : 16);
        }
    }
    private AccessibilityNodeInfo liveRoot''')


class DrawingInput(live.LiveHierarchy):
    def prepare(self):
        assert ui.adb('shell','getprop','ro.kernel.qemu').strip()=='1', 'Synthetic input fixtures require a disposable emulator'
        original=live.JAVA
        try:
            live.JAVA=JAVA
            super().prepare()
        finally:
            live.JAVA=original

    def stroke(self, tool, box, ending='up', output=None):
        assert self.prepared and tool in ('finger', 'stylus') and ending in ('up', 'cancel')
        assert len(box) == 4 and box[2] > box[0] and box[3] > box[1]
        return self._inject(tool, box, ending, output, hold=0)

    def drag(self, tool, box, hold=0, *, ending='up', linger=0):
        assert self.prepared and tool in ('finger', 'mouse') and ending in ('up', 'cancel')
        assert len(box) == 4 and box[:2] != box[2:] and 0 <= hold <= 1500 and 0 <= linger <= 1500
        return self._inject(tool, box, ending, None, hold, linger)

    def _inject(self, tool, box, ending, output, hold, linger=0):
        nonce=uuid.uuid4().hex
        args=['-e','nonce',nonce,'-e','operation','stroke','-e','tool',tool,'-e','ending',ending,'-e','hold',str(hold)]
        if linger:
            args += ['-e', 'linger', str(linger)]
        for key,value in zip(('x1','y1','x2','y2'),box):args+=['-e',key,str(value)]
        result=ui.adb('shell','am','instrument','-w',*args,live.PACKAGE+'/.ProbeInstrumentation')
        if output is not None: output.write_text(result)
        assert 'INSTRUMENTATION_CODE: -1' in result and 'status=success' in result and 'nonce='+nonce in result and 'tool='+tool in result and 'ending='+ending in result, result
        return {'nonce':nonce,'tool':tool,'ending':ending,'coordinates':box,'source':'UiAutomation.injectInputEvent synthetic emulator',
                'physical_stylus_measured':False}
