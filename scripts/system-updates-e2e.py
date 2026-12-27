"""The Store updating a system app that always runs, on Android 11: the emulator's own System UI, with real restarts.
In /system and device owner as on the ROM; everything is signed with the emulator's own public platform key."""
import functools
import http.server
import importlib.util
import os
import pathlib
import re
import struct
import subprocess
import tempfile
import threading
import time
import zipfile

spec = importlib.util.spec_from_file_location("parental", pathlib.Path(__file__).with_name("parental-e2e.py"))
p = importlib.util.module_from_spec(spec)
spec.loader.exec_module(p)
need, part, until, shell, version = p.need, p.part, p.until, p.shell, p.version
STORE, UI, NAME = p.STORE, "com.android.systemui", "System UI"
DIR = "/system/priv-app/ShomerStore"
TOOLS = sorted(pathlib.Path(os.environ["ANDROID_HOME"], "build-tools").iterdir(), key=lambda d: [int(x) for x in re.findall(r"\d+", d.name)])[-1]
RC = """service shomeragent /system/bin/app_process /system/bin com.shomer.test.Agent
    class late_start
    user root
    group root
    seclabel u:r:su:s0
    setenv CLASSPATH /system/framework/shomer-agent.jar
"""


# ---- newer copies of the emulator's System UI ----

def renumbered(xml, code, name):
    """The compiled manifest with another version code and a version name of the same length."""
    data = bytearray(xml)
    size = struct.unpack_from("<I", data, 12)[0]
    count, _, flags, start = struct.unpack_from("<IIII", data, 16)
    offsets = struct.unpack_from(f"<{count}I", data, 36)
    pos = 8 + size
    ids = ()
    done = 0
    while pos < len(data):
        kind, head, length = struct.unpack_from("<HHI", data, pos)
        if kind == 0x0180:
            ids = struct.unpack_from(f"<{(length - 8) // 4}I", data, pos + 8)
        if kind == 0x0102:
            first, each, n = struct.unpack_from("<HHH", data, pos + 24)
            for i in range(n):
                a = pos + 16 + first + i * each
                _, attr, raw, _, _, _, value = struct.unpack_from("<IIIHBBI", data, a)
                res = ids[attr] if attr < len(ids) else 0
                if res == 0x0101021B:
                    struct.pack_into("<I", data, a + 16, code)
                    done += 1
                if res == 0x0101021C:
                    at = 8 + start + offsets[value]
                    text = name.encode() if flags & 0x100 else name.encode("utf-16-le")
                    assert (data[at] if flags & 0x100 else struct.unpack_from("<H", data, at)[0]) == len(name)
                    data[at + 2:at + 2 + len(text)] = text
                    done += 1
            break
        pos += length
    assert done == 2, done
    return bytes(data)


def newer(source, code, name, broken=False, other_key=False, out=None):
    out = out or p.APPS / f"{UI}-{name}.apk"
    tmp = pathlib.Path(tempfile.mkdtemp())
    with zipfile.ZipFile(source) as a, zipfile.ZipFile(tmp / "a.apk", "w") as b:
        for i in a.infolist():
            if i.filename.startswith("META-INF/") and i.filename.endswith((".SF", ".RSA", ".MF")):
                continue
            data = a.read(i)
            if i.filename == "AndroidManifest.xml":
                data = renumbered(data, code, name)
            if broken and re.fullmatch(r"classes\d*\.dex", i.filename):
                if i.filename != "classes.dex":
                    continue
                with zipfile.ZipFile(p.APPS / f"{p.GAMES}-1.0.apk") as g:
                    data = g.read("classes.dex")
            b.writestr(i.filename, data, i.compress_type)
    subprocess.run([TOOLS / "zipalign", "-f", "-p", "4", tmp / "a.apk", tmp / "b.apk"], check=True)
    key = ["--ks", pathlib.Path.home() / ".android/debug.keystore", "--ks-pass", "pass:android"]
    if other_key:
        subprocess.run(["keytool", "-genkeypair", "-keystore", tmp / "k", "-storepass", "android", "-keypass", "android", "-alias", "k",
                        "-keyalg", "RSA", "-validity", "7", "-dname", "CN=Other"], check=True)
        key = ["--ks", tmp / "k", "--ks-pass", "pass:android"]
    subprocess.run([TOOLS / "apksigner", "sign", "--v4-signing-enabled", "false", "--min-sdk-version", "30", *key, "--out", out, tmp / "b.apk"], check=True)
    return out


