"""Actual Android 11 240x320 Store device-owner install/update UI, with a paused synthetic APK download.
Uses existing runner-only signed test fixtures and the real installer. No production APK or key is added.
"""
import importlib.util
import pathlib
import threading
import time
import urllib.parse

spec = importlib.util.spec_from_file_location("parental", pathlib.Path(__file__).with_name("parental-e2e.py"))
p = importlib.util.module_from_spec(spec)
spec.loader.exec_module(p)
PKG = "com.shomer.test.progress"
TITLE = "ProgressFixture"


class Downloads:
    def __init__(self):
        self.lock = threading.Lock()
        self.file = None
        self.allow = threading.Event()
        self.requests = 0
        self.entered = threading.Event()
        self.fail = False

    def arm(self, version, *, fail=False):
        with self.lock:
            self.file = f"{PKG}-{version}.apk"
            self.allow = threading.Event()
            self.entered = threading.Event()
            self.requests = 0
            self.fail = fail

    def check(self, handler):
        path = urllib.parse.urlsplit(handler.path).path.lstrip("/")
        with self.lock:
            if path != self.file:
                return False
            self.requests += 1
            gate, entered, fail = self.allow, self.entered, self.fail
        data = (p.APPS / path).read_bytes()
        split = max(1, len(data) // 2)
        handler.send_response(200)
        handler.send_header("Content-Type", "application/vnd.android.package-archive")
        handler.send_header("Content-Length", str(len(data)))
        handler.end_headers()
        handler.wfile.write(data[:split])
        handler.wfile.flush()
        entered.set()
        # Keep the HTTP read alive while the keypad is exercised, without issuing another GET.
        # At most one byte every 8 seconds; the final byte is never delivered before release.
        cursor = split
        deadline = time.monotonic() + 150
        while not gate.wait(8):
            if time.monotonic() >= deadline:
                handler.close_connection = True
                return True
            if cursor < len(data) - 1:
                handler.wfile.write(data[cursor:cursor + 1])
                handler.wfile.flush()
                cursor += 1
        if fail:
            # An incomplete download cannot be verified/installed; terminal UI must recover.
            handler.close_connection = True
            return True
        handler.wfile.write(data[cursor:])
        handler.wfile.flush()
        return True

    def count(self):
        with self.lock:
            return self.requests


downloads = Downloads()


class SlowHandler(p.Handler):
    def do_GET(self):
        if not downloads.check(self):
            super().do_GET()


def need(condition, message):
    if not condition:
        raise RuntimeError(message)


def visible_progress():
    return p.visible("Downloading") and any(
        n.get("resource-id", "").endswith("/row_progress") for n in p.ui().iter("node"))


def detail_running():
    return p.field("screen_title") == TITLE and visible_progress() and p.field("soft_right") in (None, "")


def list_running(tab):
    return p.field("screen_title") == "Store" and p.focused() == TITLE and visible_progress() and p.field("soft_right") in (None, "")


def select_fixture(tab):
    p.tab(tab)
    p.go(TITLE)
    need(p.focused() == TITLE, "refusing to act on an unrelated app")


def show_download_from_list(tab, *, try_reentry=False):
    select_fixture(tab)
    p.until("focused list card shows the download and no duplicate action", lambda: list_running(tab))
    # Short OK still means Details, not Install or Update.
    p.key("DPAD_CENTER")
    p.until("reopened details show matching download and no Install/Update action", detail_running)
    if try_reentry:
        # Press the actual right softkey where Install/Update used to be, even though it is blank.
        # The running app remains in progress; no duplicate request and no old busy-error UI.
        p.key("SOFT_RIGHT")
        p.until("blank install softkey leaves the running detail unchanged", detail_running)
        need(downloads.count() == 1, "same-package softkey started another download")
        need(not p.visible("Another install is in progress") and not p.visible("An install is already in progress"),
             "same-package softkey displayed the old retry error")
    p.key("BACK")
    p.until("Back returns to live progress on the list", lambda: list_running(tab))


def restart_ui_during_download(tab):
    # Home hides the Store; the real device owner process keeps the active operation.
    p.store()
    show_download_from_list(tab)
    need(downloads.count() == 1, "screen navigation started another download")


def install_new():
    downloads.arm("1.0")
    select_fixture("New")
    p.key("DPAD_CENTER")
    p.until("new fixture's Install action", lambda: p.field("screen_title") == TITLE and p.field("soft_right") == "Install")
    p.key("SOFT_RIGHT")
    p.until("install is paused inside APK download", downloads.entered.is_set)
    p.until("install detail shows real download progress", detail_running)
    p.key("BACK")
    p.until("Back immediately returns to the app list", lambda: p.field("screen_title") == "Store")
    show_download_from_list("New", try_reentry=True)
    restart_ui_during_download("New")
    # A second app can be picked independently while the first download remains paused.
    p.tab("New"); p.go("Games"); p.key("DPAD_CENTER")
    p.until("second app detail with explicit version choice", lambda: p.field("screen_title") == "Games" and "Choose version…" in p.titles())
    p.pick("Choose version…")
    p.until("versions >= required floor", lambda: {"3.0","2.0"} <= set(p.titles()))
    need("1.0" not in p.titles(), "required floor did not hide older version")
    p.pick("2.0"); p.pick("Install")
    p.until("selected second app version installed while first is paused", lambda:p.version(p.GAMES) == "2.0",90)
    need(not downloads.allow.is_set() and p.version(PKG) != "1.0", "first download was released early")
    print("PASS: another app installs from an eligible historical version while first download remains paused",flush=True)
    p.store()
    downloads.allow.set()
    p.until("APK installed exactly once", lambda: p.version(PKG) == "1.0", 90)
    select_fixture("Installed")
    p.until("installed card leaves progress state", lambda: p.badge(TITLE) == "Installed")
    need(downloads.count() == 1, "new install was downloaded more than once")
    p.install_lock(30)
    print("PASS: install Back, actual list/details progress, Home and reopen, no duplicate, terminal Installed", flush=True)


def update_existing(*, fail):
    downloads.arm("2.0", fail=fail)
    select_fixture("Updates")
    p.until("fixture update action", lambda: p.field("soft_right") == "Update")
    p.key("SOFT_RIGHT")
    p.until("update is paused inside download", downloads.entered.is_set)
    show_download_from_list("Updates", try_reentry=True)
    restart_ui_during_download("Updates")
    downloads.allow.set()
    if fail:
        p.until("failed partial APK reports a terminal failure", lambda: p.visible("Failed") or p.visible("Not installed"), 90)
        p.key("BACK")
        need(p.version(PKG) == "1.0", "partial/unverified APK unexpectedly installed")
        select_fixture("Updates")
        p.until("ordinary Update becomes available after failure", lambda: p.field("soft_right") == "Update")
        print("PASS: failed partial update retained the original and released progress/admission", flush=True)
    else:
        p.until("update installed exact version", lambda: p.version(PKG) == "2.0", 90)
        select_fixture("Installed")
        p.until("updated card leaves progress state", lambda: p.badge(TITLE) == "Installed")
        print("PASS: update Back, list/details and Home progress, terminal correct version", flush=True)
    need(downloads.count() == 1, "update downloaded more than once")
    p.install_lock(30)


def main():
    p.Handler = SlowHandler
    p.OUT.mkdir(exist_ok=True)
    try:
        p.prepare((), slowly=True)
        # The owner harness already has an isolated emulator and runner-signed synthetic fixtures.
        # Only the synthetic ProgressFixture is published during this test.
        p.LIST.clear()
        p.publish(PKG, TITLE, "1.0")
        p.publish(p.GAMES,"Games","1.0")
        p.publish(p.GAMES,"Games","2.0",force=True)
        p.publish(p.GAMES,"Games","3.0")
        p.store()
        p.menu("Check for updates")
        p.until("first fixture catalog refresh", lambda: p.visible("App list updated"), 90)
        install_new()
        p.publish(PKG, TITLE, "2.0")
        p.store()
        p.menu("Check for updates")
        p.until("second fixture catalog refresh", lambda: p.visible("App list updated"), 90)
        update_existing(fail=True)
        update_existing(fail=False)
        p.base.check_crash(p.STORE)
        p.finish()
        print("PASS: Store install and update remain navigable and accurately visible across activity changes.", flush=True)
    finally:
        downloads.allow.set()


if __name__ == "__main__":
    main()
