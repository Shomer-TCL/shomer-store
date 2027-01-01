"""Parental controls on Android 11 with the Store as the real device owner, a small release list served from this
machine, and small test apps: the block, only in the car, required updates, the password, off and on again, restart."""
import contextlib
import functools
import http.server
import importlib.util
import json
import pathlib
import re
import subprocess
import sys
import threading
import time
import traceback
import xml.etree.ElementTree as ET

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


def host(*cmd):
    try:
        return subprocess.run(cmd, timeout=20, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True).stdout.strip()
    except subprocess.TimeoutExpired:
        return "no answer in 20 s"


# When the Store becomes the phone's owner it has Android stop adbd (part of the install lock; Android's own log shows
# it), and the emulator's adb link doesn't get over that. So once "adb root" has started it, a small root program inside
# the emulator (testapps/Agent.java) fetches the commands from here itself, and adb isn't needed any more. Only these checks have it.
agent = None


class Agent:
    def __init__(self):
        self.lock, self.last = threading.Condition(), 0
        self.waiting, self.answers = None, {}
        me = self

        class Talk(http.server.BaseHTTPRequestHandler):
            def reply(self, data=b"", code=200, **headers):
                self.send_response(code)
                for k, v in headers.items():
                    self.send_header(k.replace("_", "-"), v)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def do_GET(self):
                with me.lock:
                    me.lock.wait_for(lambda: me.waiting, 20)
                    job = me.waiting
                    if job:
                        self.reply(job[1], X_Id=str(job[0]))
                    else:
                        self.reply()

            def do_POST(self):
                data = self.rfile.read(int(self.headers["Content-Length"]))
                m = re.search(r"id=(\d+)&rc=(\d+)", self.path)
                with me.lock:
                    me.answers[int(m[1])] = (int(m[2]), data)
                    if me.waiting and me.waiting[0] == int(m[1]):
                        me.waiting = None
                    me.lock.notify_all()
                self.reply()

            def log_message(self, *args):
                pass
        threading.Thread(target=http.server.ThreadingHTTPServer(("0.0.0.0", 5701), Talk).serve_forever, daemon=True).start()

    def ask(self, job, wait):
        with self.lock:
            self.last += 1
            n = self.last
            self.waiting = (n, job)
            self.lock.notify_all()
            if not self.lock.wait_for(lambda: n in self.answers, wait):
                self.waiting = None
                raise subprocess.TimeoutExpired(str(job[:200]), wait)
            return self.answers.pop(n)

    def run(self, cmd, wait):
        rc, data = self.ask(cmd.encode(), wait)
        return rc, data.decode(errors="replace")

    def adb(self, args, wait):
        """The few adb commands the checks use after the start."""
        what, rest = args[0], args[1:]
        if what in ("shell", "exec-out"):
            return self.run(" ".join(rest), wait)
        if what == "logcat":
            return self.run("logcat " + " ".join(f"'{a}'" for a in rest), wait)
        if what == "push":
            rc, data = self.ask(f"PUSH {rest[1]}\n".encode() + pathlib.Path(rest[0]).read_bytes(), wait)
            return rc, data.decode(errors="replace")
        if what == "pull":
            rc, data = self.ask(f"PULL {rest[0]}".encode(), wait)
            if rc:
                return rc, data.decode(errors="replace")
            pathlib.Path(rest[1]).write_bytes(data)
            return 0, ""
        raise ValueError(f"not without adb: {args}")


def host(*cmd):
    try:
        return subprocess.run(cmd, timeout=20, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True).stdout.strip()
    except subprocess.TimeoutExpired:
        return "no answer in 20 s"


def without_adb():
    global agent
    adb("push", str(APPS / "agent.jar"), "/data/local/tmp/agent.jar")
    new = Agent()
    shell("setsid nohup sh -c 'echo $$ > /acct/cgroup.procs; CLASSPATH=/data/local/tmp/agent.jar exec app_process /system/bin "
          "com.shomer.test.Agent' >/data/local/tmp/agent.log 2>&1 </dev/null &")
    try:
        rc, out = new.run("echo ready; id -u", 45)
    except subprocess.TimeoutExpired:
        print(shell("cat /data/local/tmp/agent.log; ls -l /data/local/tmp; ps -ef | grep -i agent; ip addr; ip route show table all; "
                    "logcat -d -t 80"), flush=True)
        raise
    need(out.split() == ["ready", "0"], "the emulator fetches its commands itself, without adb")
    agent = new


