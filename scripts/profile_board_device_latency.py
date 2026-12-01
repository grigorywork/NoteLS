"""Measure Board input-to-visible accessibility latency with Android's monotonic clock."""

import argparse
import hashlib
import json
from pathlib import Path
import re
from statistics import median
from time import sleep
from uuid import uuid4

import audit_board_load_reproducible_probe as load
import live_hierarchy_probe as live
import release_notebook_board_probe as board
import release_settings_gc_probe as ui


JAVA = live.JAVA.replace('private String nonce;', '''private String nonce;
    private String mode;''').replace('nonce = arguments.getString("nonce", "");', '''nonce = arguments.getString("nonce", "");
        mode = arguments.getString("mode", "");''').replace('AccessibilityNodeInfo root = liveRoot(automation);', '''
            if (!mode.isEmpty()) {
                result.putLong("elapsedNs", measure(automation));
                result.putInt("pid", android.os.Process.myPid());
                result.putString("nonce", nonce);
                result.putString("status", "success");
                finish(Activity.RESULT_OK, result);
                return;
            }
            AccessibilityNodeInfo root = liveRoot(automation);''').replace('    private AccessibilityNodeInfo liveRoot', '''
    private long measure(UiAutomation automation) {
        switch (mode) {
            case "cold": case "single": case "compare": break;
            default: throw new IllegalArgumentException("Unknown board timing mode");
        }
        String label = mode.equals("compare") ? "Сравнить" : mode.equals("cold") ? "Board audit site 01" : "Доска";
        Rect bounds = new Rect();
        AccessibilityNodeInfo root = liveRoot(automation);
        try {
            requireApp(root);
            if (ready(root)) throw new IllegalStateException("Target is visible before a timing action");
            if (!locate(root, label, false, bounds)) throw new IllegalStateException("Timing control missing");
        } finally { root.recycle(); }
        long start = SystemClock.elapsedRealtimeNanos();
        long down = SystemClock.uptimeMillis();
        emitTap(automation, down, bounds, android.view.MotionEvent.ACTION_DOWN);
        emitTap(automation, down, bounds, android.view.MotionEvent.ACTION_UP);
        long deadline = down + 15000;
        while (SystemClock.uptimeMillis() < deadline) {
            root = automation.getRootInActiveWindow();
            if (root != null) {
                try {
                    requireApp(root);
                    if (ready(root)) return SystemClock.elapsedRealtimeNanos() - start;
                } finally { root.recycle(); }
            }
            SystemClock.sleep(16);
        }
        throw new IllegalStateException("Board timing target missing after 15 seconds");
    }
    private static void requireApp(AccessibilityNodeInfo root) {
        if (!"com.notessync.app".equals(text(root.getPackageName())))
            throw new IllegalStateException("Unexpected timing window package");
    }
    private boolean ready(AccessibilityNodeInfo root) {
        if (!locate(root, "Board load 01 row ", true, null)) return false;
        return mode.equals("compare") ? locate(root, "Board load 02 row ", true, null) :
            locate(root, "Без колонки", false, null);
    }
    private static boolean locate(AccessibilityNodeInfo node, String label, boolean prefix, Rect output) {
        Rect nodeBounds = new Rect();
        node.getBoundsInScreen(nodeBounds);
        if (!node.isVisibleToUser() || nodeBounds.isEmpty()) return false;
        String caption = text(node.getText());
        String description = text(node.getContentDescription());
        boolean matches = prefix ? caption.startsWith(label) : (label.equals(caption) || label.equals(description));
        if (matches) {
            if (output != null) output.set(nodeBounds);
            return true;
        }
        for (int childIndex = 0; childIndex < node.getChildCount(); childIndex++) {
            AccessibilityNodeInfo child = node.getChild(childIndex);
            if (child != null) {
                try { if (locate(child, label, prefix, output)) return true; }
                finally { child.recycle(); }
            }
        }
        return false;
    }
    private static void emitTap(UiAutomation automation, long down, Rect bounds, int action) {
        android.view.MotionEvent event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(),
            action, bounds.centerX(), bounds.centerY(), 0);
        event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        try { if (!automation.injectInputEvent(event, true)) throw new IllegalStateException("Timing tap was rejected"); }
        finally { event.recycle(); }
    }
    private AccessibilityNodeInfo liveRoot''')


