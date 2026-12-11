"""Test the actual minified APK on a fresh rooted CI emulator, without user data."""
import argparse
import hashlib
import json
import re
import statistics
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "com.notessync.app"
OUT = Path("release-settings-probe")
OUT.mkdir(exist_ok=True)
events = []

def adb(*args, binary=False):
    return subprocess.check_output(["adb", *map(str, args)], timeout=40, text=not binary)

def pss_kib():
    readings = []
    for _ in range(3):
        text = adb("shell", "dumpsys", "meminfo", "-s", PACKAGE)
        match = re.search(r"TOTAL PSS:\s*([0-9,]+)", text) or re.search(r"(?m)^\s*TOTAL:?\s+([0-9,]+)", text)
        assert match is not None, "Missing app process PSS"
        reading = int(match.group(1).replace(",", ""))
        assert reading > 0
        readings.append(reading)
    return {"readings_kib": readings, "median_kib": int(statistics.median(readings))}

def root_device():
    """Root only a disposable emulator; verify actual privilege after adbd reconnects."""
    adb('wait-for-device')
    assert adb('shell','getprop','ro.kernel.qemu').strip() == '1', 'Root fixtures require an emulator'
    result = subprocess.run(['adb','root'], capture_output=True, text=True, timeout=40)
    diagnostic = result.stdout + result.stderr
    if result.returncode != 0 and not (result.returncode == 1 and
            re.search(r'closed|device offline', diagnostic, re.I)):
        raise subprocess.CalledProcessError(result.returncode, ['adb','root'], result.stdout, result.stderr)
    adb('wait-for-device')
    assert adb('shell','id','-u').strip() == '0', 'Fixture adbd did not regain root privileges'
    assert adb('shell','getprop','ro.kernel.qemu').strip() == '1', 'Reconnected device is not an emulator'
    proof = {'qemu_verified':True,'uid':0,'root_returncode':result.returncode,'root_diagnostic':diagnostic}
    (OUT/'adb-root.json').write_text(json.dumps(proof,indent=2)+'\n')
    return proof

hierarchy_retries = 0

def tree():
    global hierarchy_retries
    path = "/sdcard/notels-settings-probe.xml"
    failure = None
    for attempt in range(5):
        # uiautomator can print 'null root node' yet exit0, leaving its OLD file.
        # Never let a failed capture masquerade as the freshly updated UI.
        adb("shell", "rm", "-f", path)
        try:
            adb("shell", "uiautomator", "dump", path)
            adb("shell", "test", "-s", path)
            root = ET.fromstring(adb("shell", "cat", path))
            assert root.tag == "hierarchy" and len(root), "Empty hierarchy"
            return root
        except (subprocess.CalledProcessError, ET.ParseError, AssertionError) as error:
            failure = error
            hierarchy_retries += 1
            time.sleep(.2)
    raise AssertionError("No fresh valid UI hierarchy after5 attempts") from failure

def match_path(root, label, parents=()):
    for node in root:
        path = (*parents, node)
        if node.get("text") == label or node.get("content-desc") == label:
            return path
        found = match_path(node, label, path)
        if found: return found
    return None

def bounds(node):
    values = [int(x) for x in re.findall(r"\d+", node.get("bounds", ""))]
    return values if len(values) == 4 and values[2] > values[0] and values[3] > values[1] else None

