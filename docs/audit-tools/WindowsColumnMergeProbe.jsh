import java.nio.file.*;
import com.notessync.desktop.*;
import com.notessync.app.notes.board.*;
import com.notessync.app.sync.core.ApplyStats;
import com.notessync.app.sync.protocol.*;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;

ObjectBoard board(DesktopStore store, String id) {
    return ((BoardPayload.Editable) DesktopWorkspaceKt.decodedBoard(store.getCurrent(), id, null)).getBoard();
}

ChangeSet wireSnapshot(DesktopStore store) throws Exception {
    var source = new DesktopSyncSource(store);
    ChangeSet changes = BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, continuation) -> source.getChangesSince(0, continuation));
    var packet = SyncMessage.Companion.encode(new SyncMessage.Changes(changes));
    return ((SyncMessage.Changes) SyncMessage.Companion.decode(packet)).getSet();
}

void importSnapshot(DesktopStore store, ChangeSet changes) throws Exception {
    var source = new DesktopSyncSource(store);
    ApplyStats stats = BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, continuation) -> source.applyChanges(changes, continuation));
    if (stats.getAppliedNotebooks() != 1 && stats.getAppliedNotebooks() != 0)
        throw new IllegalStateException("Unexpected sync stats " + stats);
}

void runAudit(Path work) throws Exception {
    String writtenNotebook;
    Path archive = work.resolve("board.notels-win");
    char[] password = "Synthetic board-only fixture".toCharArray();
    try (var windows = new DesktopStore(work.resolve("windows"));
         var peer = new DesktopStore(work.resolve("peer"))) {
        var local = new WorkspaceCommands(windows);
        var other = new WorkspaceCommands(peer);
        String id = local.createNotebook("Work");
        local.addColumn(id, null, "First", null);
        local.addColumn(id, null, "Second", null);
        local.addColumn(id, null, "Third", null);
        var start = board(windows, id);
        new DesktopBackup(windows).save(archive, password, false);
        new DesktopBackup(peer).restore(archive, password);
        if (!board(peer, id).equals(start) || windows.getCurrent().getDeviceId().equals(peer.getCurrent().getDeviceId()))
            throw new IllegalStateException("Independent peer control failed");
        var first = start.visibleColumns().get(0);
        var third = start.visibleColumns().get(2);
        other.editColumn(id, null, third, "Renamed offline", BoardColumnRole.SIGNED);
        var remote = board(peer, id);
        local.orderColumn(id, null, first, 1);
        var intermediate = board(windows, id);
        if (!intermediate.visibleColumns().stream().map(BoardColumn::getName).toList().equals(java.util.List.of("Second", "First", "Third")))
            throw new IllegalStateException("Local move control failed");
        local.orderColumn(id, null, intermediate.getColumns().get(first.getId()), -1);
        var reordered = board(windows, id);
        var forward = reordered.merge(remote);
        var reverse = remote.merge(reordered);
        if (!forward.equals(reverse)) throw new IllegalStateException("Merge order control failed");
        var mergedThird = forward.getColumns().get(third.getId());
        var localThird = reordered.getColumns().get(third.getId());
        var peerThird = remote.getColumns().get(third.getId());
        if (!start.merge(remote).getColumns().get(third.getId()).equals(peerThird))
            throw new IllegalStateException("Control without reordering lost the rename");
        ChangeSet changesFromPeer = wireSnapshot(peer);
        ChangeSet changesFromWindows = wireSnapshot(windows);
        importSnapshot(windows, changesFromPeer);
        importSnapshot(peer, changesFromWindows);
        if (!board(peer, id).equals(forward) || !board(windows, id).equals(forward))
            throw new IllegalStateException("Wire convergence control failed");
        writtenNotebook = id;
        System.out.printf("unmoved_column before=%s@%d/%d reordered=%s@%d/%d peer=%s@%d/%d merged=%s@%d/%d role=%s%n",
            third.getName(), third.getRevision().getCounter(), third.getPosition(),
            localThird.getName(), localThird.getRevision().getCounter(), localThird.getPosition(),
            peerThird.getName(), peerThird.getRevision().getCounter(), peerThird.getPosition(),
            mergedThird.getName(), mergedThird.getRevision().getCounter(), mergedThird.getPosition(), mergedThird.getRole());
        if (!peerThird.getName().equals("Renamed offline") || peerThird.getRole() != BoardColumnRole.SIGNED)
            throw new IllegalStateException("Peer rename control failed");
        if (!mergedThird.getName().equals("Third") || mergedThird.getRole() != null ||
            localThird.getPosition() != third.getPosition() || localThird.getRevision().equals(third.getRevision()))
            throw new IllegalStateException("Known bug did not reproduce");

    } finally {
        java.util.Arrays.fill(password, '\0');
    }
    try (var windows = new DesktopStore(work.resolve("windows"));
         var peer = new DesktopStore(work.resolve("peer"))) {
        var reopened = board(windows, writtenNotebook);
        if (!reopened.equals(board(peer, writtenNotebook)) || !reopened.visibleColumns().get(2).getName().equals("Third"))
            throw new IllegalStateException("Reopen control failed");
    }
    System.out.println("REPRODUCED Windows reordering discards independent rename and role after bidirectional wire sync and reopening both stores");
}

runAudit(Path.of(System.getenv("NOTELS_PROBE_DIR")));
/exit
