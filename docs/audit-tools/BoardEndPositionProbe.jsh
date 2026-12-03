import java.nio.file.*;
import java.util.*;
import com.notessync.desktop.*;
import com.notessync.app.notes.board.*;
import com.notessync.app.sync.core.ApplyStats;
import com.notessync.app.sync.protocol.*;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import org.json.*;

void check(boolean condition, String detail) {
    if (!condition) throw new IllegalStateException(detail);
}

ObjectBoard board(DesktopStore store, String id) {
    return ((BoardPayload.Editable) DesktopWorkspaceKt.decodedBoard(store.getCurrent(), id, null)).getBoard();
}

String loadBoard(DesktopStore store, long last) throws Exception {
    var id = UUID.randomUUID().toString();
    var columnId = UUID.randomUUID().toString();
    var revision = new JSONObject().put("counter", 1).put("replicaId", UUID.randomUUID().toString());
    var column = new JSONObject().put("id", columnId).put("name", "Existing").put("position", last).put("revision", revision);
    var columns = new JSONObject().put(columnId, column);
    var board = new JSONObject().put("columns", columns);
    var payload = new JSONObject().put("version", 1).put("board", board).toString();
    var sent = new NotebookDto(id, "Imported board", false, 1, false, null, null, null, payload);
    var message = new SyncMessage.Changes(new ChangeSet(List.of(sent), List.of(), null));
    var packet = SyncMessage.Companion.encode(message);
    var received = (SyncMessage.Changes) SyncMessage.Companion.decode(packet);
    var peer = new DesktopSyncSource(store);
    ApplyStats result = BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, continuation) -> peer.applyChanges(received.getSet(), continuation));
    check(result.getAppliedNotebooks() == 1, "Import did not accept the requested notebook");
    check(board(store, id).visibleColumns().getFirst().getPosition() == last, "Imported position changed");
    return id;
}

boolean rejected(WorkspaceCommands commands, String book) {
    try {
        commands.addColumn(book, null, "Next", null);
        return false;
    } catch (IllegalStateException expected) {
        return true;
    }
}

void probe(Path root) throws Exception {
    String imported;
    String control;
    try (var store = new DesktopStore(root)) {
        imported = loadBoard(store, Long.MAX_VALUE);
        control = loadBoard(store, Long.MAX_VALUE - 1);
    }
    try (var store = new DesktopStore(root)) {
        var commands = new WorkspaceCommands(store);
        var before = board(store, imported);
        check(rejected(commands, imported), "Import at the supported maximum did not reproduce the add failure");
        check(board(store, imported).equals(before), "Failed add altered the board");
        commands.addColumn(control, null, "Last accepted", null);
        var nearBoundary = board(store, control);
        check(nearBoundary.visibleColumns().size() == 2, "Control add failed before the maximum");
        check(nearBoundary.visibleColumns().getLast().getPosition() == Long.MAX_VALUE, "Control did not reach the valid boundary");
        check(rejected(commands, control), "A board reaching the valid maximum remained addable");
        check(board(store, control).equals(nearBoundary), "Second failed add altered the board");
    }
    System.out.println("REPRODUCED valid Windows wire import and reopen with maximum column position block Add column; position one lower allows exactly one addition; failed adds preserve the board");
}
probe(Path.of(System.getenv("NOTELS_PROBE_DIR")));
/exit
