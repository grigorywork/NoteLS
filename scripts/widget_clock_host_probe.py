"""Disposable public AppWidgetHost for cold clock-event and nonwakeup lifetime evidence. No NoteLS reflection."""
import os,subprocess,tempfile,zipfile
from pathlib import Path
import release_settings_gc_probe as ui
PACKAGE='com.notessync.clockhostprobe'
JAVA=r'''
package com.notessync.clockhostprobe;
import android.app.*;
import android.appwidget.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.time.*;
import java.time.format.TextStyle;
import java.util.Locale;

public class HostActivity extends Activity {
    private static final String OLD="Previous date snapshot";
    private final Handler handler=new Handler(Looper.getMainLooper());
    private AppWidgetHost host; private TrackingView widget; private int widgetId=-1;
    private String nonce,mode; private long generation;private FrameLayout root;
    private final class TrackingView extends AppWidgetHostView {
        int updates=0;boolean local=false;
        TrackingView(Context context){super(context);}
        @Override public void updateAppWidget(RemoteViews views){super.updateAppWidget(views);if(!local)updates++;}
        void stale(){
            local=true;
            try {RemoteViews views=new RemoteViews(getPackageName(),android.R.layout.simple_list_item_1);
                views.setTextViewText(android.R.id.text1,OLD);updateAppWidget(views);updates=0;
            } finally {local=false;}
        }
    }
    @Override public void onCreate(Bundle state){super.onCreate(state);host=new AppWidgetHost(this,173){
        @Override protected AppWidgetHostView onCreateView(Context context,int id,AppWidgetProviderInfo info){return new TrackingView(context);}
    };host.startListening();dispatch(getIntent());}
    @Override public void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);dispatch(intent);}
    @Override public void onDestroy(){generation++;handler.removeCallbacksAndMessages(null);host.stopListening();super.onDestroy();}
    private int appId(String name) throws Exception {
        return getPackageManager().getResourcesForApplication("com.notessync.app")
            .getIdentifier(name,"id","com.notessync.app");
    }
    private TextView titleView() throws Exception {
        if(widget==null)return null;
        View view=widget.findViewById(appId("widget_month_title"));
        return view instanceof TextView?(TextView)view:null;
    }
    private String title() throws Exception {
        TextView view=titleView();
        return view==null?"":view.getText().toString();
    }
    private String titleDescription() throws Exception {
        TextView view=titleView();
        return view==null||view.getContentDescription()==null?"":view.getContentDescription().toString();
    }
    private boolean currentMonth(YearMonth now) throws Exception {
        if(widget==null)return false;
        View grid=widget.findViewById(appId("calendar_grid"));
        String header=title();
        if(grid instanceof GridView)return header.contains(Integer.toString(now.getYear()));
        if(!(grid instanceof LinearLayout) || !titleDescription().equals(header+", "+now.getYear()))return false;
        String russian=now.getMonth().getDisplayName(TextStyle.FULL_STANDALONE,Locale.forLanguageTag("ru"));
        String english=now.getMonth().getDisplayName(TextStyle.FULL_STANDALONE,Locale.ENGLISH);
        if(!header.equalsIgnoreCase(russian) && !header.equalsIgnoreCase(english))return false;

        LocalDate first=now.atDay(1).minusDays(now.atDay(1).getDayOfWeek().getValue()-1);
        int rows=now.atEndOfMonth().isAfter(first.plusDays(34))?6:5;
        ViewGroup calendar=(ViewGroup)grid;
        if(calendar.getChildCount()!=rows)return false;
        int dateId=appId("day_number");
        for(int row=0;row<rows;row++){
            View week=calendar.getChildAt(row);
            if(!(week instanceof ViewGroup) || ((ViewGroup)week).getChildCount()!=7)return false;
            for(int column=0;column<7;column++){
                View day=((ViewGroup)week).getChildAt(column).findViewById(dateId);
                String expected=Integer.toString(first.plusDays(7L*row+column).getDayOfMonth());
                if(!(day instanceof TextView) || !expected.contentEquals(((TextView)day).getText()))return false;
            }
        }
        return true;
    }
    private boolean old(View view){if(view instanceof TextView&&OLD.contentEquals(((TextView)view).getText()))return true;
        if(view instanceof ViewGroup)for(int i=0;i<((ViewGroup)view).getChildCount();i++)if(old(((ViewGroup)view).getChildAt(i)))return true;return false;}
    private void dispatch(Intent intent){
        nonce=intent.getStringExtra("nonce");mode=intent.getStringExtra("mode");final long current=++generation;
        try {
            if(nonce==null||!nonce.matches("[a-f0-9]{32}")||mode==null)throw new AssertionError("Bad clock host input");
            if("bind".equals(mode)){
                if(widget!=null)throw new AssertionError("Duplicate bind");
                AppWidgetManager manager=AppWidgetManager.getInstance(this);
                ComponentName component=new ComponentName("com.notessync.app","com.notessync.app.widget.CalendarWidgetProvider");
                widgetId=host.allocateAppWidgetId();
                if(!manager.bindAppWidgetIdIfAllowed(widgetId,component))throw new AssertionError("Public bind not granted");
                AppWidgetProviderInfo info=manager.getAppWidgetInfo(widgetId);
                if(info==null||!component.equals(info.provider))throw new AssertionError("Wrong widget provider");
                widget=(TrackingView)host.createView(this,widgetId,info);widget.setAppWidget(widgetId,info);
                widget.updateAppWidgetSize(null,320,520,320,520);
                float density=getResources().getDisplayMetrics().density;root=new FrameLayout(this);
                root.addView(widget,new FrameLayout.LayoutParams(Math.round(320*density),Math.round(520*density)));setContentView(root);
            }else if("stale".equals(mode)){
                if(widget==null)throw new AssertionError("No bound widget");widget.stale();
            }else if("watch".equals(mode)){
                if(widget==null||widget.updates!=0||!old(widget))throw new AssertionError("Stale control not established");
                JSONObject armed=new JSONObject();armed.put("status","armed");armed.put("mode",mode);armed.put("nonce",nonce);
                armed.put("host_pid",android.os.Process.myPid());armed.put("widget_id",widgetId);
                armed.put("updates",widget.updates);armed.put("stale_visible",old(widget));
                saveFile("clock-armed.json",armed);
            }else if("delete".equals(mode)){
                if(widget==null||widgetId<0)throw new AssertionError("No owned widget to delete");
                host.deleteAppWidgetId(widgetId);widgetId=-1;root.removeAllViews();
                TextView deleted=new TextView(this);deleted.setText("Owned widget deleted");root.addView(deleted);
            }else throw new AssertionError("Unknown clock mode");
            root.setContentDescription("clock-host:"+nonce);
            final long deadline=SystemClock.uptimeMillis()+15000;
            handler.postDelayed(new Runnable(){public void run(){if(current!=generation)return;
                try {
                    boolean currentHeaderAndDates=!"delete".equals(mode)&&!"stale".equals(mode)&&currentMonth(YearMonth.now());
                    boolean ready="delete".equals(mode)||("stale".equals(mode)?widget.updates==0&&old(widget):widget.updates>0&&currentHeaderAndDates&&!old(widget));
                    if(!ready&&SystemClock.uptimeMillis()<deadline){handler.postDelayed(this,200);return;}
                    JSONObject value=new JSONObject();long now=System.currentTimeMillis();ZoneId zone=ZoneId.systemDefault();
                    value.put("status",ready?"success":"failure");value.put("nonce",nonce);value.put("mode",mode);
                    JSONArray owned=new JSONArray();for(int id:host.getAppWidgetIds())owned.put(id);value.put("owned_ids",owned);
                    value.put("widget_id",widgetId);value.put("updates",widget.updates);value.put("stale_visible",old(widget));value.put("title",title());
                    value.put("title_description",titleDescription());value.put("current_header_and_dates",currentHeaderAndDates);
                    value.put("host_pid",android.os.Process.myPid());value.put("zone",zone.getId());value.put("native_now",now);
                    value.put("next_midnight",Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());
                    save(value);
                }catch(Throwable error){failure(error);}
            }},"stale".equals(mode)?600:200);
        }catch(Throwable error){failure(error);}
    }
    private void failure(Throwable error){try {JSONObject value=new JSONObject();value.put("status","failure");value.put("nonce",nonce);value.put("error",error.toString());save(value);}catch(Exception ignored) {}}
    private void save(JSONObject value)throws Exception{saveFile("clock.json",value);}
    private void saveFile(String name,JSONObject value)throws Exception{File folder=getExternalFilesDir(null);if(folder==null)throw new AssertionError("No helper directory");
        folder.mkdirs();File target=new File(folder,name),temporary=new File(folder,name+".pending");try(FileOutputStream stream=new FileOutputStream(temporary)){stream.write(value.toString().getBytes("UTF-8"));}if(!temporary.renameTo(target))throw new AssertionError("Atomic report publish failed");}
}
'''
MANIFEST=f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{PACKAGE}">
<uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35"/>
<queries><package android:name="com.notessync.app"/></queries>
<application android:debuggable="true" android:label="Disposable clock host" android:theme="@android:style/Theme.Material.Light.NoActionBar">
<activity android:name=".HostActivity" android:exported="true" android:launchMode="singleTask"/>
</application></manifest>'''

class WidgetClockHost:
    def __init__(self): self.temporary=None
    def prepare(self):
        assert ui.adb('shell','getprop','ro.kernel.qemu').strip()=='1','CI emulator only'
        sdk=Path(os.environ['ANDROID_HOME']);tools=sdk/'build-tools/35.0.0';android=sdk/'platforms/android-35/android.jar'
        assert android.is_file() and tools.is_dir()
        self.temporary=tempfile.TemporaryDirectory(prefix='notels-clock-host-');root=Path(self.temporary.name)
        source=root/'HostActivity.java';source.write_text(JAVA);manifest=root/'AndroidManifest.xml';manifest.write_text(MANIFEST)
        classes=root/'classes';classes.mkdir();dex=root/'dex';dex.mkdir()
        subprocess.run(['javac','--release','8','-cp',str(android),'-d',str(classes),str(source)],check=True)
        subprocess.run([str(tools/'d8'),'--min-api','26','--lib',str(android),'--output',str(dex),
                        *map(str,classes.rglob('*.class'))],check=True)
        unsigned=root/'unsigned.apk'
        subprocess.run([str(tools/'aapt2'),'link','-I',str(android),'--manifest',str(manifest),'-o',str(unsigned)],check=True)
        with zipfile.ZipFile(unsigned,'a',compression=zipfile.ZIP_DEFLATED)as archive:archive.write(dex/'classes.dex','classes.dex')
        key=root/'fixture.p12';password='disposable-clock-host-only'
        # Separate disposable helper key; never reads or changes NoteLS signing material.
        subprocess.run(['keytool','-genkeypair','-noprompt','-storetype','PKCS12','-keystore',str(key),'-alias','fixture',
            '-storepass',password,'-keypass',password,'-keyalg','RSA','-keysize','2048','-validity','2','-dname','CN=Disposable CI clock host'],check=True,capture_output=True)
        aligned=root/'aligned.apk';apk=root/'helper.apk'
        subprocess.run([str(tools/'zipalign'),'-f','4',str(unsigned),str(aligned)],check=True)
        subprocess.run([str(tools/'apksigner'),'sign','--ks',str(key),'--ks-pass','pass:'+password,'--out',str(apk),str(aligned)],check=True)
        subprocess.run(['adb','uninstall',PACKAGE],capture_output=True)
        ui.adb('install',str(apk));ui.adb('shell','appwidget','grantbind','--package',PACKAGE)
    def close(self):
        subprocess.run(['adb','uninstall',PACKAGE],capture_output=True)
        if self.temporary:self.temporary.cleanup()

if __name__=='__main__':
    import argparse
    parser=argparse.ArgumentParser();parser.add_argument('--compile-only',action='store_true');args=parser.parse_args();assert args.compile_only
    android=Path(os.environ['ANDROID_HOME'])/'platforms/android-35/android.jar';assert android.is_file()
    with tempfile.TemporaryDirectory(prefix='clock-host-compile-') as folder:
        root=Path(folder);source=root/'HostActivity.java';source.write_text(JAVA)
        subprocess.run(['javac','--release','8','-cp',str(android),'-d',str(root/'classes'),str(source)],check=True)
        assert (root/'classes/com/notessync/clockhostprobe/HostActivity.class').is_file()
    print('Clock host Java compiled only; actual Android is a separate gate')
