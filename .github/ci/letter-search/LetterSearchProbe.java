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
import java.util.List;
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

    private static double millis(long started) {
        return (SystemClock.elapsedRealtimeNanos() - started) / 1e6;
    }

    private static boolean supported(char letter) {
        return (letter >= 'a' && letter <= 'z' && letter != 'i' && letter != 'k')
            || (letter >= 'A' && letter <= 'Z' && letter != 'I' && letter != 'K')
            || (letter >= 'а' && letter <= 'я') || (letter >= 'А' && letter <= 'Я')
            || letter == 'ё' || letter == 'Ё';
    }

    private static String glob(String value) {
        int bestStart = 0, bestLength = 0, start = 0;
        for (int end = 0; end < value.length(); end++) {
            if (!supported(value.charAt(end))) {
                start = end + 1;
            } else if (end + 1 - start > bestLength) {
                bestStart = start;
                bestLength = end + 1 - start;
            }
        }
        if (bestLength < 4) return null;
        StringBuilder pattern = new StringBuilder("*");
        for (int index = bestStart; index < bestStart + Math.min(bestLength, 24); index++) {
            char lower = Character.toLowerCase(value.charAt(index));
            pattern.append('[').append(lower).append(Character.toUpperCase(lower)).append(']');
        }
        return pattern.append('*').toString();
    }

    private static long remainingCaseMappings(SQLiteDatabase database) {
        String sql = "WITH RECURSIVE seq(c) AS (SELECT 1 UNION ALL SELECT c+1 FROM seq WHERE c<1114111) "
            + "SELECT COUNT(*) FROM seq WHERE c NOT BETWEEN 55296 AND 57343 "
            + "AND NOT ((c BETWEEN 65 AND 90 OR c BETWEEN 97 AND 122) AND c NOT IN (73,75,105,107) "
            + "OR c BETWEEN 1040 AND 1103 OR c IN (1025,1105)) "
            + "AND CAST(lower(char(c)) AS TEXT) GLOB '*[a-hjl-zа-яё]*'";
        return Long.parseLong(scalar(database, sql, null));
    }

    private static JSONObject compare(SQLiteDatabase database, String word) throws Exception {
        String pattern = "%" + word.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        String glob = glob(word);
        String guard = "(n.title GLOB ?3 OR n.content GLOB ?3 OR instr(n.title,char(0)) > 0 OR instr(n.content,char(0)) > 0)";
        String candidate = glob == null ? SCAN : "SELECT n.id FROM notes n WHERE n.protected=0 AND CASE WHEN " + guard
            + " THEN (" + MATCH + ") ELSE 0 END ORDER BY n.id";
        String[] directArgs = {word, pattern};
        String[] guardedArgs = glob == null ? directArgs : new String[]{word, pattern, glob};
        List<Long> direct = null;
        double[] scan = new double[3], guarded = new double[3];
        for (int trial = 0; trial < 3; trial++) {
            long start = SystemClock.elapsedRealtimeNanos();
            List<Long> optimized = null;
            if (trial % 2 == 1) {
                optimized = matches(database, candidate, guardedArgs);
                guarded[trial] = millis(start);
                start = SystemClock.elapsedRealtimeNanos();
            }
            direct = matches(database, SCAN, directArgs);
            scan[trial] = millis(start);
            if (trial % 2 == 0) {
                start = SystemClock.elapsedRealtimeNanos();
                optimized = matches(database, candidate, guardedArgs);
                guarded[trial] = millis(start);
            }
            if (!direct.equals(optimized)) throw new IllegalStateException("Divergent results for " + word);
        }
        if (direct.contains(10_702L)) throw new IllegalStateException("Protected fixture escaped selection");
        Arrays.sort(scan);
        Arrays.sort(guarded);
        return new JSONObject().put("matches", direct.size()).put("scan_ms", scan[1]).put("guarded_ms", guarded[1])
            .put("used_guard", glob != null);
    }

    public static void main(String[] args) throws Exception {
        if (Looper.myLooper() == null) Looper.prepareMainLooper();
        File path = new File(args[1]);
        if (path.exists()) throw new IllegalStateException("Disposable database already exists");
        try (SQLiteDatabase database = SQLiteDatabase.openOrCreateDatabase(path, null)) {
            seed(database, new File(args[0]));
            long unexpected = remainingCaseMappings(database);
            if (unexpected != 0) throw new IllegalStateException("Unexpected Unicode lowercase mappings: " + unexpected);
            JSONObject queries = new JSONObject();
            for (String term : new String[]{PLAIN, RUSSIAN, "Таблица помогает", "несуществующееслово", "KЭ", "notelsplainsearchcontrol"}) {
                JSONObject result = compare(database, term);
                queries.put(term, result);
                System.out.println(term + " " + result.optDouble("scan_ms") + " " + result.optDouble("guarded_ms"));
            }
            JSONObject proof = new JSONObject().put("api", Build.VERSION.SDK_INT).put("fingerprint", Build.FINGERPRINT)
                .put("sqlite", scalar(database, "SELECT sqlite_version()", null)).put("source_bytes", path.length())
                .put("unexpected_single_character_case_mappings", unexpected).put("queries", queries);
            System.out.println(proof.toString());
        } finally {
            if (path.exists() && !SQLiteDatabase.deleteDatabase(path)) throw new IllegalStateException("Disposable database cleanup failed");
        }
    }
}
