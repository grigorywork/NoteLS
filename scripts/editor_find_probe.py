"""Public accessibility character locations in the actual signed editor. GHA emulators only."""
import json
import uuid
import live_hierarchy_probe as live
import release_settings_gc_probe as ui

JAVA = live.JAVA.replace('private String nonce;', 'private String nonce; private Bundle arguments;').replace(
    'super.onCreate(arguments);', 'super.onCreate(arguments); this.arguments=arguments;').replace(
    'AccessibilityNodeInfo root = liveRoot(automation);', '''
            if ("find".equals(arguments.getString("operation", ""))) {
                captureFind(automation);
                result.putString("status","success"); result.putString("nonce",nonce);
                finish(Activity.RESULT_OK,result); return;
            }
            AccessibilityNodeInfo root = liveRoot(automation);''').replace(
    '    private AccessibilityNodeInfo liveRoot', r'''
    private String sha(String value) throws Exception {
        byte[] bytes=java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes("UTF-8"));
        StringBuilder result=new StringBuilder();for(byte b:bytes)result.append(String.format(java.util.Locale.US,"%02x",b&255));
        return result.toString();
    }
    private AccessibilityNodeInfo bodyNode, queryNode, counterNode;
    private boolean datesVisible;
    private void inspectFind(AccessibilityNodeInfo node,String bodySha,String query,String counter) throws Exception {
        if(node.isVisibleToUser() && "com.notessync.app".contentEquals(node.getPackageName())) {
            String value=text(node.getText());
            if(node.isEditable() && sha(value).equals(bodySha)) {
                if(bodyNode!=null)throw new IllegalStateException("Duplicate body");
                bodyNode=AccessibilityNodeInfo.obtain(node);
            }
            if(node.isEditable() && node.isFocused() && value.equals(query)) {
                if(queryNode!=null)throw new IllegalStateException("Duplicate focused query");
                queryNode=AccessibilityNodeInfo.obtain(node);
            }
            if(value.equals(counter)) {
                if(counterNode!=null)throw new IllegalStateException("Duplicate match count");
                counterNode=AccessibilityNodeInfo.obtain(node);
            }
            if(value.equals("Создано") || value.equals("Изменено"))datesVisible=true;
        }
        for(int i=0;i<node.getChildCount();i++) {
            AccessibilityNodeInfo child=node.getChild(i);
            if(child!=null)try{inspectFind(child,bodySha,query,counter);}finally{child.recycle();}
        }
    }
    private org.json.JSONArray box(android.graphics.RectF rect) throws Exception {
        return new org.json.JSONArray().put(rect.left).put(rect.top).put(rect.right).put(rect.bottom);
    }
    private void captureFind(UiAutomation automation) throws Exception {
        String bodySha=arguments.getString("body_sha", ""),query=arguments.getString("query", ""),counter=arguments.getString("counter", "");
        int offset=Integer.parseInt(arguments.getString("offset", "-1"));
        if(!bodySha.matches("[a-f0-9]{64}") || !query.equals("needle") || !counter.matches("[1-3] / [2-3]"))
            throw new IllegalArgumentException("Invalid fixture input");
        AccessibilityNodeInfo root=liveRoot(automation);
        android.graphics.Bitmap screenshot=null;
        try {
            if(!"com.notessync.app".contentEquals(root.getPackageName()))throw new IllegalStateException("Wrong current window");
            inspectFind(root,bodySha,query,counter);
            if(bodyNode==null || queryNode==null || counterNode==null)
                throw new IllegalStateException("Actual body, focused query or match count missing");
            String body=text(bodyNode.getText());
            if(offset<0 || offset+query.length()>body.length() || !body.regionMatches(true,offset,query,0,query.length()))
                throw new IllegalStateException("Requested fixture is not an actual literal occurrence");
            String key=AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY;
            if(!bodyNode.getAvailableExtraData().contains(key))throw new IllegalStateException("Native character locations unsupported");
            Bundle requested=new Bundle();
            requested.putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX,offset);
            requested.putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH,1);
            if(!bodyNode.refreshWithExtraData(key,requested))throw new IllegalStateException("Fresh character location rejected");
            android.os.Parcelable[] locations=bodyNode.getExtras().getParcelableArray(key);
            if(locations==null || locations.length!=1 || !(locations[0] instanceof android.graphics.RectF))
                throw new IllegalStateException("Selected fixture glyph is not visible");
            android.graphics.RectF glyph=(android.graphics.RectF)locations[0];
            Rect bodyBounds=new Rect(),queryBounds=new Rect(),counterBounds=new Rect();
            bodyNode.getBoundsInScreen(bodyBounds);queryNode.getBoundsInScreen(queryBounds);
            counterNode.getBoundsInScreen(counterBounds);
            if(glyph.isEmpty() || !new android.graphics.RectF(bodyBounds).contains(glyph) ||
                glyph.top<Math.max(queryBounds.bottom,counterBounds.bottom))
                throw new IllegalStateException("Selected glyph outside current editor viewport");
            if(!queryNode.refresh() || !queryNode.isFocused() || !query.equals(text(queryNode.getText())))
                throw new IllegalStateException("Search navigation stole query focus");
            Rect imeBounds=null;
            java.util.List<AccessibilityWindowInfo> windows=automation.getWindows();
            try {
                for(AccessibilityWindowInfo window:windows)if(window.getType()==AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    Rect candidate=new Rect();window.getBoundsInScreen(candidate);
                    if(!candidate.isEmpty())imeBounds=candidate;
                }
            } finally { for(AccessibilityWindowInfo window:windows)window.recycle(); }
            if(imeBounds==null)throw new IllegalStateException("Query keyboard missing");
            if(glyph.bottom>imeBounds.top)throw new IllegalStateException("Selected glyph outside current editor viewport above the keyboard");
            if(datesVisible)throw new IllegalStateException("Dates still visible with query keyboard open");
            screenshot=automation.takeScreenshot();
            if(screenshot==null)throw new IllegalStateException("No current screenshot");
            File base=getContext().getExternalFilesDir(null);
            if(base==null || (!base.isDirectory()&&!base.mkdirs()))throw new IllegalStateException("No owned output");
            String prefix="find-"+nonce;
            try(FileOutputStream stream=new FileOutputStream(new File(base,prefix+".xml"))) {
                XmlSerializer xml=Xml.newSerializer();xml.setOutput(stream,"UTF-8");xml.startDocument("UTF-8",true);
                xml.startTag(null,"hierarchy");xml.attribute(null,"nonce",nonce);
                xml.attribute(null,"root-package",text(root.getPackageName()));
                writeNode(xml,root,0);xml.endTag(null,"hierarchy");xml.endDocument();
            }
            try(FileOutputStream stream=new FileOutputStream(new File(base,prefix+".png"))) {
                if(!screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,stream))throw new IllegalStateException("No PNG");
            }
            org.json.JSONObject report=new org.json.JSONObject();
            report.put("status","success");report.put("nonce",nonce);report.put("package","com.notessync.app");
            report.put("body_sha256",sha(body));report.put("offset",offset);report.put("literal",body.substring(offset,offset+query.length()));
            report.put("query",query);report.put("query_focused",true);report.put("counter",counter);
            report.put("glyph",box(glyph));report.put("body_bounds",box(new android.graphics.RectF(bodyBounds)));
            report.put("query_bounds",box(new android.graphics.RectF(queryBounds)));report.put("counter_bounds",box(new android.graphics.RectF(counterBounds)));
            report.put("dates_visible",datesVisible);
            report.put("ime_bounds",box(new android.graphics.RectF(imeBounds)));
            report.put("character_location_key",key);report.put("capture_uptime",SystemClock.uptimeMillis());
            try(FileOutputStream stream=new FileOutputStream(new File(base,prefix+".json"))){stream.write(report.toString().getBytes("UTF-8"));}
        } finally {
            root.recycle();if(bodyNode!=null)bodyNode.recycle();if(queryNode!=null)queryNode.recycle();
            if(counterNode!=null)counterNode.recycle();if(screenshot!=null)screenshot.recycle();
        }
    }
    private AccessibilityNodeInfo liveRoot''')


