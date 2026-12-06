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
    private static final String INDEX = "SELECT n.id FROM grams JOIN notes n ON n.id = grams.docid "
        + "WHERE grams MATCH ?3 AND " + MATCH + " ORDER BY n.id";
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final long CODE_POINT_MASK = (1L << 21) - 1;
    private static final int INDEX_BATCH_SIZE = 12;

    private static final class Grams {
        private long[] table = new long[2048];
        private int size;

        private static int findSlot(long[] keys, long key) {
            long hash = (key ^ (key >>> 33)) * 0xff51afd7ed558ccdL;
            hash ^= hash >>> 33;
            int mask = keys.length - 1;
            int slot = (int) hash & mask;
            while (keys[slot] != 0 && keys[slot] != key) slot = (slot + 1) & mask;
            return slot;
        }

        private void add(long gram) {
            long key = gram + 1;
            int slot = findSlot(table, key);
            if (table[slot] == key) return;
            if (size >= table.length / 2) {
                long[] grown = new long[table.length * 2];
                for (long existing : table) {
                    if (existing != 0) grown[findSlot(grown, existing)] = existing;
                }
                table = grown;
                slot = findSlot(table, key);
            }
            table[slot] = key;
            size++;
        }

        private void clear() {
            Arrays.fill(table, 0);
            size = 0;
        }

        private long[] sortedValues() {
            long[] result = new long[size];
            int index = 0;
            for (long key : table) {
                if (key != 0) result[index++] = key - 1;
            }
            Arrays.sort(result);
            return result;
        }
    }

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

    private static void addGrams(String text, Grams grams) {
        if (text.isEmpty()) return;
        int first = text.codePointAt(0);
        int offset = Character.charCount(first);
        if (offset >= text.length()) return;
        int second = text.codePointAt(offset);
        offset += Character.charCount(second);
        while (offset < text.length()) {
            int third = text.codePointAt(offset);
            grams.add(((long) first << 42) | ((long) second << 21) | third);
            first = second;
            second = third;
            offset += Character.charCount(third);
        }
    }

    private static void appendByte(StringBuilder output, int value) {
        output.append(HEX[value >>> 4]).append(HEX[value & 15]);
    }

    private static void appendUtf8Hex(StringBuilder output, int cp) {
        if (cp <= 0x7f) {
            appendByte(output, cp);
        } else if (cp <= 0x7ff) {
            appendByte(output, 0xc0 | (cp >>> 6));
            appendByte(output, 0x80 | (cp & 0x3f));
        } else if (cp <= 0xffff) {
            appendByte(output, 0xe0 | (cp >>> 12));
            appendByte(output, 0x80 | ((cp >>> 6) & 0x3f));
            appendByte(output, 0x80 | (cp & 0x3f));
        } else {
            appendByte(output, 0xf0 | (cp >>> 18));
            appendByte(output, 0x80 | ((cp >>> 12) & 0x3f));
            appendByte(output, 0x80 | ((cp >>> 6) & 0x3f));
            appendByte(output, 0x80 | (cp & 0x3f));
        }
    }

    private static String encode(Grams grams) {
        StringBuilder values = new StringBuilder(grams.size * 12);
        for (long gram : grams.sortedValues()) {
            if (values.length() != 0) values.append(' ');
            values.append('x');
            appendUtf8Hex(values, (int) (gram >>> 42));
            appendUtf8Hex(values, (int) ((gram >>> 21) & CODE_POINT_MASK));
            appendUtf8Hex(values, (int) (gram & CODE_POINT_MASK));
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
        try {
            Grams grams = new Grams();
            long last = 0;
            int indexed = 0;
            while (true) {
                int visited = 0;
                // Small keyset pages avoid re-running LOWER for earlier rows on each CursorWindow refill.
                try (Cursor read = database.rawQuery("SELECT id, CAST(lower(title) AS BLOB), CAST(lower(content) AS BLOB) "
                        + "FROM notes WHERE id > ? ORDER BY id LIMIT " + INDEX_BATCH_SIZE, new String[]{Long.toString(last)})) {
                    while (read.moveToNext()) {
                        last = read.getLong(0);
                        grams.clear();
                        addGrams(text(read, 1), grams);
                        addGrams(text(read, 2), grams);
                        database.execSQL("INSERT INTO grams(docid,body) VALUES(?,?)", new Object[]{last, encode(grams)});
                        visited++;
                    }
                }
                indexed += visited;
                if (visited < INDEX_BATCH_SIZE) break;
            }
            if (indexed != 10_703) throw new IllegalStateException("Index rows " + indexed);
            System.out.println("Indexed " + indexed + " synthetic rows before optimize");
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
        Grams grams = new Grams();
        try (Cursor data = database.rawQuery("SELECT CAST(lower(?) AS BLOB)", new String[]{word})) {
            if (!data.moveToFirst()) throw new IllegalStateException("Missing normalized query");
            addGrams(text(data, 0), grams);
        }
        boolean usedIndex = grams.size != 0;
        String indexedSql = usedIndex ? INDEX : SCAN;
        String pattern = "%" + word.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        String[] directArgs = {word, pattern};
        String[] indexedArgs = usedIndex ? new String[]{word, pattern, encode(grams)} : directArgs;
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
            .put("used_index", usedIndex);
    }

    public static void main(String[] args) throws Exception {
        if (Looper.myLooper() == null) Looper.prepareMainLooper();
        File path = new File(args[1]);
        if (path.exists()) throw new IllegalStateException("Disposable database already exists");
        try (SQLiteDatabase database = SQLiteDatabase.openOrCreateDatabase(path, null)) {
            long seedStart = SystemClock.elapsedRealtimeNanos();
            seed(database, new File(args[0]));
            double seedTime = millis(seedStart);
            System.out.println("Created synthetic database in " + seedTime + " ms");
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
                .put("sqlite", scalar(database, "SELECT sqlite_version()", null)).put("original_bytes", original).put("seed_ms", seedTime)
                .put("index_bytes", indexBytes).put("index_ms", indexTime).put("queries", queries);
            System.out.println(proof.toString());
        } finally {
            if (path.exists() && !SQLiteDatabase.deleteDatabase(path)) {
                throw new IllegalStateException("Disposable database cleanup failed");
            }
        }
    }
}
