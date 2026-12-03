import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;
import com.notessync.desktop.*;
import com.notessync.app.sync.core.ApplyStats;
import com.notessync.app.sync.protocol.*;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import org.json.*;

void check(boolean condition, String detail) {
    if (!condition) throw new IllegalStateException(detail);
}

void exercise(Path path) throws Exception {
    var day = LocalDate.of(2026, 12, 5).toEpochDay();
    var id = UUID.randomUUID().toString();
    var entry = new JSONObject().put("syncId", id).put("title", "Saturday copy")
        .put("content", "Public synthetic fixture").put("favorite", false).put("deleted", false)
        .put("createdAt", 1000).put("updatedAt", 1001).put("dayKey", day).put("isTask", true)
        .put("calendarTime", new JSONObject().put("minute", 615));
    var message = new JSONObject().put("type", "changes").put("set",
        new JSONObject().put("notes", new JSONArray().put(entry)));
    var decoded = (SyncMessage.Changes) SyncMessage.Companion.decode(message.toString().getBytes(StandardCharsets.UTF_8));
    try (var legacy = new DesktopStore(path)) {
        var peer = new DesktopSyncSource(legacy);
        ApplyStats result = BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, continuation) ->
            peer.applyChanges(decoded.getSet(), continuation));
        check(result.getAppliedNotes() == 1, "The legacy peer did not import the timed note");
    }
    try (var legacy = new DesktopStore(path)) {
        var peer = new DesktopSyncSource(legacy);
        ChangeSet snapshot = BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, continuation) ->
            peer.getChangesSince(0, continuation));
        var sent = snapshot.getNotes().getFirst();
        check(sent.getSyncId().equals(id) && sent.getDayKey() == day && sent.isTask(), "The older version did not retain the scheduled date and task type");
        var expected = new JSONObject(new String(
            SyncMessage.Companion.encode(new SyncMessage.Changes(snapshot)), StandardCharsets.UTF_8));
        var note = expected.getJSONObject("set").getJSONArray("notes").getJSONObject(0);
        check(!note.has("calendarTime"), "The legacy peer unexpectedly emitted a field it does not implement");
        check(note.getLong("dayKey") == day, "The return packet lost the scheduled date");
    }
    System.out.println("PASS Windows 1.10.82 imports a new timed task and returns its calendar date after reopen");
}

exercise(Path.of(System.getenv("NOTELS_PROBE_DIR")));
/exit
