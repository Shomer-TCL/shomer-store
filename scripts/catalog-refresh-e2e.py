"""Offline-safe test of the real Store catalog/UI, only on a clean disposable emulator.

Build the existing debug APK with -PSTORE_API_BASE=http://10.0.2.2:8099, then run
python3 scripts/catalog-refresh-e2e.py on a separate fresh Android 11 emulator.
The fixture never serves an APK, never marks a release [force], and uses only synthetic metadata.
Daily/retry time boundaries are tested separately with the host CatalogFreshnessTest.
"""
import http.server
import importlib.util
import json
import pathlib
import re
import subprocess
import threading
import time
import urllib.parse
import zipfile

spec = importlib.util.spec_from_file_location("base", pathlib.Path(__file__).with_name("android-e2e.py"))
base = importlib.util.module_from_spec(spec)
spec.loader.exec_module(base)

PORT = 8099
PKG = "com.shomer.test.catalogfixture"
TITLE = "Catalog Fixture"
VERSION = "1.0"
PATH = "/repos/Shomer-TCL/releases/releases"


class Fixture:
    def __init__(self):
        self.lock = threading.Lock()
        self.fresh_requests = []
        self.background_requests = []
        self.unexpected = []
        self.body = "First description."
        self.gate = threading.Event()
        self.gate.set()
        self.fail = False
        fixture = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                request = urllib.parse.urlsplit(self.path)
                if request.path != PATH or urllib.parse.parse_qs(request.query) != {
                    "per_page": ["100"], "page": ["1"]
                }:
                    with fixture.lock:
                        fixture.unexpected.append(self.path)
                    self.send_error(404)
                    return
                # Foreground Catalog uses Releases.fetch(fresh = true). The existing independent
                # required-update check uses the same URL and UA but a normal GET, without no-cache.
                # Only the actual cache-bypassing requests may satisfy or block a foreground phase.
                cache_directives = {part.strip().casefold() for part in self.headers.get("Cache-Control", "").split(",")}
                fresh = "no-cache" in cache_directives
                with fixture.lock:
                    description = fixture.body
                    if fresh:
                        fixture.fresh_requests.append(dict(self.headers))
                        fail, gate = fixture.fail, fixture.gate
                    else:
                        fixture.background_requests.append(dict(self.headers))
                        fail, gate = False, None
                if gate is not None and not gate.wait(45):
                    self.send_error(503)
                    return
                if fail:
                    self.send_error(503, "Synthetic unavailable")
                    return
                data = json.dumps([{
                    "draft": False, "tag_name": f"{PKG}-{VERSION}",
                    "name": TITLE,
                    "body": f"{TITLE} {VERSION} (versionCode 1).\n\n{description}\n\nWhat's new\n- Synthetic changelog.\n",
                    "assets": [{"name": "fixture.apk", "size": 123,
                                "browser_download_url": f"http://10.0.2.2:{PORT}/never-download.apk"}],
                }]).encode()
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Cache-Control", "public, max-age=3600")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def log_message(self, *args):
                pass

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", PORT), Handler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)

    def start(self):
        self.thread.start()

    def close(self):
        self.gate.set()
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(5)

    def set(self, *, description, fail=False, blocked=False):
        with self.lock:
            self.body, self.fail = description, fail
            self.gate = threading.Event()
            if not blocked:
                self.gate.set()

    def fresh_count(self):
        with self.lock:
            return len(self.fresh_requests)

    def assert_fresh_request(self, since):
        with self.lock:
            headers = [{k.lower(): v for k, v in row.items()} for row in self.fresh_requests[since:]]
        if len(headers) != 1 or any(
            "no-cache" not in {part.strip().casefold() for part in row.get("cache-control", "").split(",")}
            or row.get("user-agent") != "ShomerStore"
            or row.get("accept") != "application/vnd.github+json"
            for row in headers
        ):
            raise RuntimeError(f"Expected one cache-bypassing Store catalog request: {headers}")


def exact_status(prefix):
    return any(n.get("resource-id", "").endswith("/screen_status") and base.text(n).startswith(prefix)
               for n in base.ui().iter("node"))


def menu_refresh():
    base.key("MENU")
    base.until("safe refresh menu row", lambda: base.text_visible("Check for updates"))
    # Never activate an unrelated action, such as Install or Update all.
    for _ in range(8):
        if base.focused_row("Check for updates"):
            base.key("DPAD_CENTER")
            return
        base.key("DPAD_DOWN")
    raise RuntimeError("Refresh row never got exact focus")


def reading_dialog_contains(label, expected):
    nodes = list(base.ui().iter("node"))
    # The matching text can already be visible in the card. Require the dialog's Close softkey
    # as well, so a failed OK press cannot be mistaken for having opened the reading dialog.
    return (any(n.get("resource-id", "").endswith("/soft_left") and base.text(n) == "Close" for n in nodes)
            and any(base.text(n) == label for n in nodes)
            and any(base.text(n) == expected for n in nodes))


