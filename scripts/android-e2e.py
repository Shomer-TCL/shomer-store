import pathlib
import re
import subprocess
import time
import xml.etree.ElementTree as ET

OUT = pathlib.Path("smoke-out")
UI = "/sdcard/shomer-e2e-window.xml"


def adb(*args, check=True):
    return subprocess.run(["adb", *args], check=check, timeout=45,
                          stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True).stdout


def until(message, f, seconds=60):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        result = f()
        if result:
            return result
        time.sleep(0.6)
    raise RuntimeError(f"Timed out: {message}")


def ui():
    adb("shell", "rm", "-f", UI)
    adb("shell", "uiautomator", "dump", UI, check=False)
    raw = adb("exec-out", "cat", UI, check=False)
    try:
        root = ET.fromstring(raw)
    except ET.ParseError:
        return ET.Element("hierarchy")
    (OUT / "window.xml").write_text(raw, encoding="utf-8")
    return root


def key(*keys):
    for k in keys:
        adb("shell", "input", "keyevent", "KEYCODE_" + k)


def text(node):
    return node.get("text", "")


def text_visible(label):
    return any(text(n) == label for n in ui().iter("node"))


def tap_node(n):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds", "")))
    if x1 >= x2 or y1 >= y2:
        raise RuntimeError(f"No touch bounds for {n.attrib}")
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def launch(activity):
    key("WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    result = adb("shell", "am", "start", "-W", "-n", activity)
    if not re.search(r"(?m)^Status:\s+ok\s*$", result):
        raise RuntimeError(f"Activity did not start: {result}")


def check_crash(package):
    result = adb("logcat", "-b", "crash", "-d")
    if re.search(r"Process:\s+" + re.escape(package) + r"(?:[^a-zA-Z0-9_.]|$)", result):
        raise RuntimeError(f"{package} crashed:\n{result}")


def disposable_emulator():
    lines = [line.split() for line in adb("devices").splitlines()[1:] if line.strip()]
    if len(lines) != 1 or len(lines[0]) < 2 or not re.fullmatch(r"emulator-\d+", lines[0][0]) or lines[0][1] != "device":
        raise RuntimeError("A single disposable Android emulator is required")
    return lines[0][0]


def install_exact(path, *, test=False):
    candidates = list(pathlib.Path(path).glob("*.apk"))
    if len(candidates) != 1:
        raise RuntimeError(f"Expected one APK inside {path}: {candidates}")
    result = adb("install", *(["-t"] if test else []), str(candidates[0]))
    if "Success" not in result:
        raise RuntimeError(f"APK installation failed: {result}")


PACKAGE = "com.shomer.store"
ACTIVITY = PACKAGE + "/.MainActivity"


def packages():
    return {line.removeprefix("package:").strip()
            for line in adb("shell", "pm", "list", "packages", "-3").splitlines()
            if line.startswith("package:")}


def offline():
    return re.search(r"(?mi)^\s*Active default network:\s*none\s*$",
                     adb("shell", "dumpsys", "connectivity"))


def focused_row(label):
    root = ui()
    for node in root.iter("node"):
        if node.get("focused") != "true" or node.get("package") != PACKAGE:
            continue
        if any(child.get("resource-id", "").endswith("/row_title") and text(child) == label
               for child in node.iter("node")):
            return True
    return False


def choose_safe_menu_item(label):
    if label not in {"Show system apps", "About"}:
        raise ValueError("Only non-destructive display and About commands are permitted")
    key("MENU")
    until("display-only menu entry", lambda: text_visible(label))
    for step in range(5):
        if focused_row(label):
            key("DPAD_CENTER")
            return
        if step < 4:
            key("DPAD_DOWN")
    raise RuntimeError(f"Refusing to activate a row without exact focus on {label!r}")


def owner_is_no():
    root = ui()
    for node in root.iter("node"):
        items = list(node.iter("node"))
        if len(items) > 14:
            continue
        if any(n.get("resource-id", "").endswith("/row_title") and text(n) == "Device owner" for n in items):
            if any(n.get("resource-id", "").endswith("/row_subtitle") and text(n) == "No" for n in items):
                return True
    return False


def main():
    disposable_emulator()
    # The Guard runs on startup. Never launch on an emulator with any pre-existing user apps.
    if packages():
        raise RuntimeError("Refusing to test Store on a non-empty user-app partition")
    install_exact("app/build/outputs/apk/debug")
    if packages() != {PACKAGE} or "/data/app/" not in adb("shell", "pm", "path", PACKAGE):
        raise RuntimeError("Store must be the sole user app, not a privileged system APK")

    adb("shell", "svc", "data", "disable")
    adb("shell", "svc", "wifi", "disable")
    until("no default network before Store startup", offline, seconds=30)
    before = adb("shell", "settings", "get", "global", "adb_enabled").strip()
    adb("logcat", "-c")
    launch(ACTIVITY)
    until("offline Catalog state", lambda: any(text(n).startswith("Offline:") for n in ui().iter("node")))
    choose_safe_menu_item("About")
    until("About reports Device owner No", owner_is_no)
    key("BACK")
    choose_safe_menu_item("Show system apps")
    key("MENU")
    until("the safe display toggle took effect", lambda: text_visible("Hide system apps"))
    key("BACK")
    if not offline() or packages() != {PACKAGE}:
        raise RuntimeError("Unexpected change in package inventory or network connectivity")
    if before != adb("shell", "settings", "get", "global", "adb_enabled").strip():
        raise RuntimeError("The unprivileged app unexpectedly changed the ADB setting")
    guard = adb("logcat", "-d", "-s", "ShomerGuard:W")
    if re.search(r"removing\s+\S+|uninstall\s+\S+\s+refused", guard, re.I):
        raise RuntimeError(f"The idle guard hit an unexpected removal branch:\n{guard}")
    check_crash(PACKAGE)
    print("PASS: offline unprivileged catalog, device-owner status and display preference; no install policy exercised.")


if __name__ == "__main__":
    OUT.mkdir(exist_ok=True)
    try:
        main()
    except Exception:
        try:
            (OUT / "logcat.txt").write_text(adb("logcat", "-d", check=False), encoding="utf-8")
        except (OSError, subprocess.TimeoutExpired):
            pass
        raise
