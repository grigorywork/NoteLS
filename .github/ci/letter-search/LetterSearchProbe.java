import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.GZIPInputStream;

public final class LetterSearchProbe {
    private static final String PLAIN = "NotelsPlainSearchControl";
    private static final String RUSSIAN = "Тестуникальность";
    private static final String TITLE = "instr(lower(n.title),lower(?1)) > 0";
    private static final String BODY = "instr(lower(n.content),lower(?1)) > 0";
    private static final String ASCII = "lower('ÉЁΣİK') = 'ÉЁΣİK' AND 'A' LIKE 'a' AND 'Ё' NOT LIKE 'ё'";
    private static final String MATCH = "n.protected = 0 AND ((" + ASCII
        + " AND (n.title LIKE ?2 ESCAPE '\\' OR n.content LIKE ?2 ESCAPE '\\'"
        + " OR (instr(n.title,char(0)) > 0 AND " + TITLE + ") OR (instr(n.content,char(0)) > 0 AND " + BODY + ")))"
        + " OR (NOT (" + ASCII + ") AND (" + TITLE + " OR " + BODY + ")))";
    private static final String SCAN = "SELECT n.id FROM notes n WHERE " + MATCH + " ORDER BY n.id";
    private static final String INDEX = "SELECT n.id FROM grams JOIN notes n ON n.id = grams.docid "
        + "WHERE grams MATCH ?3 AND " + MATCH + " ORDER BY n.id";
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private static String readText(DataInputStream input) throws Exception {
        int size = input.readInt();
        if (size < 0 || size > 200_000) throw new IllegalStateException("Invalid fixture size " + size);
        byte[] text = new byte[size];
        input.readFully(text);
        return new String(text, StandardCharsets.UTF_8);
    }