def no_answer(args):
    """Says whether Android itself still runs, by the emulator's own console and the log written on this side."""
    print(f"NO ANSWER: {args}", flush=True)
    print(f"  a picture by the emulator's console: {host('adb', '-s', 'emulator-5554', 'emu', 'screenrecord', 'screenshot', str(OUT.resolve()))}", flush=True)
    log = pathlib.Path("smoke-out/guest-logcat.txt")
    if log.exists():
        print("  the end of Android's own log:", flush=True)
        print("\n".join("    " + x for x in log.read_text(errors="replace").splitlines()[-15:]), flush=True)


def adb(*args, check=True, wait=90):
    try:
        if agent:
            code, out = agent.adb(args, wait)
        else:
            r = subprocess.run(["adb", *args], timeout=wait, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
            code, out = r.returncode, r.stdout
    except subprocess.TimeoutExpired:
        no_answer(args)
        raise
    if check and code:
        raise RuntimeError(f"{args}: {out}")
    return out


base.adb = adb


def shell(cmd, check=False, wait=90):
    # `am start -W` waits without an end for a page that never comes, and the commands run one by one
    cmd = re.sub(r"(?<!timeout 40 )\bam start -W\b", "timeout 40 am start -W", cmd)
    return adb("shell", cmd, check=check, wait=wait)


def shot(name):
    base.shot("parental-" + name)


def ok(what):
    print("PASS:", what, flush=True)


failures = []


def fail(what):
    print("FAILED:", what, flush=True)
    failures.append(what)
    if len(failures) <= 25:
        try:
            base.shot(f"failed-{len(failures)}")
            (OUT / f"failed-{len(failures)}.xml").write_text(ET.tostring(ui(), encoding="unicode"), encoding="utf-8")
        except Exception as e:
            print("no picture:", e, flush=True)


def need(condition, what):
    """A check that fails is told at the end; the ones after it still run."""
    ok(what) if condition else fail(what)


@contextlib.contextmanager
def part(name):
    """A part that can't go on doesn't stop the parts after it."""
    print("----", name, flush=True)
    try:
        yield
    except Exception as e:
        where = traceback.extract_tb(e.__traceback__)
        fail(f"{name}: {e} ({', '.join(str(f.lineno) for f in where if f.name in ('main', 'kept_off'))})")


def finish():
    if failures:
        raise RuntimeError(f"{len(failures)} failed:\n  " + "\n  ".join(failures))


# ---- the release list --------------------------------------------------------------------------------------

LIST = []


def publish(pkg, name, version, force=False):
    f = APPS / f"{pkg}-{version}.apk"
    LIST.insert(0, {
        "tag_name": f"{pkg}-{version}", "name": name + (" [force]" if force else ""), "draft": False,
        "body": f"{name} {version} (versionCode {version[0]}).\n\nA test app.\n\n- Faster start.\n- Bigger text in the list.\n",
        "assets": [{"name": f.name, "size": f.stat().st_size, "digest": "sha256:" + __import__("hashlib").sha256(f.read_bytes()).hexdigest(), "browser_download_url": f"http://10.0.2.2:{PORT}/{f.name}"}],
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
    """The small word at the end of the row with this name. The list itself can take the focus too and holds
    every row, so a row is the one with a single name in it."""
    for node in ui().iter("node"):
        kids = list(node.iter("node"))
        names = [text(k) for k in kids if k.get("resource-id", "").endswith("/row_title")]
        if node.get("focusable") == "true" and names == [title]:
            return next((text(k) for k in kids if k.get("resource-id", "").endswith("/row_badge")), None)
    return None


def state(title):
    """The badge of a row that may be further down the list: the ring goes there first."""
    go(title)
    return badge(title)


def lock():
    """What the Store has written down about wrong tries: how many, and the wait in seconds. While the wait is
    counted down on the screen nothing can read that screen (the reader needs a second without a change)."""
    saved = shell(f"cat /data/data/{STORE}/shared_prefs/parental_lock.xml")
    if "hash" not in saved:
        raise RuntimeError("No saved password found")
    fails, wait = (re.search(rf'name="{k}" value="(\d+)"', saved) for k in ("fails", "wait"))
    return int(fails.group(1)) if fails else 0, int(wait.group(1)) // 1000 if wait else 0


def type_blind(password):
    """The password typed without looking at the screen first (see lock)."""
    adb("shell", "input", "text", password)
    key("SOFT_RIGHT")
    time.sleep(2.5)


def wait_over(seconds):
    until("the wait is over", lambda: visible("Parental controls password") and not visible("Too many wrong tries"), seconds)


def visible_tabs():
    bar = next((n for n in ui().iter("node")
                if n.get("resource-id", "").endswith("/screen_tabs")), None)
    if bar is None:
        return []
    return [(text(n).split(" ")[0], n.get("selected") == "true")
            for n in bar.iter("node") if re.fullmatch(r"(Updates|Installed|New)( \d+)?", text(n))]


def tab(name):
    for _ in range(4):
        if any(n.get("selected") == "true" and re.fullmatch(name + r"( \d+)?", text(n)) for n in ui().iter("node")):
            return
        key("DPAD_RIGHT")
        time.sleep(1.5)
    raise RuntimeError(f"No tab {name}")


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


def choose(name, choice, chip, car=True):
    """[car]: whether this app can also be "Only in the car". Messages, Camera and Car can't."""
    pick(name)
    until("the choices", lambda: {"Allowed", "Blocked"} <= set(titles()))
    offered = [t for t in titles() if t in ("Allowed", "Blocked", "Only in the car")]
    need(offered == ["Allowed", "Blocked", "Only in the car"][:3 if car else 2], f"{name} can be: {', '.join(offered)}")
    pick(choice)
    until(f"{name} is {chip}", lambda: badge(name) == chip)
    need(focused() == name, f"after the choice the ring is still on {name}")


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
    shell("logcat -b main -c")
    answer = shell(f"am start -W -n {pkg}/com.shomer.test.Main")
    time.sleep(1)
    m = re.search(re.escape(pkg) + r" opened (\d+)", shell("logcat -d -s ShomerTest:I"))
    key("HOME")
    return int(m.group(1)) if m and "Error" not in answer else 0


def controls_on():
    """The switch as the Store has saved it."""
    saved = re.search(r'name="on" value="(true|false)"', shell(f"cat /data/data/{STORE}/shared_prefs/parental.xml"))
    return bool(saved) and saved.group(1) == "true"


def while_on(why):
    """Anything 'blocked' or 'refused' means something only with the switch on."""
    if not controls_on():
        raise RuntimeError(f"{why}: the switch is OFF, so this would prove nothing")


def while_off(why):
    if controls_on():
        raise RuntimeError(f"{why}: the switch is ON, so this would prove nothing")


def update_off(name):
    """The Store's own page of an app with an update, while the controls are on."""
    while_on(f"{name}'s page")
    store()
    tab("Installed")
    pick(name)
    until(f"{name}'s page", lambda: field("screen_title") == name)
    time.sleep(1)
    need("Update is off" in titles() and field("soft_right") != "Update", f"on: {name}'s page has no Update and says why")


def update_works(name, pkg, version_name):
    """The same page's one key, while they are off."""
    while_off(f"{name}'s update")
    store()
    tab("Updates")
    until(f"{name}'s update", lambda: badge(name) == "Update", 60)
    go(name)
    need(field("soft_right") == "Update", "off: Update is there")
    key("SOFT_RIGHT")
    time.sleep(0.5)
    shot("51-updating")
    until(f"{name} {version_name}", lambda: version(pkg) == version_name, 60)
    ok("off: the update installs from the Store")


# ---- a held key --------------------------------------------------------------------------------------------

KEYS = {"UP": (103, 19), "DOWN": (108, 20), "OK": (28, 66)}
keypad = ""


def hold(name, seconds, repeats):
    """Holds a key down. With [repeats] through the keypad's own driver, so Android sends its repeats; without,
    one bare down and, later, one up."""
    global keypad
    scan, code = KEYS[name]
    if repeats:
        if not keypad:
            blocks = re.split(r"(?m)^add device \d+: ", shell("getevent -lp 2>/dev/null"))
            keypad = next(b.split()[0] for b in blocks if "KEY_DOWN " in b and "KEY_ENTER " in b)
        shell(f"sendevent {keypad} 1 {scan} 1; sendevent {keypad} 0 0 0; sleep {seconds}; "
              f"sendevent {keypad} 1 {scan} 0; sendevent {keypad} 0 0 0", check=True)
    else:
        code, out = agent.ask(f"HOLD {code} {int(seconds * 1000)}".encode(), 60)
        if code:
            raise RuntimeError(f"HOLD: {out}")
    time.sleep(0.3)


def held_keys():
    while_off("the long list")
    store()
    menu("Show system apps")
    time.sleep(3)
    tab("Installed")
    hold("UP", 8, False)
    order = titles()
    names = [focused()]
    need(names[0] == order[0], "held up: stops on the first row")
    for _ in range(20):
        key("DPAD_DOWN")
        time.sleep(0.25)
        names.append(focused())
    print("rows:", names, flush=True)
    need(names[:3] == order[:3], "a press is one row")
    for repeats in (False, True):
        how = "with Android's own repeats" if repeats else "without any repeats"
        hold("UP", 5, repeats)
        need(focused() == names[0], f"held up {how}: stops on the first row, in the same tab")
        hold("DOWN", 0.1, repeats)
        need(focused() == names[1], f"a short press {how} is one row")
        hold("UP", 0.1, repeats)
        hold("DOWN", 2, repeats)
        if not repeats:
            shot("08-held")
        there = focused()
        time.sleep(1.2)
        need(focused() == there, f"let go {how}: stops at once")
        rows = names.index(there) if there in names else None
        need(rows is not None and 7 <= rows <= 14, f"held down for 2 seconds {how}: {rows} rows (12 by the clock)")
    # Only a key that Android repeats opens a row's options, so the two ways above really are two.
    hold("OK", 1, True)
    need(field("soft_left") == "Close", "the keypad's own key is repeated by Android")
    key("BACK")
    time.sleep(1)
    key("SOFT_LEFT")
    until("the menu", lambda: field("soft_left") == "Close")
    hold("DOWN", 3, True)
    need(focused() == "About", "the menu: held down goes to the last row and stays")
    hold("UP", 3, True)
    need(focused() == titles()[0], "the menu: held up goes to the first row and stays")
    key("BACK")
    menu("Hide system apps")
    time.sleep(2)
    tab("New")
    new = titles()
    need(visible("New ") and len(new) > 3 and "Games" not in new, "the New tab has a list to go through")
    hold("DOWN", 1.3, True)
    need(focused() not in new[:3], "held down goes through the New tab too")


def blocked(pkg, why):
    while_on(why)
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


def keyboard_state():
    """The keyboards Android has enabled, whether it says one is open, and whether one's window is drawn."""
    enabled = shell("settings get secure enabled_input_methods").strip()
    enabled = "" if enabled == "null" else enabled
    asked = re.findall(r"mInputShown=(\w+)", shell("dumpsys input_method"))
    windows = re.split(r"\n  Window #\d+ ", shell("dumpsys window windows"))
    drawn = [w for w in windows if re.match(r"Window\{\S+ u\d+ InputMethod\}", w) and "isVisible=true" in w]
    return {"listed": shell("ime list -s").split(), "enabled": enabled, "open": asked == ["true"], "drawn": bool(drawn)}


def keyboard_shown():
    state = keyboard_state()
    return state["open"] and state["drawn"]


def keyboards(what, change, right, seconds=60):
    """Changes the keyboards until Android has it so and keeps it for 3 seconds: soon after a start it can still go
    over its list and turn its own on again. Says what it saw when that never comes."""
    tries, seen = 0, []

    def so():
        nonlocal tries
        if not right(keyboard_state()):
            tries += 1
            shell(change)
            time.sleep(1)
        state = keyboard_state()
        if right(state):
            time.sleep(3)
            state = keyboard_state()
        seen.append(state)
        return right(state)
    try:
        until(what, so, seconds)
    except RuntimeError as e:
        raise RuntimeError(f"{e}; tries: {tries}; seen: {seen[-3:]}") from None
    print(f"{what}, after {tries} tries: {seen[-1]}", flush=True)


def keyboards_off():
    """The phone has keys, no keyboard on the screen. Android turns its own on again when it starts and finds none.
    The "ime" command can't be used: with the Store as owner Android refuses it (debugging features are off), so
    this root shell writes the settings Android itself keeps and follows. The enabled ones go first, or it would
    choose one of them again."""
    keyboards("no keyboard on the screen",
              "settings delete secure enabled_input_methods; settings delete secure default_input_method",
              lambda now: not now["listed"] and not now["enabled"] and not now["open"] and not now["drawn"])


def keyboard_on():
    ime = next(i for i in shell("ime list -a -s").split() if "inputmethod.latin" in i)
    keyboards("the keyboard is on",
              f"settings put secure show_ime_with_hard_keyboard 1; settings put secure enabled_input_methods {ime}; "
              f"settings put secure default_input_method {ime}",
              lambda now: now["listed"] == [ime])


def install_lock(seconds):
    """Waits for the install lock. When it doesn't come, keeps what tells why: what Android still has to deliver,
    what the Store's threads are doing, and who Android thinks the owner is."""
    try:
        until("installs are locked", lambda: "no_install_apps" in shell("dumpsys user"), seconds)
    except RuntimeError:
        for name, cmd in {
            "broadcasts": "dumpsys activity broadcasts",
            "threads": f"kill -3 $(pidof {STORE}); sleep 4; cat /data/anr/$(ls -t /data/anr | head -1)",
            "device-policy": "dumpsys device_policy; dumpsys user",
            "store": f"dumpsys activity processes {STORE}; dumpsys activity services {STORE}; dumpsys alarm | grep -B2 -A4 {STORE}",
        }.items():
            try:
                (OUT / f"not-locked-{name}.txt").write_text(shell(cmd), encoding="utf-8")
            except Exception as e:
                print(f"no {name}:", e, flush=True)
        print("not locked; the reasons are in not-locked-*.txt. The owner:",
              shell("dumpsys device_policy | grep -A4 'Device Owner'"), flush=True)
        raise


def own_the_phone(slowly=False):
    """Makes the Store the phone's owner. Android does it in two steps: the Store becomes an admin and is told so, and
    then it becomes the owner. "dpm" does both within milliseconds, so the Store sees itself as owner or not, by
    chance. Slowly: the Store has looked, and was not the owner yet, before it becomes the owner."""
    admin = f"{STORE}/{STORE}.core.AdminReceiver"
    if not slowly:
        print(shell(f"dpm set-device-owner {admin}"), flush=True)
        return
    for step in ("ADMIN", "OWNER"):
        rc, out = agent.ask(f"{step} {admin}".encode(), 60)
        need(rc == 0, f"the Store becomes the phone's {step.lower()} {out.decode(errors='replace')}")
        if step == "ADMIN":
            until("the Store runs", lambda: shell(f"pidof {STORE}").strip(), 30)
            time.sleep(8)
            need("no_install_apps" not in shell("dumpsys user"), "an admin that is not the owner can't lock installs yet")


def prepare(names, store="app/build/outputs/apk/debug", slowly=False, old_store=False, before=None):
    """The release list, the Store as device owner, and the given test apps, on a screen the phone's size. [before] is
    called while adb still works, before the Store owns the phone."""
    base.disposable_emulator()
    LIST.extend(r for r in json.loads((APPS / "releases.json").read_text())
                if not r["tag_name"].startswith(("com.shomer.test.", STORE + "-", CAR + "-")))
    server = http.server.ThreadingHTTPServer(("0.0.0.0", PORT), functools.partial(Handler, directory=str(APPS)))
    threading.Thread(target=server.serve_forever, daemon=True).start()

    adb("root")
    time.sleep(4)
    adb("wait-for-device")
    base.install_exact(store)
    for name in names:
        need("Success" in adb("install", str(APPS / f"{name}.apk")), f"{name} put on the phone")
    shell("wm size 240x320; wm density 160; settings put system screen_off_timeout 1800000")
    keyboards_off()
    publish(RADIO, "Radio", "2.0")
    if before:
        before()

    without_adb()
    own_the_phone(slowly or old_store)
    time.sleep(8)
    need(STORE in shell("dumpsys device_policy | grep -A4 'Device Owner'"), "the Store is device owner")
    if old_store:
        lock_of_an_old_store()
    install_lock(30)


def lock_of_an_old_store():
    """Up to 0.1.4 the Store may miss the moment it becomes the owner (see own_the_phone) and then stays unlocked until
    its next sweep, up to 10 minutes later, or the next start of the phone. That can't be changed any more in a
    released version, so it is made to miss it every time, the phone is started again here, and then the lock has to be there."""
    print("the lock before the restart:", "no_install_apps" in shell("dumpsys user"), flush=True)
    restart()


def first_password():
    """The first opening of parental controls: the password typed twice, then the list."""
    open_controls()
    until("the new password", lambda: visible("New password"))
    enter(FIRST)
    enter(FIRST)
    until("the explanation", lambda: visible("How it works"))
    key("BACK")
    until("the list", lambda: badge("Parental controls") == "Off")


def first_password_with_a_keyboard():
    """The same with a keyboard on the screen, which leaves the pop-up very little room: the field has to keep its
    place and the focus, or what is typed is lost."""
    def box():
        return next((n for n in ui().iter("node") if n.get("resource-id", "").endswith("/password_field")), None)

    def typed(step):
        until(f"{step}: the keyboard on the screen", keyboard_shown, 30)
        time.sleep(1.5)
        at = box()
        need(at is not None and at.get("focused") == "true" and keyboard_shown(),
             f"{step}, with a keyboard on the screen: the field is in view and has the focus {at.get('bounds') if at is not None else ''}")
        adb("shell", "input", "text", FIRST)
        time.sleep(1)
        at = box()
        need(at is not None and len(text(at)) == len(FIRST), f"{step}, with a keyboard on the screen: every digit arrived")
        need(keyboard_shown(), f"{step}: the keyboard was there all that time")
        shot("keyboard-" + step.replace(" ", "-"))
        key("SOFT_RIGHT")

    keyboard_on()
    open_controls()
    until("the first hint", lambda: visible("At least 4 digits or letters"))
    typed("new password")
    until("the second time", lambda: visible("The same password once more."))
    typed("once more")
    until("the explanation", lambda: visible("How it works"))
    keyboards_off()
    key("BACK")
    until("the list", lambda: badge("Parental controls") == "Off")


def names_down():
    """Every name in the open list, from the first row down to the last, one press at a time."""
    names = []
    go("Parental controls")
    while (now := focused()) not in names:
        names.append(now)
        key("DPAD_DOWN")
        time.sleep(0.25)
    return names


def ring_stays_on_its_app():
    """The list grows above the ring while it is open: the keyboard was in use when the list was made, so it was not
    offered, and is offered when the list is made again after the first choice. The ring has to stay on its app."""
    keyboard = [n for n in names_down() if "Keyboard" in n]
    need(not keyboard, "the keyboard in use is not in the list yet")
    for name, choice, chip in (("Games", "Blocked", "Blocked"), ("Maps", "Only in the car", "Car only")):
        choose(name, choice, chip)
        shot(f"ring-{name.lower()}")
    names = names_down()
    keyboard = [n for n in names if "Keyboard" in n]
    need(len(keyboard) == 1 and names.index(keyboard[0]) < names.index("Games"), f"the list grew above it meanwhile: {names}")


def ring_stays_off_the_button():
    """An app's page in the Store: its button comes while the ring is on a text row. The ring stays on that row, and
    OK there starts nothing."""
    page = f"am start -W -n {STORE}/.AppActivity --es pkg {GAMES}"
    shell(f"pm disable {GAMES}")
    key("HOME")
    shell(page)
    until("Games' page without a button", lambda: "Space used" in titles() and "Open" not in titles())
    go("Space used")
    shot("app-page-before")
    key("HOME")
    shell(f"pm enable {GAMES}")
    shell("logcat -b main -c")
    shell(page)
    until("the button on Games' page", lambda: "Open" in titles())
    time.sleep(1)
    shot("app-page-after")
    need(focused() == "Space used", f"the button came and the ring is still on the text row: {focused()}")
    key("DPAD_CENTER")
    time.sleep(2)
    need(field("screen_title") == "Games" and not re.search(re.escape(GAMES) + r" opened", shell("logcat -d -s ShomerTest:I")),
         "OK there starts nothing")


def restart():
    shell("setprop sys.boot_completed 0; stop; sleep 2; start", wait=240)
    until("Android is up again", lambda: shell("getprop sys.boot_completed", wait=180).strip() == "1", 180)
    time.sleep(15)
    key("WAKEUP")
    shell("wm size 240x320; wm density 160; wm dismiss-keyguard")
    keyboards_off()
    time.sleep(3)


def link():
    """The short run: the way the checks talk to the emulator, before and after the Store turns debugging off and after
    a restart, the keyboard on and off, and the first choices after that."""
    prepare((f"{GAMES}-1.0", f"{RADIO}-1.0", f"{MAPS}-1.0", f"{CAR}-9.9"), slowly=True)
    need(shell("settings get global adb_enabled").strip() == "0", "the Store has turned USB debugging off")
    print("adbd:", shell("getprop init.svc.adbd").strip(), "| adb devices:", host("adb", "devices").splitlines()[1:], flush=True)
    for again in ("", " after a restart"):
        src, back = APPS / f"{GAMES}-1.0.apk", OUT / "back.bin"
        adb("push", str(src), "/data/local/tmp/there.bin")
        adb("pull", "/data/local/tmp/there.bin", str(back))
        need(back.read_bytes() == src.read_bytes(), "a file goes there and back unchanged" + again)
        need(agent.run("exit 7", 20)[0] == 7, "a failed command says so" + again)
        store()
        need(field("screen_title") == "Store", "the Store opens and its screen can be read" + again)
        shot("link" + again.replace(" ", "-"))
        if not again:
            print("before the restart:", keyboard_state(), flush=True)
            restart()
            print("after it:", keyboard_state(), flush=True)
            answer = shell("ime disable com.android.inputmethod.latin/.LatinIME").strip()
            need("DISALLOW_DEBUGGING_FEATURES" in answer, f"Android refuses the ime command while the Store owns the phone: {answer}")
    ring_stays_off_the_button()
    first_password_with_a_keyboard()
    ok("the first password, with a keyboard on the screen after a restart")
    ring_stays_on_its_app()
    switch(True)
    blocked(GAMES, "Blocked")
    blocked(MAPS, "Only in the car")
    restart()
    need(not keyboard_shown(), "and none on the screen after another restart")
    base.check_crash(STORE)
    finish()
    print("PASS: the link.")


def main():
    prepare((f"{GAMES}-1.0", f"{RADIO}-1.0", f"{MAPS}-1.0", f"{CAR}-9.9"), slowly=True)
    for pkg in (GAMES, RADIO, MAPS):
        need(opens(pkg) == 1, f"{pkg} opens before any block")
        need(notified(pkg), f"{pkg} has a notification")

    with part('the look'):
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

    with part('the button that comes later'):
        ring_stays_off_the_button()

    with part('a held key'):
        held_keys()

    with part('the first password, typed twice'):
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
        names = names_down()
        need("Store" not in names and "Car" in names, f"Car is offered for blocking, the Store is not: {names}")
        go("Parental controls")
        choose("Games", "Blocked", "Blocked")
        choose("Maps", "Only in the car", "Car only")
        need(not hidden(GAMES) and not hidden(MAPS), "choices alone block nothing while the controls are off")
        shot("12-choices-off")
        hold("DOWN", 1, True)
        need(focused() != "Parental controls", "held down goes through this list too")
        hold("UP", 4, True)
        need(focused() == "Parental controls", "held up goes back to its first row")
        switch(True)
        shot("13-on")

    with part('blocked'):
        blocked(GAMES, "Blocked")
        blocked(MAPS, "Only in the car")
        need(opens(RADIO) == 2, "an allowed app still opens")

    with part('installs and updates are off'):
        store()
        shot("20-store-while-on")
        need(visible("Parental controls are on"), "the Store says so on its first screen")
        need(visible_tabs() == [("Installed", True)], "on: only Installed is visible and selected")
        for direction in ("DPAD_LEFT", "DPAD_RIGHT", "DPAD_RIGHT", "DPAD_LEFT"):
            key(direction)
            need(visible_tabs() == [("Installed", True)], "on: left/right never selects hidden tabs")
        adb("shell", "input", "keyevent", "--longpress", "KEYCODE_DPAD_RIGHT")
        need(visible_tabs() == [("Installed", True)], "on: held right cannot select a hidden tab")
        key("SOFT_LEFT")
        until("menu", lambda: field("soft_left") == "Close")
        need("Update all" not in titles(), "on: Update all is not offered")
        key("BACK")
        seen = set()
        for _ in range(3):
            for _ in range(4):
                seen.update(titles())
                key("DPAD_DOWN")
            key("DPAD_RIGHT")
            time.sleep(1.5)
        need(not {"Games", "Maps"} & seen, "blocked apps are in no tab of the Store")
        update_off("Radio")
        shot("21-update-off")
        store()
        menu("Install from file")
        until("the reason", lambda: visible("Installing is off"))
        shot("22-file-off")
        adb("push", str(APPS / f"{RADIO}-2.0.apk"), "/data/local/tmp/radio.apk")
        while_on("an install around the Store")
        # The phone's standing install lock does this, whichever way the switch is.
        need("Success" not in shell("pm install -r /data/local/tmp/radio.apk") and version(RADIO) == "1.0", "an install around the Store is refused")

    with part('a required update goes through, and does not unblock'):
        publish(GAMES, "Games", "2.0", force=True)
        shell(f"cmd jobscheduler run -f {STORE} 3001")
        until("the required update of a blocked app", lambda: version(GAMES) == "2.0", 90)
        time.sleep(3)
        blocked(GAMES, "Blocked, after its required update")
        need(version(RADIO) == "1.0", "the ordinary update stayed out")

    with part('the car'):
        denied = shell("content call --uri content://com.shomer.store.parental --method list")
        need("Not allowed" in denied or "SecurityException" in denied, "nobody else may ask the Store about it")
        while_on("the car and a blocked app")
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

    with part('the password'):
        open_controls()
        until("the password", lambda: visible("Parental controls password"))
        need("Games" not in titles(), "nothing shows before the password")
        shot("30-password")
        enter(WRONG)
        need(visible("Wrong password."), "a wrong password is refused")
        shot("31-wrong")
        for _ in range(4):
            enter(WRONG)
        started = time.monotonic()
        need(lock() == (5, 30), "five wrong tries make you wait 30 seconds")
        shot("32-wait")
        type_blind(FIRST)
        answer, took = lock(), time.monotonic() - started
        shot("33-right-one-waits")
        need(answer == (5, 30) and took < 24, f"even the right one has to wait (typed within {took:.0f} s)")
        wait_over(90)
        key(*["DEL"] * 12)
        enter(WRONG)
        started = time.monotonic()
        need(lock() == (6, 60), "one more wrong try: a minute")
        key("HOME")
        store()
        menu("Parental controls")
        time.sleep(2)
        shot("34-wait-after-leaving")
        type_blind(FIRST)
        answer, took = lock(), time.monotonic() - started
        need(answer == (6, 60) and took < 54, f"leaving the Store does not end the wait (typed within {took:.0f} s)")
        wait_over(120)
        key(*["DEL"] * 12)
        enter(FIRST)
        until("the list", lambda: badge("Parental controls") == "On")
        need(lock() == (0, 0), "the right password opens it, and the count starts again")
        key("HOME")
        launch(STORE + "/.MainActivity")
        time.sleep(2)
        need("Parental controls" not in titles(), "leaving closes it")

    with part('changing the password'):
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

    with part('uninstalling'):
        while_on("uninstalling")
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

    with part('Android starts again'):
        # Exact GitHub digests survive cache writes. Simulate an old pre-digest cache for Radio;
        # its next actual post-reboot install must bind the fresh digest rather than fail or skip checking.
        cache_path = f"/data/data/{STORE}/cache/catalog-v1.json"
        cached = json.loads(shell(f"cat {cache_path}"))
        radio = next(r for r in cached["releases"] if r["tag"] == f"{RADIO}-2.0")
        expected = __import__("hashlib").sha256((APPS / f"{RADIO}-2.0.apk").read_bytes()).hexdigest()
        need(radio.get("sha256") == expected, "GitHub digest persisted in cache")
        radio.pop("sha256")
        # Catalogs may exceed Android's single shell-argument length. Copy the simulated old cache
        # through the existing disposable-test agent, keeping the app-owned target inode.
        legacy = OUT / "legacy-cache-fixture.json"
        legacy.write_text(json.dumps(cached), encoding="utf-8")
        remote = "/data/local/tmp/store-legacy-cache.json"
        adb("push", str(legacy), remote)
        shell(f"cat {remote} > {cache_path} && rm {remote}", check=True)
        legacy.unlink()
        restart()
        blocked(GAMES, "Blocked, after Android started again")
        blocked(MAPS, "Only in the car, after Android started again")

    with part('off, and on again'):
        open_controls(SECOND)
        need(state("Games") == "Blocked" and state("Maps") == "Car only", "the choices are still there")
        switch(False)
        shot("50-off-again")
        need(state("Games") == "Blocked" and state("Maps") == "Car only", "off keeps the choices")
        while_off("everything back")
        need(opens(GAMES) == 2, "off: the blocked app opens and has its data")
        need(opens(MAPS) >= 2, "off: the only-in-the-car app opens and has its data")
        need(in_launcher(GAMES) and in_launcher(MAPS), "off: both are back among the launcher's apps")
        store()
        need([name for name, selected in visible_tabs()] == ["Updates", "Installed", "New"],
             "off: all three tabs return")
        tab("New")
        need(("New", True) in visible_tabs(), "off: New can be selected again")
        tab("Updates")
        need(("Updates", True) in visible_tabs(), "off: Updates can be selected again")
        update_works("Radio", RADIO, "2.0")
        store()
        tab("New")
        open_controls(SECOND)
        switch(True)
        store()
        need(visible_tabs() == [("Installed", True)], "on again: former New selection resets to Installed")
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
    finish()
    print("PASS: parental controls.")


if __name__ == "__main__":
    OUT.mkdir(exist_ok=True)
    try:
        link() if sys.argv[1:] == ["link"] else main()
    except Exception:
        try:
            base.shot("parental-failed")
            (OUT / "parental-logcat.txt").write_text(adb("logcat", "-d", check=False), encoding="utf-8")
        except Exception as e:
            print("no diagnostics:", e)
        raise
