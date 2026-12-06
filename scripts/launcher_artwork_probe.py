"""Render the actual installed launcher drawable in a disposable GHA-only instrumentation package."""
import json
import re
import uuid
from pathlib import Path
import live_hierarchy_probe as live
import release_settings_gc_probe as ui

JAVA = live.JAVA.replace('private String nonce;', 'private String nonce;\n    private Bundle arguments;')
JAVA = JAVA.replace('super.onCreate(arguments);', 'super.onCreate(arguments);\n        this.arguments = arguments;')
JAVA = JAVA.replace('AccessibilityNodeInfo root = liveRoot(automation);', '''
            if ("launcher".equals(arguments.getString("operation", ""))) {
                renderLauncher(automation);
                result.putString("status", "success"); result.putString("nonce", nonce);
                finish(Activity.RESULT_OK, result); return;
            }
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
        int[] defaultPixels=null;
        try{
            for(int y=0;y<pixels;y++)for(int x=0;x<pixels;x++){
                int c=original.getPixel(x,y);
                if(android.graphics.Color.alpha(c)>240 && android.graphics.Color.red(c)<125 &&
                    android.graphics.Color.green(c)<80 && android.graphics.Color.blue(c)<145)defaultDark++;
            }
            if(expected>=109){
                defaultPixels=new int[pixels*pixels];
                original.getPixels(defaultPixels,0,pixels,0,0,pixels,pixels);
            }
        }finally{original.recycle();}
        if(expected<109 && defaultDark!=0)throw new IllegalStateException("Legacy application artwork acquired the Glass contour");
        android.content.Intent query = new android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_LAUNCHER).setPackage(pkg);
        java.util.List<android.content.pm.ResolveInfo> active=pm.queryIntentActivities(query,0);
        if(active.size()!=1 || !active.get(0).activityInfo.name.equals(alias.getClassName()))
            throw new IllegalStateException("Expected exactly the selected Glass launcher");
        org.json.JSONArray all=new org.json.JSONArray();
        for(android.content.pm.ResolveInfo row:pm.queryIntentActivities(query,android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS))all.put(row.activityInfo.name);
        if(all.length()!=(expected>=106?4:3))throw new IllegalStateException("Unexpected launcher alias count");
        boolean defaultMatchesGradient=false;
        if(expected>=106){
            android.content.ComponentName gradient=new android.content.ComponentName(pkg,pkg+".launcher.GradientIcon");
            android.content.pm.ActivityInfo gradientInfo=pm.getActivityInfo(gradient,android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS);
            if(!target.getResources().getResourceName(gradientInfo.getIconResource()).equals(pkg+":mipmap/launcher_gradient"))
                throw new IllegalStateException("Wrong gradient resource");
            android.graphics.drawable.Drawable gradientIcon=gradientInfo.loadIcon(pm).mutate();
            if(!(gradientIcon instanceof android.graphics.drawable.AdaptiveIconDrawable))
                throw new IllegalStateException("Expected adaptive gradient icon");
            android.graphics.Bitmap gradientBitmap=android.graphics.Bitmap.createBitmap(pixels,pixels,android.graphics.Bitmap.Config.ARGB_8888);
            try{
                gradientIcon.setBounds(0,0,pixels,pixels);
                gradientIcon.draw(new android.graphics.Canvas(gradientBitmap));
                int contour=0;
                for(int y=0;y<pixels;y++)for(int x=0;x<pixels;x++){
                    int c=gradientBitmap.getPixel(x,y);
                    if(android.graphics.Color.alpha(c)>240 && android.graphics.Color.red(c)<125 &&
                        android.graphics.Color.green(c)<80 && android.graphics.Color.blue(c)<145)contour++;
                }
                if(contour<=10)throw new IllegalStateException("Missing gradient checkmark contour");
                if(expected>=109){
                    int[] gradientPixels=new int[pixels*pixels];
                    gradientBitmap.getPixels(gradientPixels,0,pixels,0,0,pixels,pixels);
                    defaultMatchesGradient=java.util.Arrays.equals(defaultPixels,gradientPixels);
                    if(!defaultMatchesGradient)throw new IllegalStateException("Application artwork must match the gradient launcher");
                }
                File output=getContext().getExternalFilesDir(null);
                if(output==null)throw new IllegalStateException("No owned gradient output directory");
                try(FileOutputStream out=new FileOutputStream(new File(output,"gradient-"+nonce+".png"))){
                    if(!gradientBitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out))
                        throw new IllegalStateException("Missing gradient image");
                }
            }finally{gradientBitmap.recycle();}
        }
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
        report.put("default_matches_gradient",defaultMatchesGradient);
        report.put("system_round_icon_config",useRoundIcon);report.put("system_round_icon_config_id",roundConfigId);
        report.put("system_round_icon_config_name",roundConfigName);
        try(FileOutputStream out=new FileOutputStream(new File(base,"icon-"+nonce+".json"))){out.write(report.toString().getBytes("UTF-8"));}
    }
    private AccessibilityNodeInfo liveRoot''')
