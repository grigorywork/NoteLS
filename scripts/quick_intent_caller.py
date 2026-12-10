"""Foreground disposable caller for synthetic reserved-state Intent checks; GHA build ONLY."""
import os,subprocess,tempfile,zipfile
from pathlib import Path
import release_settings_gc_probe as ui
PACKAGE='com.notessync.auditquickcaller'
JAVA=r'''
package com.notessync.auditquickcaller;
import android.app.Activity;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.content.ClipData;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.content.ComponentName;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;

public final class CallerActivity extends Activity implements View.OnClickListener {
    private static final String AUTHORITY = "com.notessync.auditquickcaller.syntheticfiles";
    private static final String PDF = "synthetic-plan.pdf";
    private static final String IMAGE = "synthetic-photo.png";
    private static final String AUDIO = "synthetic-tone.wav";
    private static final String BELOW = "synthetic-99999999.bin";
    private static final String EXACT = "synthetic-100000000.bin";
    private Button button;
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        String nonce=getIntent().getStringExtra("proof_nonce");
        if(nonce==null || !nonce.matches("[0-9a-f]{32}")) throw new IllegalArgumentException("Fresh synthetic nonce required");
        LinearLayout column=new LinearLayout(this); column.setOrientation(LinearLayout.VERTICAL);column.setPadding(32,64,32,32);
        TextView label=new TextView(this);label.setText("Audit caller uid "+android.os.Process.myUid()+" nonce "+nonce);column.addView(label);
        button=new Button(this);
        String mode = getIntent().getStringExtra("proof_mode");
        button.setText("share".equals(mode) ? "Share synthetic text" : mode != null && mode.startsWith("share-files-")
            ? "Share synthetic files" : "Launch synthetic QuickNote");
        button.setAllCaps(false);button.setOnClickListener(this);column.addView(button);
        setContentView(column);
    }
    @Override public void onClick(View view) {
        String mode=getIntent().getStringExtra("proof_mode");
        if("share".equals(mode)) {
            Intent text=new Intent(Intent.ACTION_SEND).setType("text/plain").setPackage("com.notessync.app")
                .putExtra(Intent.EXTRA_TEXT,"Synthetic text shared into NoteLS")
                .putExtra(Intent.EXTRA_SUBJECT,"NoteLS share indicator");
            showChooser(text);
            return;
        }
        if ("share-files-mixed".equals(mode) || "share-files-below".equals(mode) || "share-files-exact".equals(mode)) {
            showChooser(fileShare(mode));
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

    private void showChooser(Intent target) {
        Intent chooser=Intent.createChooser(target,null);
        // Keep the system chooser visible when NoteLS is the only fixture target.
        chooser.putExtra("android.intent.extra.AUTO_LAUNCH_SINGLE_CHOICE",false);
        startActivity(chooser);
    }

    private Intent fileShare(String mode) {
        ArrayList<Uri> files = new ArrayList<>();
        boolean mixed = "share-files-mixed".equals(mode);
        if (mixed) {
            files.add(fileUri(PDF));
            files.add(fileUri(IMAGE));
            files.add(fileUri(AUDIO));
        } else files.add(fileUri("share-files-below".equals(mode) ? BELOW : EXACT));
        Intent send = new Intent(mixed ? Intent.ACTION_SEND_MULTIPLE : Intent.ACTION_SEND)
            .setPackage("com.notessync.app").setType(mixed ? "*/*" : "application/octet-stream")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        ClipData clip = ClipData.newRawUri("Synthetic fixture attachment", files.get(0));
        for (int i = 1; i < files.size(); i++) clip.addItem(new ClipData.Item(files.get(i)));
        send.setClipData(clip);
        if (mixed) send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, files)
            .putExtra(Intent.EXTRA_SUBJECT, "Synthetic mixed share")
            .putExtra(Intent.EXTRA_TEXT, "Synthetic attachments from separate UID");
        else send.putExtra(Intent.EXTRA_STREAM, files.get(0));
        return send;
    }

    private static Uri fileUri(String name) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(name).build();
    }

    public static final class SyntheticFiles extends ContentProvider {
        @Override public boolean onCreate() { return true; }

        @Override public String getType(Uri uri) {
            String name = checkedName(uri);
            if (PDF.equals(name)) return "application/pdf";
            if (IMAGE.equals(name)) return "image/png";
            if (AUDIO.equals(name)) return "audio/wav";
            return "application/octet-stream";
        }

        @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
            String name = checkedName(uri);
            String[] columns = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            MatrixCursor cursor = new MatrixCursor(columns);
            Object[] row = new Object[columns.length];
            for (int i = 0; i < columns.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) row[i] = name;
            }
            cursor.addRow(row);
            return cursor;
        }

        @Override public synchronized ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            if (!"r".equals(mode)) throw new FileNotFoundException("Read-only disposable fixture");
            String name = checkedName(uri);
            File dir = new File(getContext().getCacheDir(), "syntheticfiles");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new FileNotFoundException("Fixture directory unavailable");
            File file = new File(dir, name);
            try {
                if (!file.isFile()) createFixture(file, name);
                return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
            } catch (IOException error) {
                FileNotFoundException failure = new FileNotFoundException("Cannot open synthetic fixture");
                failure.initCause(error);
                throw failure;
            }
        }

        @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
        @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
        @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }

        private static String checkedName(Uri uri) {
            String name = uri.getLastPathSegment();
            if (uri.getPathSegments().size() == 1 && (PDF.equals(name) || IMAGE.equals(name) || AUDIO.equals(name)
                    || BELOW.equals(name) || EXACT.equals(name))) return name;
            throw new IllegalArgumentException("Only synthetic fixtures are permitted");
        }

        private static void createFixture(File file, String name) throws IOException {
            if (BELOW.equals(name) || EXACT.equals(name)) {
                try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
                    long size = BELOW.equals(name) ? 99999999L : 100000000L;
                    output.setLength(size);
                    output.seek(size - 1);
                    output.write(37);
                }
                return;
            }
            try (FileOutputStream output = new FileOutputStream(file)) {
                if (PDF.equals(name)) output.write(pdf());
                else if (AUDIO.equals(name)) output.write(wave());
                else {
                    Bitmap bitmap = Bitmap.createBitmap(72, 48, Bitmap.Config.ARGB_8888);
                    bitmap.eraseColor(0xff346b87);
                    try {
                        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new IOException("PNG encoding failed");
                    } finally { bitmap.recycle(); }
                }
            }
        }

        private static byte[] pdf() throws IOException {
            String content = "BT /F1 14 Tf 32 64 Td (Synthetic NoteLS PDF) Tj ET\n";
            String[] objects = {
                "<< /Type /Catalog /Pages 2 0 R >>",
                "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 270 120] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>",
                "<< /Length " + content.length() + " >>\nstream\n" + content + "endstream",
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"
            };
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ascii(output, "%PDF-1.4\n");
            int[] offsets = new int[objects.length];
            for (int i = 0; i < objects.length; i++) {
                offsets[i] = output.size();
                ascii(output, (i + 1) + " 0 obj\n" + objects[i] + "\nendobj\n");
            }
            int xref = output.size();
            ascii(output, "xref\n0 6\n0000000000 65535 f \n");
            for (int offset : offsets) ascii(output, String.format(Locale.ROOT, "%010d 00000 n \n", offset));
            ascii(output, "trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
            return output.toByteArray();
        }

        private static void ascii(ByteArrayOutputStream output, String text) throws IOException {
            output.write(text.getBytes(StandardCharsets.US_ASCII));
        }

        private static byte[] wave() {
            int rate = 16000, samples = 3 * rate;
            ByteBuffer data = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN);
            data.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + samples * 2);
            data.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1);
            data.putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
            data.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(samples * 2);
            for (int i = 0; i < samples; i++) data.putShort((short) (1200 * Math.sin(i * 2 * Math.PI * 440 / rate)));
            return data.array();
        }
    }
}
'''
MANIFEST=f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{PACKAGE}">
<uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35" />
<application android:label="Disposable synthetic caller" android:theme="@android:style/Theme.Material.Light.NoActionBar">
<activity android:name=".CallerActivity" android:exported="true" />
<provider android:name=".CallerActivity$SyntheticFiles" android:authorities="{PACKAGE}.syntheticfiles"
    android:exported="false" android:grantUriPermissions="true" />
</application></manifest>'''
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