def screen_title_is(label):
    return any(n.get("resource-id", "").endswith("/screen_title") and base.text(n) == label
               for n in base.ui().iter("node"))


def selected_tab_is(label):
    return any(n.get("selected") == "true" and base.text(n) == label
               for n in base.ui().iter("node"))


def read_detail(label, expected):
    for direction in ["DPAD_DOWN"] * 8 + ["DPAD_UP"] * 8 + [None]:
        if base.focused_row(label):
            base.key("DPAD_CENTER")
            base.until(f"exact {label} text in reading dialog", lambda: reading_dialog_contains(label, expected))
            base.key("BACK")
            base.until("returned to the fixture detail", lambda: screen_title_is(TITLE))
            return
        if direction is not None:
            base.key(direction)
    raise RuntimeError(f"Refusing to activate a row other than {label!r}")


def show_about(description, *, back=True):
    result = base.adb("shell", "am", "start", "-W", "-n", base.PACKAGE + "/.AppActivity", "--es", "pkg", PKG)
    if "Status: ok" not in result and "Status:  ok" not in result:
        # The platform may indent or align the status line.
        if not re.search(r"(?m)^Status:\s+ok\s*$", result):
            raise RuntimeError(f"Fixture detail did not start: {result}")
    assert_detail(description, back=back)


def assert_detail(description, *, back=True):
    base.until("fixture detail loaded", lambda: screen_title_is(TITLE))
    # The two content cards may lie below the viewport on the actual 240x320 phone.
    # Open each exact labeled reading row via the D-pad; never press a nearby action.
    read_detail("What's new in " + VERSION, "Synthetic changelog.")
    read_detail("About", description)
    if back:
        base.key("BACK")
        base.until("main Store list", lambda: screen_title_is("Store"))


def open_saved_new_fixture(description):
    # Main is a singleTask activity. After the Settings-style deep link was a task root,
    # a second shell am start (NEW_TASK) can leave Main in front despite reporting Status: ok.
    # Exercise the user's real in-task D-pad navigation rather than another shell intent.
    base.until("main Store list", lambda: screen_title_is("Store"))
    base.until("saved catalog restored in New tab", lambda: base.text_visible("New 1"))
    if not selected_tab_is("New 1"):
        base.until("Installed tab selected", lambda: selected_tab_is("Installed 1"))
        base.key("DPAD_RIGHT")
    base.until("New tab selected", lambda: selected_tab_is("New 1"))
    base.until("saved fixture card visible", lambda: TITLE in base.titles())
    for direction in ["DPAD_DOWN", "DPAD_UP", None]:
        if base.focused_row(TITLE):
            base.key("DPAD_CENTER")  # Details, not right softkey Install.
            assert_detail(description)
            base.until("returned to New tab", lambda: selected_tab_is("New 1"))
            return
        if direction is not None:
            base.key(direction)
    raise RuntimeError("Refusing to activate a row other than the saved fixture")


def capture_failure_diagnostics():
    # Preserve actual task/window state before the emulator controls are reset. No pictures needed.
    for filename, command in (
        ("catalog-failed-activities.txt", ("shell", "dumpsys", "activity", "activities")),
        ("catalog-failed-windows.txt", ("shell", "dumpsys", "window", "windows")),
        ("catalog-failed-logcat.txt", ("logcat", "-d", "-t", "800")),
    ):
        try:
            (base.OUT / filename).write_text(base.adb(*command, check=False), encoding="utf-8")
        except Exception as error:
            print(f"Could not capture {filename}: {error}", flush=True)


def ensure_fixture_apk():
    candidates = list(pathlib.Path("app/build/outputs/apk/debug").glob("*.apk"))
    if len(candidates) != 1:
        raise RuntimeError("A single debug APK is required")
    with zipfile.ZipFile(candidates[0]) as apk:
        if not any(b"http://10.0.2.2:8099" in apk.read(name)
                   for name in apk.namelist() if name.startswith("classes") and name.endswith(".dex")):
            raise RuntimeError("APK lacks the local fixture API; refusing to launch")


def age_synthetic_cache():
    """Only the exact synthetic cache in this debug emulator; never touch device clock/settings."""
    path = "cache/catalog-v1.json"
    saved = json.loads(base.adb("shell", "run-as", base.PACKAGE, "cat", path))
    if saved.get("format") != 1 or [r.get("tag") for r in saved.get("releases", [])] != [f"{PKG}-{VERSION}"]:
        raise RuntimeError("Not the isolated synthetic cache")
    saved["at"] -= 25 * 60 * 60 * 1000
    subprocess.run(["adb", "shell", "run-as", base.PACKAGE, "sh", "-c", "'cat > cache/catalog-v1.json'"],
                   input=json.dumps(saved), text=True, check=True, timeout=15)
    if json.loads(base.adb("shell", "run-as", base.PACKAGE, "cat", path))["at"] != saved["at"]:
        raise RuntimeError("Age simulation did not persist")


