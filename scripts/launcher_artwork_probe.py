"""Render the actual installed launcher drawable in a disposable GHA-only instrumentation package."""
import json
import uuid
from pathlib import Path
import live_hierarchy_probe as live
import release_settings_gc_probe as ui

JAVA = live.JAVA.replace('private String nonce;', 'private String nonce;\n    private Bundle arguments;')
JAVA = JAVA.replace('super.onCreate(arguments);', 'super.onCreate(arguments);\n        this.arguments = arguments;')
JAVA = JAVA.replace('AccessibilityNodeInfo root = liveRoot(automation);', '''
            if ("preview".equals(arguments.getString("operation", ""))) {
                renderPreview(automation);
                result.putString("status", "success"); result.putString("nonce", nonce);
                finish(Activity.RESULT_OK, result); return;
            }
            if ("icon".equals(arguments.getString("operation", ""))) {
                renderIcon();
                result.putString("status", "success"); result.putString("nonce", nonce);
                finish(Activity.RESULT_OK, result); return;
            }
            AccessibilityNodeInfo root = liveRoot(automation);''')
JAVA = JAVA.replace('    private AccessibilityNodeInfo liveRoot', r'''
    private void renderIcon() throws Exception {
        final String pkg = "com.notessync.app";
        android.content.pm.PackageManager pm = getContext().getPackageManager();
        android.content.pm.PackageInfo installed = pm.getPackageInfo(pkg, 0);
        long expected = Long.parseLong(arguments.getString("code"));
        if (installed.getLongVersionCode() != expected) throw new IllegalStateException("Wrong installed package version");
        if ((installed.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
            throw new IllegalStateException("Release must be non-debuggable");
        android.content.ComponentName alias = new android.content.ComponentName(pkg, pkg+".launcher.GlassIcon");
        android.content.pm.ActivityInfo info = pm.getActivityInfo(alias, android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS);
        android.content.Context target = getContext().createPackageContext(pkg, android.content.Context.CONTEXT_IGNORE_SECURITY);
        String resource = target.getResources().getResourceName(info.getIconResource());
        if (!resource.equals(pkg+":mipmap/launcher_glass")) throw new IllegalStateException("Wrong glass resource");
        android.graphics.drawable.Drawable icon = info.loadIcon(pm).mutate();
        if (!(icon instanceof android.graphics.drawable.AdaptiveIconDrawable)) throw new IllegalStateException("Expected actual adaptive launcher icon");
        int dp = Integer.parseInt(arguments.getString("dp"));
        if (dp != 48 && dp != 96) throw new IllegalArgumentException("Expected launcher sizes48/96dp");
        float density = getContext().getResources().getDisplayMetrics().density;
        int pixels = Math.round(dp*density);
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(pixels,pixels,android.graphics.Bitmap.Config.ARGB_8888);
        icon.setBounds(0,0,pixels,pixels); icon.draw(new android.graphics.Canvas(bitmap));
        int dark=0;
        for(int y=0;y<pixels;y++)for(int x=0;x<pixels;x++){
            int color=bitmap.getPixel(x,y);
            if(android.graphics.Color.alpha(color)>240 && android.graphics.Color.red(color)<125 &&
                android.graphics.Color.green(color)<80 && android.graphics.Color.blue(color)<145)dark++;
        }
        if(dark<=10)throw new IllegalStateException("Missing contrasting glass contour");
        String defaultResource=target.getResources().getResourceName(installed.applicationInfo.icon);
        android.content.res.Resources system=android.content.res.Resources.getSystem();
        int roundConfigId=system.getIdentifier("config_useRoundIcon","bool","android");
        if(roundConfigId==0)throw new IllegalStateException("Missing framework round-icon configuration");
        boolean useRoundIcon=system.getBoolean(roundConfigId);
        String roundConfigName=system.getResourceName(roundConfigId);
        if(!roundConfigName.equals("android:bool/config_useRoundIcon"))throw new IllegalStateException("Wrong framework icon policy");
        String expectedDefault=pkg+":mipmap/"+(useRoundIcon?"ic_launcher_round":"ic_launcher");
        if(!defaultResource.equals(expectedDefault))throw new IllegalStateException("Default application resource differs from actual framework policy: "+defaultResource+" expected="+expectedDefault);
        android.graphics.drawable.Drawable defaultIcon=target.getResources().getDrawable(installed.applicationInfo.icon,target.getTheme()).mutate();
        if(!(defaultIcon instanceof android.graphics.drawable.AdaptiveIconDrawable))throw new IllegalStateException("Default adaptive icon changed");
        android.graphics.Bitmap original=android.graphics.Bitmap.createBitmap(pixels,pixels,android.graphics.Bitmap.Config.ARGB_8888);
        defaultIcon.setBounds(0,0,pixels,pixels);defaultIcon.draw(new android.graphics.Canvas(original));
        int defaultDark=0;
        try{
            for(int y=0;y<pixels;y++)for(int x=0;x<pixels;x++){
                int c=original.getPixel(x,y);
                if(android.graphics.Color.alpha(c)>240 && android.graphics.Color.red(c)<125 &&
                    android.graphics.Color.green(c)<80 && android.graphics.Color.blue(c)<145)defaultDark++;
            }
        }finally{original.recycle();}
        if(defaultDark!=0)throw new IllegalStateException("Default application and Planner acquired the Glass contour");
        android.content.Intent query = new android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_LAUNCHER).setPackage(pkg);
        java.util.List<android.content.pm.ResolveInfo> active=pm.queryIntentActivities(query,0);
        if(active.size()!=1 || !active.get(0).activityInfo.name.equals(alias.getClassName()))
            throw new IllegalStateException("Expected exactly the selected Glass launcher");
        org.json.JSONArray all=new org.json.JSONArray();
        for(android.content.pm.ResolveInfo row:pm.queryIntentActivities(query,android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS))all.put(row.activityInfo.name);
        if(all.length()!=3)throw new IllegalStateException("Stable alias count changed");
        android.content.ComponentName main=new android.content.ComponentName(pkg,pkg+".MainActivity");
        boolean mainEnabled=pm.getActivityInfo(main,0).enabled;
        int mainState=pm.getComponentEnabledSetting(main);
        if(!mainEnabled || mainState!=android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            throw new IllegalStateException("MainActivity component changed");
        File base=getContext().getExternalFilesDir(null);
        if(base==null || (!base.isDirectory()&&!base.mkdirs()))throw new IllegalStateException("No owned output directory");
        try(FileOutputStream out=new FileOutputStream(new File(base,"icon-"+nonce+".png"))){
            if(!bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out))throw new IllegalStateException("No PNG");
        }finally{bitmap.recycle();}
        org.json.JSONObject report=new org.json.JSONObject();
        report.put("status","success");report.put("nonce",nonce);report.put("package",pkg);
        report.put("version_code",installed.getLongVersionCode());report.put("version_name",installed.versionName);
        report.put("debuggable",false);report.put("resource",resource);report.put("drawable_class",icon.getClass().getName());
        report.put("dp",dp);report.put("pixels",pixels);report.put("density",density);report.put("dark_pixels",dark);
        report.put("launcher_count",active.size());report.put("active_alias",alias.getClassName());report.put("all_aliases",all);
        report.put("main_enabled",mainEnabled);report.put("main_component_state",mainState);
        report.put("default_resource",defaultResource);report.put("default_icon_dark_pixels",defaultDark);
        report.put("system_round_icon_config",useRoundIcon);report.put("system_round_icon_config_id",roundConfigId);
        report.put("system_round_icon_config_name",roundConfigName);
        try(FileOutputStream out=new FileOutputStream(new File(base,"icon-"+nonce+".json"))){out.write(report.toString().getBytes("UTF-8"));}
    }
    private AccessibilityNodeInfo liveRoot''')
