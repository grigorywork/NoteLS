import com.notessync.app.notes.board.BoardColumnRole;
import com.notessync.app.sync.core.SyncResult;
import com.notessync.app.sync.crypto.PairingSecret;
import com.notessync.app.sync.qr.SyncQr;
import com.notessync.desktop.DesktopStore;
import com.notessync.desktop.DesktopSyncKt;
import com.notessync.desktop.DesktopWorkspaceKt;
import com.notessync.desktop.WorkspaceCommands;
import com.notessync.app.notes.board.BoardPayload;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;

public final class ShippedDesktopPeer {
    public static void main(String[] args) throws Exception {
        var staging = Path.of(args[0]);
        var invite = staging.resolve("invite.txt");
        try (var store = new DesktopStore(staging.resolve("library"))) {
            var commands = new WorkspaceCommands(store);
            var book = commands.createNotebook("DesktopInteropWork");
            commands.setObjectMode(book, true);
            var object = commands.createObject(book, "DesktopInteropObject");
            commands.addColumn(book, object, "В очереди", BoardColumnRole.QUEUE);
            var board = ((BoardPayload.Editable) DesktopWorkspaceKt.decodedBoard(store.getCurrent(), book, object)).getBoard();
            commands.saveNote(null, book, object, true, "DesktopInteropSynthetic", "BothDirections", null,
                board.visibleColumns().get(0).getId(), null);
            try (var server = new ServerSocket(SyncQr.PORT, 1, InetAddress.getByName("127.0.0.1"))) {
                var secret = PairingSecret.INSTANCE.generate();
                Files.writeString(invite, secret);
                server.setSoTimeout(90_000);
                try (var socket = server.accept()) {
                    SyncResult result = BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, continuation) ->
                        DesktopSyncKt.exchange(store, socket, secret, false, null, continuation));
                    if (result.getSentNotes() != 1 || result.getReceivedNotes() < 1 || result.getConflicts() != 0) {
                        throw new AssertionError("Unexpected round-trip result");
                    }
                    long received = store.getCurrent().getNotes().values().stream()
                        .filter(note -> note.getTitle().equals("PhoneInteropSynthetic")).count();
                    if (received != 1) throw new AssertionError("Phone note did not reach the shipped Windows core");
                    Files.writeString(staging.resolve("desktop-roundtrip.txt"), "PhoneInteropSynthetic received by desktop\n");
                }
            }
        } finally {
            Files.deleteIfExists(invite);
        }
    }
}