def main():
    base.disposable_emulator()
    if base.packages():
        raise RuntimeError("Refusing to use a non-empty user-app partition")
    ensure_fixture_apk()
    base.OUT.mkdir(exist_ok=True)
    fixture = Fixture()
    fixture.start()
    try:
        base.install_exact("app/build/outputs/apk/debug")
        if base.packages() != {base.PACKAGE} or "/data/app/" not in base.adb("shell", "pm", "path", base.PACKAGE):
            raise RuntimeError("Store must be the sole, unprivileged user app")
        base.adb("shell", "wm", "size", "240x320")
        base.adb("shell", "wm", "density", "160")
        base.launch(base.ACTIVITY)
        base.until("cold open fetches the catalog", lambda: fixture.fresh_count() >= 1)
        base.until("first fetch completed", lambda: exact_status("App list updated"))
        fixture.assert_fresh_request(0)
        show_about("First description.")

        before = fixture.fresh_count()
        base.key("HOME")
        base.launch(base.ACTIVITY)
        # A quick resume while fresh does not force another catalog network request.
        time.sleep(3)
        if fixture.fresh_count() != before:
            raise RuntimeError("Fresh foreground resume fetched again")

        fixture.set(description="Corrected description at the same version.", blocked=True)
        menu_refresh()
        base.until("manual fetch despite fresh catalog", lambda: fixture.fresh_count() > before)
        base.until("visible refresh-in-progress state", lambda: exact_status("Checking"))
        fixture.gate.set()
        base.until("visible successful refresh", lambda: exact_status("App list updated"))
        fixture.assert_fresh_request(before)
        show_about("Corrected description at the same version.")

        before = fixture.fresh_count()
        fixture.set(description="Never published", fail=True, blocked=True)
        menu_refresh()
        base.until("manual retry reached fixture", lambda: fixture.fresh_count() > before)
        base.until("visible checking before failure", lambda: exact_status("Checking"))
        fixture.gate.set()
        base.until("visible failed refresh while retaining saved list", lambda: exact_status("Check failed. Saved list kept."))
        fixture.assert_fresh_request(before)
        show_about("Corrected description at the same version.")

        # Simulate a 25-hour-old timestamp on disk (no clock changes or waiting a day), then prove
        # a normal cold open, without using the menu, fetches a same-version correction again.
        before = fixture.fresh_count()
        base.adb("shell", "am", "force-stop", base.PACKAGE)
        age_synthetic_cache()
        fixture.set(description="Daily refresh at the same version.", blocked=True)
        base.launch(base.ACTIVITY)
        base.until("stale saved catalog auto-fetches on open", lambda: fixture.fresh_count() > before)
        base.until("automatic check visibly in progress", lambda: exact_status("Checking"))
        fixture.gate.set()
        base.until("automatic stale-catalog refresh completed", lambda: exact_status("App list updated"))
        fixture.assert_fresh_request(before)
        show_about("Daily refresh at the same version.")

        # A process restart during real offline mode must still expose the last successful public catalog.
        # This is a fresh, unprivileged, disposable emulator only. No app data is cleared.
        offline_before = fixture.fresh_count()
        base.adb("shell", "am", "force-stop", base.PACKAGE)
        base.adb("shell", "svc", "data", "disable")
        base.adb("shell", "svc", "wifi", "disable")
        base.until("offline before reopening Store", base.offline, seconds=30)
        # Settings can open a details screen directly, even before the main Store is opened.
        show_about("Daily refresh at the same version.", back=False)
        print("PASS: direct offline detail after process restart retained exact About and What's new.", flush=True)
        base.launch(base.ACTIVITY)
        open_saved_new_fixture("Daily refresh at the same version.")
        if not base.offline() or fixture.fresh_count() != offline_before:
            raise RuntimeError("Offline detail unexpectedly made a cache-bypassing network request")
        print("PASS: offline Store New tab opens the exact saved fixture through D-pad Details.", flush=True)
        if fixture.unexpected:
            raise RuntimeError(f"Unexpected endpoint/asset requests: {fixture.unexpected}")
        if base.packages() != {base.PACKAGE}:
            raise RuntimeError("Store installed or removed an unexpected application")
        base.check_crash(base.PACKAGE)
        print(f"Observed {fixture.fresh_count()} cache-bypassing catalog requests; "
              f"{len(fixture.background_requests)} independent normal GETs.")
        print("PASS: cold catalog, fresh resume, same-version manual correction, checking/success/failure, daily age refresh, offline persistence; no install actions.")
    except Exception:
        capture_failure_diagnostics()
        raise
    finally:
        fixture.close()
        # The runner must be dedicated to this test; restore display/network controls for diagnostics.
        base.adb("shell", "wm", "size", "reset", check=False)
        base.adb("shell", "wm", "density", "reset", check=False)
        base.adb("shell", "svc", "data", "enable", check=False)
        base.adb("shell", "svc", "wifi", "enable", check=False)


if __name__ == "__main__":
    main()
