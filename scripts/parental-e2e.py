"""Parental controls on Android 11 with the Store as the real device owner, a small release list served from this
machine, and small test apps: the block, only in the car, required updates, the password, off and on again, restart."""
import functools
import http.server
import importlib.util
import json
import os
import pathlib
import re
import socket
import subprocess
import threading
import time

spec = importlib.util.spec_from_file_location("base", pathlib.Path(__file__).with_name("android-e2e.py"))
base = importlib.util.module_from_spec(spec)
spec.loader.exec_module(base)
until, key, ui, text, launch, titles = base.until, base.key, base.ui, base.text, base.launch, base.titles

OUT = base.OUT
APPS = pathlib.Path("testapps-out")
STORE = "com.shomer.store"
GAMES, RADIO, MAPS, CAR = "com.shomer.test.games", "com.shomer.test.radio", "com.shomer.test.maps", "com.shomer.aare"
FIRST, SECOND, WRONG = "482915", "730264", "111222"
PORT = 8099
KEEP = """echo $$ > /acct/cgroup.procs
while true; do
  [ "$(getprop init.svc.adbd)" = running ] || { echo "$(date +%T) adbd $(getprop init.svc.adbd): starting it"; setprop ctl.start adbd; }
  sleep 1
done
"""


def host(*cmd):
    try:
        return subprocess.run(cmd, timeout=20, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True).stdout.strip()
    except subprocess.TimeoutExpired:
        return "no answer in 20 s"


# When the Store becomes the phone's owner it has Android stop adbd (ctl.stop, seen in the emulator's own log). The
# emulator's adb link doesn't get over that, even with adbd running again. So after "adb root" the checks talk to
# adbd over the network instead, where a stopped adbd simply closes the connection and a new one can be made.
TCP = "127.0.0.1:5600"
RELAY = """echo $$ > /acct/cgroup.procs
cd /data/local/tmp
while true; do
  rm -f pipe; mkfifo pipe
  toybox nc 10.0.2.2 5701 < pipe | toybox nc 127.0.0.1 5555 > pipe
  sleep 1
done
"""
relayed = False


def relay():
    """The way in when the emulator's own port redirection doesn't reach adbd: the emulator calls out to here."""
    inside = socket.create_server(("0.0.0.0", 5701), backlog=1)
    outside = socket.create_server(("127.0.0.1", 5602))

    def copy(a, b):
        try:
            while data := a.recv(65536):
                b.sendall(data)
        except OSError:
            pass
        for s in (a, b):
            try:
                s.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass

    def serve():
        while True:
            here, _ = outside.accept()
            there, _ = inside.accept()
            for pair in ((here, there), (there, here)):
                threading.Thread(target=copy, args=pair, daemon=True).start()
    threading.Thread(target=serve, daemon=True).start()


def connect(tries=20):
    for _ in range(tries):
        host("adb", "disconnect", TCP)
        host("adb", "connect", TCP)
        if host("adb", "-s", TCP, "shell", "echo ready") == "ready":
            return True
        time.sleep(1.5)
    return False


def over_the_network():
    global TCP, relayed
    print(host("adb", "emu", "redir", "add", "tcp:5600:5555"), flush=True)
    if not connect(3):
        (OUT / "relay.sh").write_text(RELAY)
        adb("push", str(OUT / "relay.sh"), "/data/local/tmp/relay.sh")
        host("adb", "disconnect", TCP)
        relay()
        shell("setsid nohup sh /data/local/tmp/relay.sh >/dev/null 2>&1 </dev/null &")
        TCP, relayed = "127.0.0.1:5602", True
        if not connect(6):
            raise RuntimeError("adbd can't be reached over the network either")
    os.environ["ANDROID_SERIAL"] = TCP
    ok(f"adb over the network ({'the relay' if relayed else 'the emulator redirection'})")


def reconnect(args):
    """adb gave no answer. Says whether Android itself still runs, by ways that need no adbd (the emulator's own
    console and its log written on this side), and then makes a new connection."""
    print(f"NO ANSWER: adb {args}\n  adb devices: {host('adb', 'devices')}", flush=True)
    print(f"  picture by the emulator's console: {host('adb', '-s', 'emulator-5554', 'emu', 'screenrecord', 'screenshot', str(OUT.resolve()))}", flush=True)
    log = pathlib.Path("smoke-out/guest-logcat.txt")
    if log.exists():
        print("  the end of Android's own log:", flush=True)
        print("\n".join("    " + x for x in log.read_text(errors="replace").splitlines()[-12:]), flush=True)
    if not connect():
        raise RuntimeError(f"adb gave no answer to {args} and could not connect again")
    print("  connected again: " + host("adb", "shell", "uptime; tail -3 /data/local/tmp/keep.log"), flush=True)