def verify_capture(report, nonce, body_sha, offset, counter):
    assert report['status'] == 'success' and report['nonce'] == nonce and report['package'] == ui.PACKAGE
    assert report['body_sha256'] == body_sha and report['offset'] == offset and report['counter'] == counter
    assert report['query'] == 'needle' and report['query_focused'] is True
    assert report['literal'].lower() == 'needle'
    assert report['character_location_key'] == 'android.view.accessibility.extra.DATA_TEXT_CHARACTER_LOCATION_KEY'
    glyph = report['glyph']; body = report['body_bounds']; query = report['query_bounds']
    count = report['counter_bounds']; ime = report['ime_bounds']
    assert report['dates_visible'] is False
    for box in [glyph, body, query, count, ime]:
        assert len(box) == 4 and all(isinstance(v, (int, float)) and not isinstance(v, bool) for v in box)
        import math
        assert all(math.isfinite(v) for v in box) and box[0] < box[2] and box[1] < box[3]
    assert body[0] <= glyph[0] < glyph[2] <= body[2] and body[1] <= glyph[1] < glyph[3] <= body[3]
    assert glyph[1] >= max(query[3], count[3]) and glyph[3] <= ime[1]


class EditorFind(live.LiveHierarchy):
    def prepare(self):
        original = live.JAVA
        try:
            live.JAVA = JAVA
            super().prepare()
        finally:
            live.JAVA = original

    def capture(self, output, label, body_sha, offset, counter):
        import shlex
        nonce = uuid.uuid4().hex
        args = ['am', 'instrument', '-w', '-e', 'nonce', nonce, '-e', 'operation', 'find',
                '-e', 'query', 'needle', '-e', 'body_sha', body_sha, '-e', 'offset', str(offset),
                '-e', 'counter', counter, live.PACKAGE + '/.ProbeInstrumentation']
        status = ui.adb('shell', shlex.join(args))
        (output / (label + '-instrumentation.txt')).write_text(status)
        assert 'INSTRUMENTATION_CODE: -1' in status and 'status=success' in status and 'nonce=' + nonce in status, status
        remote = f'/sdcard/Android/data/{live.PACKAGE}/files/find-{nonce}'
        report = json.loads(ui.adb('shell', 'cat', remote + '.json'))
        verify_capture(report, nonce, body_sha, offset, counter)
        for suffix in ['json', 'xml', 'png']:
            (output / (label + '.' + suffix)).write_bytes(ui.adb('exec-out', 'cat', remote + '.' + suffix, binary=True))
        ui.adb('shell', 'rm', '-f', remote + '.json', remote + '.xml', remote + '.png')
        return report