# ---- the phone ----

def boot_id():
    try:
        out = p.agent.run("cat /proc/sys/kernel/random/boot_id", 8)[1] if p.agent else p.adb("shell", "cat", "/proc/sys/kernel/random/boot_id", check=False, wait=20)
    except subprocess.TimeoutExpired:
        return ""
    return out.strip() if re.fullmatch(r"[0-9a-f-]{36}\s*", out) else ""


def up_again(before):
    until("Android is up again", lambda: boot_id() not in ("", before) and shell("getprop sys.boot_completed").strip() == "1", 300)
    small()


def small():
    shell("wm size 240x320; wm density 160")


def off_and_on():
    """The restart a person does with the phone's own menu. The command itself never answers, so it is left behind."""
    before = boot_id()
    shell("(setsid sh -c 'sleep 3; svc power reboot' >/dev/null 2>&1 &)")
    up_again(before)


def restart_now():
    before = boot_id()
    p.pick("Restart now")
    up_again(before)


def adb_reboot():
    before = boot_id()
    p.adb("reboot")
    time.sleep(15)
    p.adb("wait-for-device", wait=240)
    up_again(before)
    p.adb("root")
    time.sleep(5)
    p.adb("wait-for-device")


def on_the_screen(what):
    """The status bar's own window, drawn, and the process behind it, staying."""
    pids = []

    def there():
        pids.append(shell(f"pidof {UI}").strip())
        windows = re.split(r"\n  Window #\d+ ", shell("dumpsys window windows"))
        return any(re.match(r"Window\{\S+ u0 StatusBar\}", w) and "isVisible=true" in w for w in windows)
    until(f"{what}: the status bar", there, 90)
    first = shell(f"pidof {UI}").strip()
    time.sleep(12)
    need(first != "" and shell(f"pidof {UI}").strip() == first and there(), f"{what}: the status bar is on the screen and stays")


def said(what):
    return re.search(what, shell("logcat -d -s ShomerUpdater:V"))


def log(why):
    print(f"LOG {why}:\n" + shell("logcat -d -s ShomerUpdater:V ShomerStore:V | tail -40"), flush=True)


def prefs(name):
    return shell(f"cat /data/data/{STORE}/shared_prefs/{name}.xml")


def locked(when):
    need("no_install_apps" in shell("dumpsys user"), f"{when}: installs are locked")


def job():
    shell(f"cmd jobscheduler run -f {STORE} 3001")


def look_for_updates():
    p.store()
    p.menu("Check for updates")
    time.sleep(6)
    p.tab("Updates")