    private static void seed(SQLiteDatabase database, File input) throws Exception {
        database.execSQL("CREATE TABLE notes(id INTEGER PRIMARY KEY, title TEXT, content TEXT, protected INTEGER)");
        database.beginTransaction();
        try (DataInputStream rows = new DataInputStream(new BufferedInputStream(new GZIPInputStream(new FileInputStream(input))))) {
            int count = rows.readInt();
            if (count != 10_703) throw new IllegalStateException("Unexpected number of fixture rows " + count);
            for (int id = 1; id <= count; id++) {
                String title = readText(rows);
                String body = readText(rows);
                boolean locked = rows.readBoolean();
                database.execSQL("INSERT INTO notes VALUES(?,?,?,?)", new Object[]{id, title, body, locked ? 1 : 0});
            }
            if (rows.read() != -1) throw new IllegalStateException("Trailing fixture data");
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
    }

    private static void addGrams(String text, Set<String> grams) {
        if (text.isEmpty()) return;
        int last = text.offsetByCodePoints(0, 1);
        if (last == text.length()) return;
        last = text.offsetByCodePoints(last, 1);
        for (int first = 0; last < text.length(); first = text.offsetByCodePoints(first, 1)) {
            last = text.offsetByCodePoints(last, 1);
            grams.add(text.substring(first, last));
        }
    }

    private static String encode(Set<String> grams) {
        StringBuilder values = new StringBuilder();
        for (String gram : new TreeSet<>(grams)) {
            if (values.length() != 0) values.append(' ');
            values.append('x');
            for (byte raw : gram.getBytes(StandardCharsets.UTF_8)) {
                int value = Byte.toUnsignedInt(raw);
                values.append(HEX[value >>> 4]).append(HEX[value & 15]);
            }
        }
        return values.toString();
    }

    private static String text(Cursor cursor, int index) {
        return new String(cursor.getBlob(index), StandardCharsets.UTF_8);
    }

    private static double millis(long started) {
        return (SystemClock.elapsedRealtimeNanos() - started) / 1e6;
    }

    private static void build(SQLiteDatabase database) {
        database.execSQL("CREATE VIRTUAL TABLE grams USING fts4(body, content='', tokenize=simple)");
        database.beginTransaction();
        try (Cursor read = database.rawQuery("SELECT id, CAST(lower(title) AS BLOB), "
                + "CAST(lower(content) AS BLOB) FROM notes", null)) {
            while (read.moveToNext()) {
                Set<String> grams = new HashSet<>();
                addGrams(text(read, 1), grams);
                addGrams(text(read, 2), grams);
                database.execSQL("INSERT INTO grams(docid,body) VALUES(?,?)", new Object[]{read.getLong(0), encode(grams)});
            }
            database.execSQL("INSERT INTO grams(grams) VALUES ('optimize')");
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
    }

    private static List<Long> matches(SQLiteDatabase database, String sql, String[] arguments) {
        List<Long> rows = new ArrayList<>();
        try (Cursor data = database.rawQuery(sql, arguments)) {
            while (data.moveToNext()) rows.add(data.getLong(0));
        }
        return rows;
    }

    private static String scalar(SQLiteDatabase database, String sql, String[] arguments) {
        try (Cursor data = database.rawQuery(sql, arguments)) {
            if (!data.moveToFirst()) throw new IllegalStateException("Missing scalar result");
            return data.getString(0);
        }
    }

    private static JSONObject compare(SQLiteDatabase database, String word) throws Exception {
        Set<String> grams = new HashSet<>();
        try (Cursor data = database.rawQuery("SELECT CAST(lower(?) AS BLOB)", new String[]{word})) {
            if (!data.moveToFirst()) throw new IllegalStateException("Missing normalized query");
            addGrams(text(data, 0), grams);
        }
        String indexedSql = grams.isEmpty() ? SCAN : INDEX;
        String pattern = "%" + word.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        String[] directArgs = {word, pattern};
        String[] indexedArgs = grams.isEmpty() ? directArgs : new String[]{word, pattern, encode(grams)};
        List<Long> direct = null;
        double[] scan = new double[3], index = new double[3];
        for (int trial = 0; trial < 3; trial++) {
            long start = SystemClock.elapsedRealtimeNanos();
            direct = matches(database, SCAN, directArgs);
            scan[trial] = millis(start);
            start = SystemClock.elapsedRealtimeNanos();
            List<Long> candidates = matches(database, indexedSql, indexedArgs);
            index[trial] = millis(start);
            if (!direct.equals(candidates)) throw new IllegalStateException("Divergent results for " + word);
        }
        if (direct.contains(10_702L)) throw new IllegalStateException("Protected fixture escaped selection");
        Arrays.sort(scan);
        Arrays.sort(index);
        return new JSONObject().put("matches", direct.size()).put("scan_ms", scan[1]).put("index_ms", index[1])
            .put("used_index", !grams.isEmpty());
    }

    public static void main(String[] args) throws Exception {
        if (Looper.myLooper() == null) Looper.prepareMainLooper();
        File path = new File(args[1]);
        if (path.exists()) throw new IllegalStateException("Disposable database already exists");
        try (SQLiteDatabase database = SQLiteDatabase.openOrCreateDatabase(path, null)) {
            seed(database, new File(args[0]));
            long original = path.length();
            long start = SystemClock.elapsedRealtimeNanos();
            build(database);
            double indexTime = millis(start);
            long indexBytes = path.length() - original;
            JSONObject queries = new JSONObject();
            for (String term : new String[]{PLAIN, RUSSIAN, "Таблица помогает", "несуществующееслово", "KЭ", "ÉЁΣİK"}) {
                queries.put(term, compare(database, term));
            }
            JSONObject proof = new JSONObject().put("api", Build.VERSION.SDK_INT).put("fingerprint", Build.FINGERPRINT)
                .put("sqlite", scalar(database, "SELECT sqlite_version()", null)).put("original_bytes", original)
                .put("index_bytes", indexBytes).put("index_ms", indexTime).put("queries", queries);
            System.out.println(proof.toString());
        } finally {
            if (path.exists() && !SQLiteDatabase.deleteDatabase(path)) {
                throw new IllegalStateException("Disposable database cleanup failed");
            }
        }
    }
}