def adb(*args, check=True, wait=60):
    """The Store turns USB debugging off as it should; a root loop on the emulator starts adbd again, so try again."""
    for attempt in range(12):
        try:
            r = subprocess.run(["adb", *args], timeout=wait, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        except subprocess.TimeoutExpired:
            if attempt >= 2:
                raise
            reconnect(args)
            continue
        if r.returncode and re.search(r"device offline|no devices|device '.*' not found$|error: closed|device still", r.stdout.strip()):
            connect() if os.environ.get("ANDROID_SERIAL") == TCP else time.sleep(2)
            continue
        if check and r.returncode:
            raise RuntimeError(f"{args}: {r.stdout}")
        return r.stdout
    raise RuntimeError(f"adb did not come back for {args}")


base.adb = adb


def shell(cmd, check=False, wait=60):
    return adb("shell", cmd, check=check, wait=wait)


def shot(name):
    base.shot("parental-" + name)


def ok(what):
    print("PASS:", what, flush=True)


def need(condition, what):
    if not condition:
        raise RuntimeError("FAILED: " + what)
    ok(what)


# ---- the release list --------------------------------------------------------------------------------------

LIST = []


def publish(pkg, name, version, force=False):
    f = APPS / f"{pkg}-{version}.apk"
    LIST.insert(0, {
        "tag_name": f"{pkg}-{version}", "name": name + (" [force]" if force else ""), "draft": False,
        "body": f"{name} {version} (versionCode {version[0]}).\n\nA test app.\n\n- Faster start.\n- Bigger text in the list.\n",
        "assets": [{"name": f.name, "size": f.stat().st_size, "browser_download_url": f"http://10.0.2.2:{PORT}/{f.name}"}],
    })


class Handler(http.server.SimpleHTTPRequestHandler):
    def do_GET(self):
        if self.path.startswith("/repos/"):
            page = re.search(r"[?&]page=(\d+)", self.path)
            data = json.dumps(LIST if not page or page.group(1) == "1" else []).encode()
            self.send_response(200)
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
        else:
            super().do_GET()

    def log_message(self, *args):
        pass


# ---- the screen --------------------------------------------------------------------------------------------

def focused():
    """The title of the row with the ring."""
    for node in ui().iter("node"):
        if node.get("focused") == "true" and node.get("package") == STORE:
            for child in node.iter("node"):
                if child.get("resource-id", "").endswith("/row_title"):
                    return text(child)
    return None


def field(name):
    for n in ui().iter("node"):
        if n.get("resource-id", "").endswith("/" + name):
            return text(n)
    return None


def visible(part):
    return any(part in text(n) for n in ui().iter("node"))


def badge(title):
    for node in ui().iter("node"):
        kids = list(node.iter("node"))
        if node.get("focusable") == "true" and any(k.get("resource-id", "").endswith("/row_title") and text(k) == title for k in kids):
            return next((text(k) for k in kids if k.get("resource-id", "").endswith("/row_badge")), None)
    return None


def go(label):
    """Moves the ring to the row with exactly this name, down first and then up."""
    until(f"rows for {label}", titles)
    time.sleep(0.6)
    for direction in ("DPAD_DOWN", "DPAD_UP"):
        last = 0
        before = None
        while last < 2:
            now = focused()
            if now == label:
                return
            last = last + 1 if now == before else 0
            before = now
            key(direction)
            time.sleep(0.25)
    shot("row-not-found")
    raise RuntimeError(f"No row {label!r}; on screen {titles()}")


def pick(label):
    go(label)
    key("DPAD_CENTER")
    time.sleep(0.8)


def menu(label):
    key("SOFT_LEFT")
    until("the menu", lambda: field("soft_left") == "Close")
    pick(label)


def store():
    key("HOME")
    time.sleep(1)
    launch(STORE + "/.MainActivity")
    until("the Store's list", lambda: field("screen_title") == "Store" and len(titles()) > 0)
    time.sleep(2)


def enter(password):
    until("the password field", lambda: field("password_note") is not None or any(
        n.get("resource-id", "").endswith("/password_field") for n in ui().iter("node")))
    adb("shell", "input", "text", password)
    key("SOFT_RIGHT")
    time.sleep(2.5)


def open_controls(password=None):
    store()
    menu("Parental controls")
    if password:
        enter(password)
        until("the list of apps", lambda: "Parental controls" in titles() and len(titles()) > 1)
        time.sleep(1)


def switch(on):
    pick("Parental controls")
    if not on:
        until("the question", lambda: visible("Turn off parental controls?"))
        pick("Turn off")
    until("the switch", lambda: badge("Parental controls") == ("On" if on else "Off"))
    time.sleep(2)


def choose(name, choice, chip):
    pick(name)
    until("the three choices", lambda: "Only in the car" in titles())
    pick(choice)
    until(f"{name} is {chip}", lambda: badge(name) == chip)


# ---- the phone --------------------------------------------------------------------------------------------

def hidden(pkg):
    return "hidden=true" in shell(f"dumpsys package {pkg} | grep 'User 0:'")


def version(pkg):
    m = re.search(r"versionName=(\S+)", shell(f"dumpsys package {pkg}"))
    return m.group(1) if m else None


def notified(pkg):
    return f"pkg={pkg} " in shell("dumpsys notification --noredact")


def in_launcher(pkg):
    return pkg in shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER")


def opens(pkg):
    """How often the app says it was opened when started now, or 0 when Android won't start it."""
    shell(f"am force-stop {pkg}")
    shell("logcat -c")
    answer = shell(f"am start -W -n {pkg}/com.shomer.test.Main")
    time.sleep(1)
    m = re.search(re.escape(pkg) + r" opened (\d+)", shell("logcat -d -s ShomerTest:I"))
    key("HOME")
    return int(m.group(1)) if m and "Error" not in answer else 0


def blocked(pkg, why):
    until(f"{pkg} hidden", lambda: hidden(pkg), 30)
    need(not in_launcher(pkg), f"{why}: not among the launcher's apps")
    need(not notified(pkg), f"{why}: no notifications")
    need(opens(pkg) == 0, f"{why}: Android won't start it")


counter = 0


def car(method, app=""):
    global counter
    counter += 1
    shell(f"am start -n {CAR}/com.shomer.test.Main --es method {method} --es id n{counter} " + (f"--es app {app}" if app else ""))
    line = []

    def answered():
        found = re.search(rf"car n{counter} (.*)", shell("logcat -d -s ShomerTest:I"))
        line[:] = [found.group(1)] if found else []
        return found
    until("the Car app's answer", answered, 20)
    return line[0]


def prepare(names):
    """The release list, the Store as device owner, and the given test apps, on a screen the phone's size."""
    base.disposable_emulator()
    LIST.extend(r for r in json.loads((APPS / "releases.json").read_text())
                if not r["tag_name"].startswith(("com.shomer.test.", STORE + "-", CAR + "-")))
    server = http.server.ThreadingHTTPServer(("0.0.0.0", PORT), functools.partial(Handler, directory=str(APPS)))
    threading.Thread(target=server.serve_forever, daemon=True).start()

    adb("root")
    time.sleep(4)
    adb("wait-for-device")
    base.install_exact("app/build/outputs/apk/debug")
    for name in names:
        need("Success" in adb("install", str(APPS / f"{name}.apk")), f"{name} put on the phone")
    shell("wm size 240x320; wm density 160; settings put system screen_off_timeout 1800000")
    # The phone has keys, no keyboard on the screen.
    for ime in shell("ime list -s").split():
        shell(f"ime disable {ime}")
    publish(RADIO, "Radio", "2.0")

    (OUT / "keep.sh").write_text(KEEP)
    adb("push", str(OUT / "keep.sh"), "/data/local/tmp/keep.sh")
    shell("setsid nohup sh /data/local/tmp/keep.sh >/data/local/tmp/keep.log 2>&1 </dev/null &")
    time.sleep(2)
    over_the_network()
    result = shell(f"dpm set-device-owner {STORE}/.core.AdminReceiver", wait=25)
    print(result, flush=True)
    time.sleep(8)
    need(STORE in shell("dumpsys device_policy | grep -A4 'Device Owner'"), "the Store is device owner")
    until("installs are locked", lambda: "no_install_apps" in shell("dumpsys user"), 30)


def first_password():
    """The first opening of parental controls: the password typed twice, then the list."""
    open_controls()
    until("the new password", lambda: visible("New password"))
    enter(FIRST)
    enter(FIRST)
    until("the explanation", lambda: visible("How it works"))
    key("BACK")
    until("the list", lambda: badge("Parental controls") == "Off")


def restart():
    shell("setprop sys.boot_completed 0; stop; sleep 2; start")
    until("Android is up again", lambda: shell("getprop sys.boot_completed").strip() == "1", 180)
    time.sleep(15)
    key("WAKEUP")
    shell("wm dismiss-keyguard")


def main():
    prepare((f"{GAMES}-1.0", f"{RADIO}-1.0", f"{MAPS}-1.0", f"{CAR}-9.9"))
    for pkg in (GAMES, RADIO, MAPS):
        need(opens(pkg) == 1, f"{pkg} opens before any block")
        need(notified(pkg), f"{pkg} has a notification")

    # ---- the look
    store()
    until("the published list", lambda: badge("Radio") == "Update", 60)
    shot("01-updates")
    key("DPAD_RIGHT")
    time.sleep(1.5)
    need({"Games", "Maps", "Radio"} <= set(titles() + [focused()]) or "Games" in titles(), "Installed lists the test apps")
    shot("02-installed")
    key("DPAD_RIGHT")
    time.sleep(1.5)
    need(visible("New ") and "Games" not in titles(), "New has a count and nothing that is installed")
    shot("03-new")
    key("DPAD_CENTER")
    until("an app page", lambda: field("soft_left") == "Options")
    shot("04-new-app-page")
    key("BACK")
    key("DPAD_RIGHT")
    time.sleep(1.5)
    pick("Radio")
    until("Radio's page", lambda: field("screen_title") == "Radio" and field("soft_right") == "Update")
    shot("05-update-page")
    key("SOFT_LEFT")
    time.sleep(1)
    shot("06-options")
    key("BACK", "BACK")
    key("SOFT_LEFT")
    time.sleep(1)
    shot("07-menu")
    key("BACK")

    # ---- the first password, typed twice
    open_controls()
    until("the new password", lambda: visible("New password"))
    shot("10-new-password")
    enter("12")
    need(visible("Too short"), "a short password is refused")
    key("DEL", "DEL")
    enter(FIRST)
    enter(WRONG)
    need(visible("They were not the same."), "two different passwords are refused")
    enter(FIRST)
    enter(FIRST)
    until("the explanation", lambda: visible("How it works"))
    shot("11-how-it-works")
    key("BACK")
    until("the list", lambda: badge("Parental controls") == "Off")
    need("Store" not in titles() and "Car" not in titles(), "the Store and Car are not offered for blocking")
    choose("Games", "Blocked", "Blocked")
    choose("Maps", "Only in the car", "Car only")
    need(not hidden(GAMES) and not hidden(MAPS), "choices alone block nothing while the controls are off")
    shot("12-choices-off")
    switch(True)
    shot("13-on")

    # ---- blocked
    blocked(GAMES, "Blocked")
    blocked(MAPS, "Only in the car")
    need(opens(RADIO) == 2, "an allowed app still opens")

    # ---- installs and updates are off
    store()
    shot("20-store-while-on")
    need(visible("Parental controls are on"), "the Store says so on its first screen")
    seen = set()
    for _ in range(3):
        for _ in range(4):
            seen.update(titles())
            key("DPAD_DOWN")
        key("DPAD_RIGHT")
        time.sleep(1.5)
    need(not {"Games", "Maps"} & seen, "blocked apps are in no tab of the Store")
    store()
    while not visible("Updates"):
        key("DPAD_LEFT")
    pick("Radio")
    until("Radio's page", lambda: field("screen_title") == "Radio")
    time.sleep(1)
    need("Update is off" in titles() and field("soft_right") != "Update", "Radio's page has no Update and says why")
    shot("21-update-off")
    store()
    menu("Install from file")
    until("the reason", lambda: visible("Installing is off"))
    shot("22-file-off")
    adb("push", str(APPS / f"{RADIO}-2.0.apk"), "/data/local/tmp/radio.apk")
    need("Success" not in shell("pm install -r /data/local/tmp/radio.apk") and version(RADIO) == "1.0", "an install around the Store is refused")

    # ---- a required update goes through, and does not unblock
    publish(GAMES, "Games", "2.0", force=True)
    shell(f"cmd jobscheduler run -f {STORE} 3001")
    until("the required update of a blocked app", lambda: version(GAMES) == "2.0", 90)
    time.sleep(3)
    blocked(GAMES, "Blocked, after its required update")
    need(version(RADIO) == "1.0", "the ordinary update stayed out")

    # ---- the car
    denied = shell("content call --uri content://com.shomer.store.parental --method list")
    need("Not allowed" in denied or "SecurityException" in denied, "nobody else may ask the Store about it")
    answer = car("car_open", GAMES)
    need("ok=false" in answer and "start=false" in answer, "the car cannot open a blocked app")
    answer = car("car_open", MAPS)
    need("ok=true" in answer and "start=true" in answer, "the car opens an only-in-the-car app")
    time.sleep(2)
    need(not hidden(MAPS), "it is let out while the car shows it")
    car("car_closed")
    blocked(MAPS, "Only in the car, after the car closed")
    car("car_open", MAPS)
    need(not hidden(MAPS), "let out again")
    key("HOME")
    shell(f"kill -9 $(pidof {CAR})")
    blocked(MAPS, "Only in the car, after the Car app died")

    # ---- the password
    open_controls()
    until("the password", lambda: visible("Parental controls password"))
    need("Games" not in titles(), "nothing shows before the password")
    shot("30-password")
    enter(WRONG)
    need(visible("Wrong password."), "a wrong password is refused")
    shot("31-wrong")
    for _ in range(4):
        enter(WRONG)
    need(visible("Too many wrong tries"), "five wrong tries make you wait")
    shot("32-wait")
    enter(FIRST)
    need(visible("Too many wrong tries"), "even the right one has to wait")
    until("the wait is over", lambda: not visible("Too many wrong tries"), 60)
    key(*["DEL"] * 12)
    enter(FIRST)
    until("the list", lambda: badge("Parental controls") == "On")
    ok("the right password opens it")
    key("HOME")
    launch(STORE + "/.MainActivity")
    time.sleep(2)
    need("Parental controls" not in titles(), "leaving closes it")

    # ---- changing the password
    open_controls(FIRST)
    menu("Change password")
    enter(WRONG)
    need(visible("Wrong password."), "changing needs the present password")
    enter(FIRST)
    until("the new password", lambda: visible("New password"))
    enter(SECOND)
    enter(SECOND)
    until("back in the list", lambda: badge("Parental controls") == "On")
    open_controls()
    enter(FIRST)
    need(visible("Wrong password."), "the old password is gone")
    enter(SECOND)
    until("the list", lambda: badge("Parental controls") == "On")
    ok("the new password works")

    # ---- uninstalling
    need("Success" not in shell(f"pm uninstall {RADIO}"), "an uninstall around the password is refused")
    store()
    while not any(t in titles() for t in ("Radio",)):
        key("DPAD_LEFT")
        time.sleep(1.5)
    pick("Radio")
    until("Radio's page", lambda: field("screen_title") == "Radio")
    time.sleep(1)
    menu("Uninstall")
    pick("Uninstall")
    until("the password", lambda: visible("Parental controls password"))
    shot("40-uninstall-password")
    key("SOFT_LEFT")
    time.sleep(1)
    need(version(RADIO) == "1.0", "without the password it stays")

    # ---- Android starts again
    restart()
    blocked(GAMES, "Blocked, after Android started again")
    blocked(MAPS, "Only in the car, after Android started again")

    # ---- off, and on again
    open_controls(SECOND)
    need(badge("Games") == "Blocked" and badge("Maps") == "Car only", "the choices are still there")
    switch(False)
    shot("50-off-again")
    need(badge("Games") == "Blocked" and badge("Maps") == "Car only", "off keeps the choices")
    need(opens(GAMES) == 2, "off: the blocked app opens and has its data")
    need(opens(MAPS) >= 2, "off: the only-in-the-car app opens and has its data")
    need(in_launcher(GAMES) and in_launcher(MAPS), "off: both are back among the launcher's apps")
    store()
    until("Radio's update", lambda: badge("Radio") == "Update", 60)
    go("Radio")
    need(field("soft_right") == "Update", "off: Update is there")
    key("SOFT_RIGHT")
    time.sleep(0.5)
    shot("51-updating")
    until("Radio 2.0", lambda: version(RADIO) == "2.0", 60)
    ok("off: the update installs")
    open_controls(SECOND)
    switch(True)
    blocked(GAMES, "On again: Blocked")
    blocked(MAPS, "On again: Only in the car")
    open_controls(SECOND)
    choose("Games", "Allowed", "Allowed")
    need(opens(GAMES) == 3, "allowing one app opens it, data kept")
    blocked(MAPS, "the other stays blocked")

    prefs = shell(f"cat /data/data/{STORE}/shared_prefs/*.xml")
    need(FIRST not in prefs and SECOND not in prefs, "no password in the Store's files")
    need("hash" in prefs, "only its hash")
    log = shell("logcat -d")
    need(FIRST not in log and SECOND not in log, "no password in the log")
    for pkg in (STORE, GAMES, CAR):
        base.check_crash(pkg)
    print("PASS: parental controls.")


if __name__ == "__main__":
    OUT.mkdir(exist_ok=True)
    try:
        main()
    except Exception:
        try:
            base.shot("parental-failed")
            (OUT / "parental-logcat.txt").write_text(adb("logcat", "-d", check=False), encoding="utf-8")
        except Exception as e:
            print("no diagnostics:", e)
        raise