def main():
    p.base.disposable_emulator()
    server = http.server.ThreadingHTTPServer(("0.0.0.0", p.PORT), functools.partial(p.Handler, directory=str(p.APPS)))
    threading.Thread(target=server.serve_forever, daemon=True).start()
    this, = pathlib.Path("app/build/outputs/apk/debug").glob("*.apk")

    p.adb("root")
    time.sleep(5)
    p.adb("wait-for-device")
    path = shell(f"pm path {UI}").strip().removeprefix("package:")
    old = pathlib.Path("systemui.apk")
    p.adb("pull", path, str(old))
    first = version(UI)
    code = int(re.search(r"versionCode=(\d+)", shell(f"dumpsys package {UI}"))[1])
    print("SYSTEM UI:", path, first, code, flush=True)
    assert first == "11", first
    newer(old, code + 1, "12")
    other = newer(old, code + 1, "12", other_key=True, out=p.APPS / f"{UI}-12-otherkey.apk")
    newer(old, code + 2, "13")
    newer(old, code + 3, "14", broken=True)

    print(p.adb("shell", "avbctl disable-verification", check=False), p.adb("disable-verity", check=False), flush=True)
    adb_reboot()
    print(p.adb("remount", check=False), flush=True)
    permissions = "/system/etc/permissions/privapp-permissions-com.shomer.store.xml"
    shell(f"mkdir -p {DIR} && chmod 755 {DIR}", check=True)
    pathlib.Path("agent.rc").write_text(RC)
    for a, b in ((this, f"{DIR}/ShomerStore.apk"), ("docs/privapp-permissions-com.shomer.store.xml", permissions),
                 (p.APPS / "agent.jar", "/system/framework/shomer-agent.jar"), ("agent.rc", "/system/etc/init/shomer-agent.rc")):
        p.adb("push", str(a), b)
        shell(f"chmod 644 {b}; chcon u:object_r:system_file:s0 {b}", check=True)
    shell(f"chcon u:object_r:system_file:s0 {DIR}; touch {DIR}; sync", check=True)
    need("Success" in p.adb("install", str(p.APPS / f"{p.GAMES}-1.0.apk")), "Games 1.0 put on the phone")
    small()
    shell("settings put system screen_off_timeout 1800000; settings put global stay_on_while_plugged_in 7; "
          "locksettings set-disabled true")
    agent = p.Agent()
    adb_reboot()
    rc, out = agent.run("id -u", 90)
    need(out.strip() == "0", "the emulator fetches its commands itself after a restart, without adb")
    p.agent = agent
    p.keyboards_off()
    p.own_the_phone(slowly=True)
    p.install_lock(60)
    need("PERSISTENT" in re.search(r"(?m)^\s+flags=\[(.*?)\]", shell(f"dumpsys package {UI}"))[1], "System UI is persistent")
    need("GET_TASKS: granted=true" in shell(f"dumpsys package {STORE}"), "the Store has GET_TASKS")

    with part("a wrong key"):
        p.publish(UI, NAME, "12")
        good = p.LIST[0]["assets"]
        p.LIST[0]["assets"] = [{"name": other.name, "size": other.stat().st_size, "browser_download_url": f"http://10.0.2.2:{p.PORT}/{other.name}"}]
        look_for_updates()
        need(p.badge(NAME) == "Update", "System UI is an ordinary update")
        p.shot("70-updates")
        p.go(NAME)
        p.key("SOFT_RIGHT")
        until("the refusal", lambda: p.visible("key that is not allowed"), 90)
        p.shot("71-wrong-key")
        p.key("BACK")
        p.LIST[0]["assets"] = good
        need(UI not in prefs("system_updates"), "nothing was prepared")

    with part("update all, later"):
        p.publish(p.GAMES, "Games", "2.0")
        before = boot_id()
        look_for_updates()
        p.menu("Update all")
        until("the question", lambda: "Restart now" in p.titles(), 180)
        p.shot("72-question")
        need(p.visible("System UI 12 is ready. It needs a restart to go in") and "Later" in p.titles(), "it says when it goes in, and asks")
        need(version(p.GAMES) == "2.0" and version(UI) == "11", "Games is updated, System UI not yet")
        locked("while it waits")
        p.pick("Later")
        time.sleep(3)
        need(boot_id() == before, "Later: no restart")
        p.tab("Updates")
        need(p.badge(NAME) == "Waiting", "the list says it waits")
        p.shot("73-waiting-list")
        p.pick(NAME)
        until("its page", lambda: p.field("screen_title") == NAME)
        time.sleep(1)
        need("Waits for a restart" in p.titles() and p.field("soft_right") == "Restart", "its page says it waits, and is not offered again")
        p.shot("74-waiting-page")
        shell("logcat -b main -c")
        job()
        time.sleep(15)
        shell(f"am force-stop {STORE}; kill -9 $(pidof {STORE})")
        time.sleep(8)
        need(f"w:{UI}" in prefs("system_updates"), "it still waits after the Store was ended")

    with part("restart now"):
        before = boot_id()
        look_for_updates()
        p.go(NAME)
        p.key("SOFT_RIGHT")
        until("the question again", lambda: "Restart now" in p.titles())
        p.pick("Restart now")
        try:
            p.shot("75-restarting")
        except Exception as e:
            print("no picture of it:", e, flush=True)
        up_again(before)
        need(version(UI) == "12" and "codePath=/data/app" in shell(f"dumpsys package {UI}"), "System UI 12 is installed")
        until("the Store says so", lambda: said("after a start: DONE"), 60)
        p.key("HOME")
        for i in range(14):
            p.shot(f"76-after-restart-{i:02}")
            time.sleep(1)
        on_the_screen("System UI 12")
        locked("after the restart")
        p.store()
        p.tab("Installed")
        p.shot("77-after")
        log("restart now")

    with part("required, with the controls on"):
        p.first_password()
        p.switch(True)
        p.publish(UI, NAME, "13", force=True)
        shell("logcat -b main -c")
        job()
        until("it is prepared", lambda: "needs a restart" in prefs("store"), 120)
        need(version(UI) == "12", "it is only prepared")
        locked("after a required one")
        off_and_on()
        need(version(UI) == "12", "a restart by the phone's menu leaves it waiting")
        until("the Store asks by itself after the start", lambda: "Restart now" in p.titles(), 90)
        p.shot("78-required-question")
        locked("while it asks")
        restart_now()
        need(version(UI) == "13", f"System UI 13 is installed ({version(UI)})")
        until("the Store has the result", lambda: "System UI 13" in prefs("store") and "needs a restart" not in prefs("store"), 60)
        on_the_screen("System UI 13")
        log("required")

    with part("one that keeps stopping"):
        p.publish(UI, NAME, "14", force=True)
        job()
        until("it is prepared", lambda: "needs a restart" in prefs("store"), 120)
        p.key("HOME")
        time.sleep(1)
        p.launch(STORE + "/.MainActivity")
        until("the question when the Store is opened", lambda: "Restart now" in p.titles(), 30)
        restart_now()
        before = boot_id()
        print("AFTER THE RESTART:", version(UI), flush=True)
        try:
            until("it is taken off", lambda: said("14 taken off"), 180)
        finally:
            log("taken off")
            print(shell("logcat -d | grep -iE 'RescueParty|PackageWatchdog|FATAL EXCEPTION|Process: com.android.systemui|has died' | tail -60"), flush=True)
        need(version(UI) == "11" and "codePath=/system" in shell(f"dumpsys package {UI}"), "the phone's own System UI is back")
        print("RESTARTED BY ITSELF SINCE:", boot_id() != before, flush=True)
        time.sleep(8)
        try:
            on_the_screen("taken off, before any restart")
        except Exception as e:
            print("AFTER TAKING IT OFF, BEFORE THE RESTART:", e, flush=True)
        p.shot("79-taken-off")
        print("ON THE SCREEN:", p.titles(), [p.text(n) for n in p.ui().iter("node") if p.text(n)], flush=True)
        need("Restart now" in p.titles(), "the Store says so by itself and asks")
        restart_now()
        need(version(UI) == "11", "after the restart it is still the phone's own")
        on_the_screen("the phone's own System UI")
        locked("at the end")
        look_for_updates()
        need(NAME not in p.titles(), "the bad version is not offered again")
        p.shot("80-end")

    p.base.check_crash(STORE)
    p.finish()
    print("PASS: the Store updates System UI.", flush=True)


if __name__ == "__main__":
    p.OUT.mkdir(exist_ok=True)
    try:
        main()
    finally:
        try:
            (p.OUT / "logcat.txt").write_text(p.adb("logcat", "-d", check=False), encoding="utf-8")
        except Exception as e:
            print("no log:", e)