def find(label, scroll=False):
    for attempt in range(9 if scroll else 1):
        # All action callers need the same expected-window readiness as navigation.
        # Keep the existing15s/NoRoot policy and the original1-or9 control/scroll budget.
        root = wait_for_root(PACKAGE, lambda root: True, description='control window: '+label)
        path = match_path(root, label)
        if path:
            node = next((n for n in reversed(path) if n.get("clickable") == "true"), path[-1])
            box = bounds(node)
            if box: return root, path, box
        if not scroll: break
        size = [int(x) for x in re.findall(r"\d+", adb("shell", "wm", "size"))][-2:]
        adb("shell", "input", "swipe", size[0] // 2, int(size[1] * .78), size[0] // 2, int(size[1] * .35), 350)
    raise AssertionError("Visible control missing: " + label)

def tap(label, scroll=False):
    _, _, box = find(label, scroll)
    adb("shell", "input", "tap", (box[0] + box[2]) // 2, (box[1] + box[3]) // 2)

def selected(label):
    _, path, _ = find(label)
    return any(n.get("selected") == "true" or n.get("checked") == "true" for n in path)

def prefs():
    result = subprocess.run(["adb", "shell", "cat", f"/data/user/0/{PACKAGE}/shared_prefs/settings.xml"],
                            timeout=15, text=True, capture_output=True)
    if result.returncode != 0: return {}
    root = ET.fromstring(result.stdout)
    allowed = {"theme_mode", "font_scale", "accent_color", "interface_style", "app_font"}
    return {n.get("name"): n.get("value", n.text) for n in root if n.get("name") in allowed}

def wait_pref(key, value):
    # apply() updates memory before the asynchronous settings.xml write completes.
    # Persistence checks must wait for that write, independently of the UI-state check.
    after = {}
    for _ in range(50):
        after = prefs()
        if after.get(key) == value: return after
        time.sleep(.2)
    raise AssertionError(("Persisted preference did not settle", key, value, after))

def snapshot(name, expected_package=None, expected_nonce=None, required_text=None):
    # A window transition may briefly have no active root; every snapshot uses the existing bounded readiness.
    root = wait_for_root(expected_package,
        lambda root: (expected_nonce is None or any(n.get('content-desc') == 'fixture-host:'+expected_nonce for n in root.iter()))
        and (required_text is None or any(required_text in n.get('text','') and bounds(n) for n in root.iter())))
    ET.ElementTree(root).write(OUT / f"{name}.xml", encoding="utf-8")
    (OUT / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))

def no_live_window(error):
    while error is not None:
        if 'No live active or focused window root' in str(error):
            return True
        error = error.__cause__
    return False


def wait_for_root(package, accepts, seconds=15, description='window'):
    """Fresh expected-window readiness, without accepting stale captures or idle waits."""
    until = time.monotonic() + seconds
    attempts = 0
    while time.monotonic() < until:
        attempts += 1
        try:
            root = tree()
        except AssertionError as error:
            if not no_live_window(error):
                raise
        else:
            actual = root.get('root-package') or (root[0].get('package') if len(root) else None)
            if actual and (package is None or actual == package) and accepts(root):
                return root
        time.sleep(.2)
    raise AssertionError(f'Fresh live control missing: {package}: {description} ({attempts} captures)')


def wait_for_control(label, package=PACKAGE, seconds=15):
    return wait_for_root(package, lambda root: match_path(root,label) is not None, seconds, label)


def tap_when_ready(label):
    root = wait_for_control(label)
    path = match_path(root, label)
    node = next((n for n in reversed(path) if n.get('clickable') == 'true'), None)
    box = bounds(node) if node is not None else None
    assert box, 'Ready control has no clickable target: '+label
    adb('shell', 'input', 'tap', (box[0]+box[2])//2, (box[1]+box[3])//2)


def open_settings():
    status = adb("shell", "am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
    (OUT/'settings-launch.txt').write_text(status)
    assert re.search(r'(?m)^Status:\s*ok\s*$', status), 'Settings launch failed: '+status
    tap_when_ready("Действия со списком"); tap_when_ready("Настройки"); tap_when_ready("Внешний вид")

def force_gc():
    pid = adb("shell", "pidof", "-s", PACKAGE).strip()
    assert re.fullmatch(r"\d+", pid)
    adb("logcat", "-c"); adb("shell", "kill", "-10", pid)
    log = ""
    for _ in range(15):
        log = adb("logcat", "-d", "--pid=" + pid, "-v", "brief")
        if "SIGUSR1 forcing GC" in log: break
        time.sleep(.2)
    assert "SIGUSR1 forcing GC" in log, "ART did not confirm explicit GC"
    (OUT / "gc.log").write_text("\n".join(l for l in log.splitlines() if "GC" in l or "reacting to signal" in l))
    captures = 0
    def ready_after_gc(root):
        nonlocal captures
        captures += 1
        return captures == 2
    wait_for_root(PACKAGE, ready_after_gc, description="two live roots after ART GC")
    assert adb("shell", "pidof", "-s", PACKAGE).strip() == pid

def check_change(label, key, value, expected_stale, scroll=False):
    tap(label, scroll); after = wait_pref(key, value)
    # Persistence and accessibility publication are asynchronous, separate checks.
    # A permanently lost callback still fails; stale-file fallback is never accepted.
    started = time.monotonic()
    while True:
        is_selected = selected(label)
        if expected_stale or is_selected or time.monotonic() - started >= 10:
            break
        time.sleep(.2)
    event = {"label": label, "key": key, "persisted": after[key], "ui_selected": is_selected,
             "ui_wait_ms": round((time.monotonic() - started) * 1000)}
    events.append(event); snapshot(key + "-after-gc")
    assert is_selected != expected_stale, event

def main():
    parser = argparse.ArgumentParser(); parser.add_argument("--apk", required=True)
    parser.add_argument("--expect-stale", action="store_true"); args = parser.parse_args()
    assert adb("shell", "getprop", "ro.kernel.qemu").strip() == "1", "CI emulator required"
    root_device()
    assert adb("shell", "id", "-u").strip() == "0"
    apk = Path(args.apk); digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    adb("install", "-r", str(apk))
    installed = adb("shell", "dumpsys", "package", PACKAGE)
    version = int(re.search(r"(?m)^\s*versionCode=(\d+)\b", installed).group(1))
    unified_theme = version >= 114
    open_settings()
    tap("Тёмная", scroll=unified_theme)
    wait_pref("theme_mode", "DARK")
    adb("shell", "am", "force-stop", PACKAGE); open_settings()
    if unified_theme:
        find("Тёмная", scroll=True)
    assert selected("Тёмная"); snapshot("dark-before-gc"); force_gc()
    check_change("Светлая", "theme_mode", "LIGHT", args.expect_stale)
    if not unified_theme:
        check_change("Крупный", "font_scale", "1.15", args.expect_stale)
    check_change("Оранжевый", "accent_color", "ORANGE", args.expect_stale, scroll=True)
    if unified_theme:
        check_change("Крупный", "font_scale", "1.15", args.expect_stale, scroll=True)
    result = {"status": "success", "mode": "reproduce-stale" if args.expect_stale else "require-live",
              "apk_sha256": digest, "minified_installed_apk": True, "art_gc_confirmed": True,
              "physical_phone": False, "fresh_hierarchy_required": True,
              "hierarchy_retries": hierarchy_retries, "events": events}
    (OUT / "result.json").write_text(json.dumps(result, ensure_ascii=False, indent=2))
    print(json.dumps(result, ensure_ascii=False))

if __name__ == "__main__":
    try: main()
    except BaseException as error:
        (OUT / "failure.json").write_text(json.dumps({"status": "failure", "error_type": type(error).__name__, "events": events}, ensure_ascii=False, indent=2))
        try: snapshot("failure")
        except BaseException: pass
        raise
