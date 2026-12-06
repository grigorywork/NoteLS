"""Foreground disposable caller for synthetic reserved-state Intent checks; GHA build ONLY."""
import os,subprocess,tempfile,zipfile
from pathlib import Path
import release_settings_gc_probe as ui
PACKAGE='com.notessync.auditquickcaller'
JAVA=r'''
package com.notessync.auditquickcaller;
import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.content.ComponentName;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
public final class CallerActivity extends Activity implements View.OnClickListener {
    private Button button;
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        String nonce=getIntent().getStringExtra("proof_nonce");
        if(nonce==null || !nonce.matches("[0-9a-f]{32}")) throw new IllegalArgumentException("Fresh synthetic nonce required");
        LinearLayout column=new LinearLayout(this); column.setOrientation(LinearLayout.VERTICAL);column.setPadding(32,64,32,32);
        TextView label=new TextView(this);label.setText("Audit caller uid "+android.os.Process.myUid()+" nonce "+nonce);column.addView(label);
        button=new Button(this);
        button.setText("share".equals(getIntent().getStringExtra("proof_mode")) ? "Share synthetic text" : "Launch synthetic QuickNote");
        button.setAllCaps(false);button.setOnClickListener(this);column.addView(button);
        setContentView(column);
    }
    @Override public void onClick(View view) {
        String mode=getIntent().getStringExtra("proof_mode");
        if("share".equals(mode)) {
            Intent text=new Intent(Intent.ACTION_SEND).setType("text/plain").setPackage("com.notessync.app")
                .putExtra(Intent.EXTRA_TEXT,"Synthetic text shared into NoteLS")
                .putExtra(Intent.EXTRA_SUBJECT,"NoteLS share indicator");
            Intent chooser=Intent.createChooser(text,null);
            // Keep the system chooser visible when NoteLS is the only fixture target.
            chooser.putExtra("android.intent.extra.AUTO_LAUNCH_SINGLE_CHOICE",false);
            startActivity(chooser);
            return;
        }
        if(!"empty".equals(mode) && !"public".equals(mode) && !"protected".equals(mode)) throw new IllegalArgumentException("Fixture mode only");
        long day=getIntent().getLongExtra("proof_day",Long.MIN_VALUE);
        if(day < -25567 || day > 47846) throw new IllegalArgumentException("Bounded fixture day only");
        Intent target=new Intent().setComponent(new ComponentName("com.notessync.app","com.notessync.app.widget.QuickNoteActivity"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("dayKey",day).putExtra("quickAdd",false)
            .putExtra("auditCallerNonce",getIntent().getStringExtra("proof_nonce"));
        if(!"empty".equals(mode)) {
            String identity=getIntent().getStringExtra("proof_identity");
            if(identity==null || !identity.matches("quick-intent-(public|protected)-(28|35)")) throw new IllegalArgumentException("Synthetic fixture identities only");
            target.putExtra("quickIdentity",identity).putExtra("quickText","RESERVED_INTENT_TEXT");
        }
        button.setEnabled(false);
        startActivity(target);
    }
}
'''
MANIFEST=f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{PACKAGE}">
<uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35" />
<application android:label="Disposable synthetic caller" android:theme="@android:style/Theme.Material.Light.NoActionBar">
<activity android:name=".CallerActivity" android:exported="true" /></application></manifest>'''
class CallerFixture:
    def __init__(self):self.temporary=None
    def compile(self):
        sdk=Path(os.environ['ANDROID_HOME']);tools=sdk/'build-tools'/'35.0.0';android=sdk/'platforms'/'android-35'/'android.jar'
        assert tools.is_dir() and android.is_file()
        self.temporary=tempfile.TemporaryDirectory(prefix='notels-synthetic-caller-');root=Path(self.temporary.name)
        source=root/'CallerActivity.java';source.write_text(JAVA);classes=root/'classes';classes.mkdir()
        subprocess.run(['javac','--release','8','-cp',str(android),'-d',str(classes),str(source)],check=True)
        return root,tools,android,classes
    def prepare(self):
        assert ui.adb('shell','getprop','ro.kernel.qemu').strip()=='1','Disposable emulator only'
        root,tools,android,classes=self.compile();dex=root/'dex';dex.mkdir()
        subprocess.run([str(tools/'d8'),'--min-api','26','--lib',str(android),'--output',str(dex),*[str(p) for p in classes.rglob('*.class')]],check=True)
        manifest=root/'AndroidManifest.xml';manifest.write_text(MANIFEST);unsigned=root/'unsigned.apk'
        subprocess.run([str(tools/'aapt2'),'link','-I',str(android),'--manifest',str(manifest),'-o',str(unsigned)],check=True)
        with zipfile.ZipFile(unsigned,'a',compression=zipfile.ZIP_DEFLATED) as z:z.write(dex/'classes.dex','classes.dex')
        key=root/'fixture.p12';password='temporary-synthetic-caller'
        subprocess.run(['keytool','-genkeypair','-noprompt','-storetype','PKCS12','-keystore',str(key),'-alias','fixture','-storepass',password,'-keypass',password,'-keyalg','RSA','-keysize','2048','-validity','1','-dname','CN=Disposable Audit Caller'],check=True)
        aligned=root/'aligned.apk';apk=root/'caller.apk'
        subprocess.run([str(tools/'zipalign'),'-f','4',str(unsigned),str(aligned)],check=True)
        subprocess.run([str(tools/'apksigner'),'sign','--ks',str(key),'--ks-pass','pass:'+password,'--key-pass','pass:'+password,'--out',str(apk),str(aligned)],check=True)
        old=subprocess.run(['adb','shell','pm','path',PACKAGE],capture_output=True,text=True,timeout=15)
        if old.stdout.strip().startswith('package:'):assert 'Success' in ui.adb('uninstall',PACKAGE)
        ui.adb('install','-r',apk)
if __name__=='__main__':
    import argparse
    p=argparse.ArgumentParser();p.add_argument('--compile-only',action='store_true');a=p.parse_args();assert a.compile_only
    f=CallerFixture();f.compile();print('Disposable caller Java35 compiled; NO actual Android execution or NoteLS build/signature change')