assert JAVA.count('private void renderIcon()') == 1
JAVA = JAVA.replace('    private AccessibilityNodeInfo liveRoot', r'''
    private void renderPreview(UiAutomation automation) throws Exception {
        AccessibilityNodeInfo root=liveRoot(automation);
        try { if(!"com.notessync.app".contentEquals(root.getPackageName()))throw new IllegalStateException("Wrong preview window"); }
        finally { root.recycle(); }
        android.graphics.Bitmap bitmap=automation.takeScreenshot();
        if(bitmap==null)throw new IllegalStateException("No actual preview screenshot");
        int x0=Integer.parseInt(arguments.getString("x0")),y0=Integer.parseInt(arguments.getString("y0"));
        int x1=Integer.parseInt(arguments.getString("x1")),y1=Integer.parseInt(arguments.getString("y1"));
        if(x0<0 || y0<0 || x1>bitmap.getWidth() || y1>bitmap.getHeight() || x0>=x1 || y0>=y1)
            throw new IllegalArgumentException("Invalid actual preview region");
        int dark=0,pink=0;
        for(int y=y0;y<y1;y++)for(int x=x0;x<x1;x++){
            int c=bitmap.getPixel(x,y);int r=android.graphics.Color.red(c),g=android.graphics.Color.green(c),b=android.graphics.Color.blue(c);
            if(r<125 && g<80 && b<145)dark++;
            if(r>150 && b>120 && g<200)pink++;
        }
        org.json.JSONObject report=new org.json.JSONObject();report.put("status","success");report.put("nonce",nonce);
        report.put("ui_nonce",arguments.getString("ui_nonce"));report.put("root_package","com.notessync.app");
        report.put("roi",new org.json.JSONArray(new int[]{x0,y0,x1,y1}));
        report.put("screen_width",bitmap.getWidth());report.put("screen_height",bitmap.getHeight());
        report.put("dark_pixels",dark);report.put("pink_pixels",pink);report.put("ready",dark>10 && pink>100);
        File base=getContext().getExternalFilesDir(null);
        if(base==null || (!base.isDirectory()&&!base.mkdirs()))throw new IllegalStateException("No owned output directory");
        try(FileOutputStream out=new FileOutputStream(new File(base,"preview-"+nonce+".png"))){
            if(!bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out))throw new IllegalStateException("No preview PNG");
        }finally{bitmap.recycle();}
        try(FileOutputStream out=new FileOutputStream(new File(base,"preview-"+nonce+".json"))){out.write(report.toString().getBytes("UTF-8"));}
    }
    private AccessibilityNodeInfo liveRoot''')