assert JAVA.count('private void renderIcon()') == 1
JAVA = JAVA.replace('    private AccessibilityNodeInfo liveRoot', r'''
    private void launcherEntries(AccessibilityNodeInfo node, String home, java.util.List<Rect> entries) {
        if (node.isVisibleToUser() && home.equals(text(node.getPackageName())) &&
            "NoteLS".equals(text(node.getText())) && "android.widget.TextView".equals(text(node.getClassName()))) {
            Rect bounds = new Rect(); node.getBoundsInScreen(bounds); entries.add(bounds);
        }
        for (int i=0;i<node.getChildCount();i++) {
            AccessibilityNodeInfo child=node.getChild(i);
            if(child!=null)try { launcherEntries(child,home,entries); } finally { child.recycle(); }
        }
    }
    private long[] launcherScore(android.graphics.Bitmap screen,java.util.List<int[]> samples,int x0,int y0,int side) {
        long error=0;int matchedDark=0;
        for(int[] sample:samples) {
            int c=screen.getPixel(x0+(int)((sample[0]+.5)*side/24),y0+(int)((sample[1]+.5)*side/24));
            int r=android.graphics.Color.red(c),g=android.graphics.Color.green(c),b=android.graphics.Color.blue(c);
            error+=Math.abs(r-sample[2])+Math.abs(g-sample[3])+Math.abs(b-sample[4]);
            if(sample[2]<125 && sample[3]<80 && sample[4]<145 && r<125 && g<80 && b<145)matchedDark++;
        }
        return new long[]{error,matchedDark};
    }
    private boolean betterLauncherMatch(long[] score,long best,int bestDark,int samples,int referenceDark) {
        boolean ready=score[0]<=15L*3*samples && score[1]*2>=referenceDark;
        boolean bestReady=best<=15L*3*samples && bestDark*2>=referenceDark;
        // Contrast is a required constraint, not a soft part of the texture score.
        // A slightly closer pink background must never replace a valid contour match.
        return ready!=bestReady ? ready : score[0]<best;
    }
    private void renderLauncher(UiAutomation automation) throws Exception {
        String home=arguments.getString("home", "");
        if(!home.matches("[a-zA-Z0-9_.]+") || home.equals("com.notessync.app"))
            throw new IllegalArgumentException("Expected actual HOME package");
        AccessibilityNodeInfo root=liveRoot(automation);
        android.graphics.Bitmap screenshot=null,reference=null;
        try {
            if(!home.contentEquals(root.getPackageName()))throw new IllegalStateException("Wrong launcher window");
            java.util.List<Rect> entries=new java.util.ArrayList<>();launcherEntries(root,home,entries);
            if(entries.size()!=1)throw new IllegalStateException("Expected one visible NoteLS launcher entry");
            Rect node=entries.get(0);
            screenshot=automation.takeScreenshot();
            if(screenshot==null || node.left<0 || node.top<0 || node.right>screenshot.getWidth() ||
                node.bottom>screenshot.getHeight() || node.isEmpty())throw new IllegalStateException("Invalid launcher viewport");
            android.content.pm.PackageManager pm=getContext().getPackageManager();
            String pkg="com.notessync.app";
            android.content.pm.PackageInfo installed=pm.getPackageInfo(pkg,0);
            long code=Long.parseLong(arguments.getString("code"));
            if(installed.getLongVersionCode()!=code || (installed.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0)
                throw new IllegalStateException("Wrong installed release");
            android.content.Intent query=new android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER).setPackage(pkg);
            java.util.List<android.content.pm.ResolveInfo> aliases=pm.queryIntentActivities(query,0);
            if(aliases.size()!=1 || !aliases.get(0).activityInfo.name.equals(pkg+".launcher.GlassIcon"))
                throw new IllegalStateException("Selected launcher changed during capture");
            android.content.pm.ActivityInfo info=aliases.get(0).activityInfo;
            android.content.Context target=getContext().createPackageContext(pkg,android.content.Context.CONTEXT_IGNORE_SECURITY);
            String resource=target.getResources().getResourceName(info.getIconResource());
            if(!resource.equals(pkg+":mipmap/launcher_glass"))throw new IllegalStateException("Wrong reference resource");
            android.graphics.drawable.Drawable drawable=info.loadIcon(pm).mutate();
            if(!(drawable instanceof android.graphics.drawable.AdaptiveIconDrawable))throw new IllegalStateException("Wrong adaptive reference");
            float density=getContext().getResources().getDisplayMetrics().density;
            int pixels=Math.round(48*density),step=Math.max(1,Math.round(2*density));
            reference=android.graphics.Bitmap.createBitmap(pixels,pixels,android.graphics.Bitmap.Config.ARGB_8888);
            drawable.setBounds(0,0,pixels,pixels);drawable.draw(new android.graphics.Canvas(reference));
            java.util.List<int[]> samples=new java.util.ArrayList<>();int referenceDark=0;
            for(int y=0;y<24;y++)for(int x=0;x<24;x++) {
                int c=reference.getPixel((int)((x+.5)*pixels/24),(int)((y+.5)*pixels/24));
                if(android.graphics.Color.alpha(c)>240) {
                    int r=android.graphics.Color.red(c),g=android.graphics.Color.green(c),b=android.graphics.Color.blue(c);
                    samples.add(new int[]{x,y,r,g,b});if(r<125 && g<80 && b<145)referenceDark++;
                }
            }
            if(samples.size()<128 || referenceDark<10)throw new IllegalStateException("Missing contrasting reference samples");
            long best=Long.MAX_VALUE;Rect match=null;int bestDark=0;
            for(int side=Math.round(32*density);side<=Math.round(64*density);side+=step)
                for(int dx=-2*step;dx<=2*step;dx+=step) {
                    int x0=(node.left+node.right-side)/2+dx;
                    if(x0<node.left || x0+side>node.right)continue;
                    for(int y0=node.top;y0<=Math.min(node.bottom-side,node.top+node.height()/2);y0+=step) {
                        long[] score=launcherScore(screenshot,samples,x0,y0,side);
                        if(betterLauncherMatch(score,best,bestDark,samples.size(),referenceDark)){best=score[0];match=new Rect(x0,y0,x0+side,y0+side);bestDark=(int)score[1];}
                    }
                }
            if(match==null)throw new IllegalStateException("No bounded launcher icon region");
            // Launcher normalization uses native pixels, not an integer number of dp.
            // Refine alignment only; the RGB and contrasting-contour gates stay identical.
            Rect coarse=new Rect(match);
            for(int side=Math.max(Math.round(32*density),coarse.width()-step);side<=Math.min(Math.round(64*density),coarse.width()+step);side++)
                for(int x0=coarse.left-step;x0<=coarse.left+step;x0++)
                    for(int y0=coarse.top-step;y0<=coarse.top+step;y0++) {
                        if(x0<node.left || x0+side>node.right || y0<node.top || y0+side>node.bottom ||
                            y0>node.top+node.height()/2 || Math.abs(x0-(node.left+node.right-side)/2)>2*step)continue;
                        long[] score=launcherScore(screenshot,samples,x0,y0,side);
                        if(betterLauncherMatch(score,best,bestDark,samples.size(),referenceDark)){best=score[0];match=new Rect(x0,y0,x0+side,y0+side);bestDark=(int)score[1];}
                    }
            double mean=best/(3.0*samples.size());
            boolean ready=mean<=15 && bestDark*2>=referenceDark;
            File base=getContext().getExternalFilesDir(null);
            if(base==null || (!base.isDirectory()&&!base.mkdirs()))throw new IllegalStateException("No owned output directory");
            try(FileOutputStream out=new FileOutputStream(new File(base,"launcher-"+nonce+".xml"))) {
                XmlSerializer xml=Xml.newSerializer();xml.setOutput(out,"UTF-8");xml.startDocument("UTF-8",true);
                xml.startTag(null,"hierarchy");xml.attribute(null,"nonce",nonce);
                xml.attribute(null,"captured-uptime",Long.toString(SystemClock.uptimeMillis()));
                xml.attribute(null,"root-package",home);xml.attribute(null,"window-id",Integer.toString(root.getWindowId()));
                writeNode(xml,root,0);xml.endTag(null,"hierarchy");xml.endDocument();
            }
            try(FileOutputStream out=new FileOutputStream(new File(base,"launcher-"+nonce+".png"))) {
                if(!screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out))throw new IllegalStateException("Missing launcher pixels");
            }
            org.json.JSONObject report=new org.json.JSONObject();report.put("status","success");report.put("nonce",nonce);
            report.put("root_package",home);report.put("version_code",code);report.put("resource",resource);
            report.put("density",density);report.put("reference_pixels",pixels);report.put("grid",24);
            report.put("node",new org.json.JSONArray(new int[]{node.left,node.top,node.right,node.bottom}));
            report.put("bounds",new org.json.JSONArray(new int[]{match.left,match.top,match.right,match.bottom}));
            report.put("coarse_bounds",new org.json.JSONArray(new int[]{coarse.left,coarse.top,coarse.right,coarse.bottom}));
            report.put("refinement_radius_px",step);
            report.put("samples",samples.size());report.put("error_sum",best);report.put("mean_absolute_rgb_error",mean);
            report.put("reference_dark_samples",referenceDark);report.put("matched_dark_samples",bestDark);report.put("ready",ready);
            try(FileOutputStream out=new FileOutputStream(new File(base,"launcher-"+nonce+".json"))) { out.write(report.toString().getBytes("UTF-8")); }
        } finally { root.recycle();if(screenshot!=null)screenshot.recycle();if(reference!=null)reference.recycle(); }
    }
    private AccessibilityNodeInfo liveRoot''')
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
    assert report['default_resource']==expected
    if report['version_code'] >= 109:
        assert report['default_icon_dark_pixels'] > 10 and report['default_matches_gradient'] is True
    else:
        assert report['default_icon_dark_pixels'] == 0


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
        if code >= 106:
            gradient=f'/sdcard/Android/data/{live.PACKAGE}/files/gradient-{nonce}.png'
            gradient_image=ui.adb('exec-out','cat',gradient,binary=True)
            assert gradient_image.startswith(b'\x89PNG\r\n\x1a\n')
            (output/f'gradient-{dp}.png').write_bytes(gradient_image)
            ui.adb('shell','rm','-f',gradient)
        ui.adb('shell','rm','-f',remote+'.json',remote+'.png')
        return report

    def launcher(self, code, home, output):
        assert self.prepared and re.fullmatch(r'[a-zA-Z0-9_.]+', home) and home != ui.PACKAGE
        nonce=uuid.uuid4().hex
        status=ui.adb('shell','am','instrument','-w','-e','nonce',nonce,'-e','operation','launcher',
                      '-e','code',str(code),'-e','home',home,live.PACKAGE+'/.ProbeInstrumentation')
        (output/'icon-launcher-instrumentation.txt').write_text(status)
        assert 'INSTRUMENTATION_CODE: -1' in status and 'status=success' in status and 'nonce='+nonce in status,status
        remote=f'/sdcard/Android/data/{live.PACKAGE}/files/launcher-{nonce}'
        report=json.loads(ui.adb('shell','cat',remote+'.json'))
        assert report['status']=='success' and report['nonce']==nonce and report['root_package']==home
        for extension in ['png','xml','json']:
            (output/('icon-launcher.'+extension)).write_bytes(ui.adb('exec-out','cat',remote+'.'+extension,binary=True))
        ui.adb('shell','rm','-f',remote+'.png',remote+'.xml',remote+'.json')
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
