import java.nio.file.*;
import java.util.*;
import com.notessync.desktop.*;

void verify(Path root) throws Exception {
    var now = System.currentTimeMillis();
    var stopwatch = new EditorClocks(0, now, 0, null);
    var countdown = new EditorClocks(0, null, 60000, now + 60000);
    var notes = new LinkedHashMap<String, EditorClocks>();
    try (var store = new DesktopStore(root)) {
        var commands = new WorkspaceCommands(store);
        for (var clocks : List.of(stopwatch, countdown)) {
            var fields = new EditorFields(null, null, null, null, new AttachmentEdits(), null, null, null, clocks, null);
            var id = commands.saveNote(null, null, null, true, "", "", null, null, null, fields);
            notes.put(id, clocks);
        }
    }
    try (var store = new DesktopStore(root)) {
        for (var item : notes.entrySet()) {
            var note = store.getCurrent().getNotes().get(item.getKey());
            if (note == null || !note.isTask() || !note.getTitle().isEmpty() || !note.getContent().isEmpty() ||
                !item.getValue().equals(EditorClocks.Companion.of(note)))
                throw new IllegalStateException("The persisted blank task or its clock changed");
        }
    }
    System.out.println("PASS Windows 1.10.82 storage accepts and retains an empty task with a started stopwatch or countdown");
}
verify(Path.of(System.getenv("NOTELS_PROBE_DIR")));
/exit