MANIFEST = live.MANIFEST.replace('<application', '<queries><package android:name="com.notessync.app" /></queries>\n<application')


def validate_default_icon(report):
    # Android's PackageInfoUtils selects roundIconRes when the actual framework flag is true.
    assert type(report['system_round_icon_config']) is bool
    assert type(report['system_round_icon_config_id']) is int and report['system_round_icon_config_id']>0
    assert report['system_round_icon_config_name']=='android:bool/config_useRoundIcon'
    expected='com.notessync.app:mipmap/'+('ic_launcher_round' if report['system_round_icon_config'] else 'ic_launcher')
    assert report['default_resource']==expected and report['default_icon_dark_pixels']==0


class LauncherArtwork(live.LiveHierarchy):
    def prepare(self):
        original_java, original_manifest = live.JAVA, live.MANIFEST
        try:
            live.JAVA, live.MANIFEST = JAVA, MANIFEST
            super().prepare()
        finally:
            live.JAVA, live.MANIFEST = original_java, original_manifest

    def render(self, code, dp, output):
        assert self.prepared and dp in (48,96)
        nonce=uuid.uuid4().hex
        status=ui.adb('shell','am','instrument','-w','-e','nonce',nonce,'-e','operation','icon',
                      '-e','code',str(code),'-e','dp',str(dp),live.PACKAGE+'/.ProbeInstrumentation')
        (output/f'icon-{dp}-instrumentation.txt').write_text(status)
        assert 'INSTRUMENTATION_CODE: -1' in status and 'status=success' in status and 'nonce='+nonce in status, status
        remote=f'/sdcard/Android/data/{live.PACKAGE}/files/icon-{nonce}'
        report=json.loads(ui.adb('shell','cat',remote+'.json'))
        assert report['status']=='success' and report['nonce']==nonce and report['version_code']==code and report['dp']==dp
        validate_default_icon(report)
        image=ui.adb('exec-out','cat',remote+'.png',binary=True)
        assert image.startswith(b'\x89PNG\r\n\x1a\n')
        (output/f'icon-{dp}.png').write_bytes(image)
        (output/f'icon-{dp}.json').write_text(json.dumps(report,indent=2)+'\n')
        ui.adb('shell','rm','-f',remote+'.json',remote+'.png')
        return report

    def preview(self, region, ui_nonce, output):
        assert self.prepared and len(region)==4
        nonce=uuid.uuid4().hex
        args=['-e','nonce',nonce,'-e','operation','preview','-e','ui_nonce',ui_nonce]
        for key,value in zip(['x0','y0','x1','y1'],region):args+=['-e',key,str(value)]
        status=ui.adb('shell','am','instrument','-w',*args,live.PACKAGE+'/.ProbeInstrumentation')
        assert 'INSTRUMENTATION_CODE: -1' in status and 'status=success' in status and 'nonce='+nonce in status,status
        remote=f'/sdcard/Android/data/{live.PACKAGE}/files/preview-{nonce}'
        report=json.loads(ui.adb('shell','cat',remote+'.json'))
        assert report['status']=='success' and report['nonce']==nonce and report['ui_nonce']==ui_nonce and report['roi']==region
        (output/'icon-settings-preview-instrumentation.txt').write_text(status)
        (output/'icon-settings-preview.png').write_bytes(ui.adb('exec-out','cat',remote+'.png',binary=True))
        (output/'icon-settings-preview.json').write_text(json.dumps(report,indent=2)+'\n')
        ui.adb('shell','rm','-f',remote+'.png',remote+'.json')
        return report