class DeviceBoardTiming(live.LiveHierarchy):
    def prepare(self):
        original = live.JAVA
        assert JAVA.count('private long measure') == 1 and JAVA.count('private String mode') == 1
        try:
            live.JAVA = JAVA
            super().prepare()
        finally:
            live.JAVA = original

    def measure(self, mode):
        assert self.prepared and mode in ('cold', 'single', 'compare')
        for attempt in range(5):
            nonce = uuid4().hex
            response = ui.adb('shell', 'am', 'instrument', '-w', '-e', 'nonce', nonce, '-e', 'mode', mode,
                              live.PACKAGE + '/.ProbeInstrumentation')
            # Only startup window absence can raise this exact error, before any tap is sent.
            # Keep the existing fresh-capture retry budget; timeouts after injection remain fatal.
            if attempt < 4 and 'status=failure' in response and ui.no_live_window(AssertionError(response)):
                sleep(.2)
                continue
            for marker in ('INSTRUMENTATION_CODE: -1', 'status=success', 'nonce=' + nonce):
                assert marker in response, response
            timings = re.findall(r'(?m)^INSTRUMENTATION_RESULT: elapsedNs=(\d+)\s*$', response)
            assert len(timings) == 1 and 0 < int(timings[0]) < 15_000_000_000, response
            return round(int(timings[0]) / 1e6, 2)


def run(apk, schema, output, trials):
    output.mkdir(parents=True, exist_ok=True)
    ui.OUT = output
    ui.root_device()
    sdk = int(ui.adb('shell', 'getprop', 'ro.build.version.sdk').strip())
    assert sdk == 35
    ui.adb('install', '-r', apk)
    ui.adb('shell', 'pm', 'clear', ui.PACKAGE)
    helper = DeviceBoardTiming()
    helper.prepare()
    ui.tree = helper.tree
    board.set_screen(1500, 1050, 160)
    board.start_notes()
    ui.adb('shell', 'am', 'force-stop', ui.PACKAGE)
    fixture = load.stage_fixture(schema, output)
    board.start_notes()
    ui.tap_when_ready('Доска')
    ui.tap_when_ready('Выбрать блокнот')
    ui.wait_for_control(load.BOOKS[0])
    cold = helper.measure('cold')
    trace = output / 'device-timing-progress.jsonl'
    trace.write_text(json.dumps({'mode': 'first_board', 'elapsed_ms': cold}) + '\n')
    ui.snapshot('device-clock-first-board', expected_package=ui.PACKAGE, required_text='Без колонки')
    reopen = []
    compare = []
    for trial in range(1, trials + 1):
        ui.tap_when_ready('Список')
        ui.wait_for_root(ui.PACKAGE, lambda root: ui.match_path(root, 'Поиск заметок') and load.note_visible(root, 1),
                         description='the same notebook is loaded in the ordinary note list before timing')
        reopen.append(helper.measure('single'))
        with trace.open('a') as events:
            events.write(json.dumps({'mode': 'single', 'trial': trial, 'elapsed_ms': reopen[-1]}) + '\n')
        load.select_comparison(range(1, len(load.BOOKS)))
        ui.wait_for_control('Сравнить')
        compare.append(helper.measure('compare'))
        with trace.open('a') as events:
            events.write(json.dumps({'mode': 'compare', 'trial': trial, 'elapsed_ms': compare[-1]}) + '\n')
        ui.tap_when_ready('Закрыть сравнение')
        ui.wait_for_root(ui.PACKAGE, lambda root: load.note_visible(root, 1) and not load.note_visible(root, 2),
                         description='return to a single board')
    outcome = {'status': 'success', 'api': sdk, 'apk_sha256': hashlib.sha256(apk.read_bytes()).hexdigest(),
               'first_board_ms': cold, 'single_board_ms': reopen, 'compare_six_ms': compare,
               'median_single_ms': median(reopen), 'median_comparison_ms': median(compare),
               'fixture': fixture, 'device_monotonic_clock': True, 'includes_adb_transport': False,
               'includes_accessibility_observation': True, 'ordinary_note_list_loaded_before_toggle': True,
               'physical_device': False}
    (output / 'device-board-latency-result.json').write_text(json.dumps(outcome, indent=2) + '\n')
    print(json.dumps(outcome))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--schema-json', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--trials', type=int, choices=range(3, 10), default=7)
    args = parser.parse_args()
    run(args.apk, args.schema_json, args.output, args.trials)


if __name__ == '__main__':
    main()
