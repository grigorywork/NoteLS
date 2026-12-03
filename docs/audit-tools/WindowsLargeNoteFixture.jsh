import java.nio.file.*;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import org.json.*;
import com.notessync.desktop.*;
import com.notessync.app.sync.core.ApplyStats;
import com.notessync.app.sync.protocol.*;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;

JSONObject note(String title, int size, long stamp) {
    String line = "x".repeat(79) + "\n";
    String body = line.repeat(size / line.length()) + "tailproof";
    return new JSONObject().put("syncId", UUID.randomUUID().toString()).put("title", title).put("content", body)
        .put("favorite", false).put("deleted", false).put("createdAt", stamp).put("updatedAt", stamp);
}

void createFixture(Path directory) throws Exception {
    var notes = new JSONArray();
    notes.put(note("Long fixture", 200_080, System.currentTimeMillis()));
    notes.put(note("Short control", 8_000, System.currentTimeMillis() - 10_000));
    var packet = new JSONObject().put("type", "changes").put("set", new JSONObject().put("notes", notes));
    var decoded = (SyncMessage.Changes) SyncMessage.Companion.decode(packet.toString().getBytes(StandardCharsets.UTF_8));
    try (var store = new DesktopStore(directory)) {
        var source = new DesktopSyncSource(store);
        ApplyStats stats = BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, continuation) -> source.applyChanges(decoded.getSet(), continuation));
        if (stats.getAppliedNotes() != 2) throw new IllegalStateException("Expected two imported rows");
    }
    try (var store = new DesktopStore(directory)) {
        for (var entry : store.getCurrent().getNotes().values()) {
            if (!entry.getContent().endsWith("tailproof")) throw new IllegalStateException("Missing marker after reopening");
            System.out.printf("IMPORTED %s length=%d suffix=%s%n", entry.getTitle(), entry.getContent().length(),
                entry.getContent().substring(entry.getContent().length() - 9));
        }
    }
}

createFixture(Path.of("visual/large-note/NoteLS"));
/exit
