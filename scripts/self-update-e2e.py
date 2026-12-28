"""The Store updating itself on Android 11: in /system like on the ROM, not persistent, device owner, controls on.
Needs an emulator with a writable /system. Uses the helpers and small test apps of parental-e2e.py and the released Messages and Camera of ownapps-e2e.py."""
import functools
import http.server
import importlib.util
import json
import pathlib
import re
import subprocess
import threading
import time

spec = importlib.util.spec_from_file_location("own", pathlib.Path(__file__).with_name("ownapps-e2e.py"))
own = importlib.util.module_from_spec(spec)
spec.loader.exec_module(own)
own.phone = True   # in /system the Store may switch off the screens of Messages, as on the phone
p = own.p
need, part, until, shell, version = p.need, p.part, p.until, p.shell, p.version
STORE, GAMES, RADIO, MAPS, CAR = p.STORE, p.GAMES, p.RADIO, p.MAPS, p.CAR
NEXT, LATER = "9.0.1", "9.0.2"
DIR = "/system/priv-app/ShomerStore"


def boot_id():
    return shell("cat /proc/sys/kernel/random/boot_id").strip()


def reboot():
    before = boot_id()
    assert re.fullmatch(r"[0-9a-f-]{36}", before), before
    p.adb("reboot")
    time.sleep(15)
    p.adb("wait-for-device", wait=240)
    # Its own number for every start: while Android is still going down it answers too, and says it is up.
    until("Android is up again", lambda: boot_id() not in ("", before) and shell("getprop sys.boot_completed").strip() == "1", 240)
    p.adb("root")
    time.sleep(5)
    p.adb("wait-for-device")


def in_system(apk):
    """Puts the Store where the ROM has it. The folder gets the time of now, as the ROM's build does it too: Android
    keeps what it read from an app and reads it again only when its folder is newer than that."""
    shell(f"mkdir -p {DIR} && chmod 755 {DIR}", check=True)
    p.adb("push", str(apk), f"{DIR}/ShomerStore.apk")
    p.adb("push", "docs/privapp-permissions-com.shomer.store.xml", "/system/etc/permissions/privapp-permissions-com.shomer.store.xml")
    shell(f"touch {DIR}; chmod 644 {DIR}/ShomerStore.apk /system/etc/permissions/privapp-permissions-com.shomer.store.xml; "
          f"chcon -R u:object_r:system_file:s0 {DIR} /system/etc/permissions/privapp-permissions-com.shomer.store.xml; sync", check=True)


def persistent():
    flags = re.search(r"(?m)^\s+flags=\[(.*?)\]", shell(f"dumpsys package {STORE}"))
    assert flags and "SYSTEM" in flags[1], flags
    return "PERSISTENT" in flags[1]


def pid():
    return shell(f"pidof {STORE}").strip()


def job():
    shell(f"cmd jobscheduler run -f {STORE} 3001")


def said(what):
    return re.search(what, shell("logcat -d -s ShomerUpdater:V"))


def ours_blocked(why):
    """Messages and Camera, blocked from the start."""
    own.messages_blocked(why, ways=False)
    need(p.hidden(own.CAMERA) and not p.in_launcher(own.CAMERA), f"{why}: Camera is hidden")


def look_for_updates(controls_on):
    """Refresh the visible list using the real menu; the update-only tab is hidden while controls are on."""
    (p.while_on if controls_on else p.while_off)("checking for the Store's own update")
    p.store()
    p.menu("Check for updates")
    time.sleep(6)
    if controls_on:
        p.tab("Installed")
        need(p.visible_tabs() == [("Installed", True)], "on: only Installed is visible and selected")
        p.key("DPAD_RIGHT")
        need(p.visible_tabs() == [("Installed", True)], "on: Right cannot select the hidden Updates tab")
    else:
        p.tab("Updates")
        need(("Updates", True) in p.visible_tabs(), "off: Updates is visible and selected")


def on_guard(when):
    """What the Store has to be at any time, looked at without opening it."""
    until(f"{when}: the Store is running", pid, 60)
    until(f"{when}: Android holds its service", lambda: "ServiceRecord" in shell(f"dumpsys activity services {STORE}/.core.OwnerService"), 60)
    adj = int(shell(f"cat /proc/{pid()}/oom_score_adj"))
    need(adj <= 200, f"{when}: the Store runs by itself, among the last to be ended when memory is short ({adj})")
    need(STORE in shell("dumpsys device_policy | grep -A4 'Device Owner'"), f"{when}: still the device owner")
    need("no_install_apps" in shell("dumpsys user"), f"{when}: installs are locked")


def main():
    p.base.disposable_emulator()
    p.LIST.extend(r for r in json.loads((p.APPS / "releases.json").read_text())
                  if not r["tag_name"].startswith(("com.shomer.test.", STORE + "-", CAR + "-")))
    server = http.server.ThreadingHTTPServer(("0.0.0.0", p.PORT), functools.partial(p.Handler, directory=str(p.APPS)))
    threading.Thread(target=server.serve_forever, daemon=True).start()
    this, = pathlib.Path("app/build/outputs/apk/debug").glob("*.apk")
    now = re.search(r"(?m)^VERSION_NAME=(\S+)", pathlib.Path("gradle.properties").read_text())[1]

    p.adb("root")
    time.sleep(5)
    p.adb("wait-for-device")
    print(p.adb("shell", "avbctl disable-verification", check=False), p.adb("disable-verity", check=False), flush=True)
    reboot()
    print(p.adb("remount", check=False), flush=True)
    in_system("store-0.1.4/store.apk")
    reboot()
    need(version(STORE) == "0.1.4" and persistent(), "Store 0.1.4 in /system is persistent, as on ROM 8")
    answer = p.adb("install", "-r", "-t", str(this), check=False)
    print(answer, flush=True)
    need("ersistent apps are not updateable" in answer and version(STORE) == "0.1.4", "Android refuses to update it")

    for name in (f"{GAMES}-1.0", f"{RADIO}-1.0", f"{MAPS}-1.0", f"{CAR}-9.9"):
        need("Success" in p.adb("install", str(p.APPS / f"{name}.apk")), f"{name} put on the phone")
    shell("wm size 240x320; wm density 160; settings put system screen_off_timeout 1800000")
    p.keyboards_off()
    own.before()
    print(p.adb("remount", check=False), flush=True)
    p.without_adb()
    p.own_the_phone(slowly=True)
    time.sleep(8)
    p.lock_of_an_old_store()
    p.install_lock(60)

    # What a new ROM does: another Store in /system, with the phone's data kept.
    in_system(this)
    p.restart()
    need(version(STORE) == now and not persistent(), f"a ROM with Store {now}: it is not persistent")
    on_guard("after that ROM")

    p.first_password_with_a_keyboard()
    p.choose("Games", "Blocked", "Blocked")
    p.choose("Maps", "Only in the car", "Car only")
    p.choose("Messages", "Blocked", "Blocked", car=False)
    p.choose("Camera", "Blocked", "Blocked", car=False)
    p.switch(True)
    p.blocked(GAMES, "Blocked")
    ours_blocked("Blocked")

    with part("an ordinary update of the Store stays off with the controls on"):
        p.publish(STORE, "Store", NEXT)
        look_for_updates(controls_on=True)
        p.update_off("Store")
        shell("logcat -b main -c")
        job()
        until("the check ran", lambda: said("No forced updates|no forced"), 60)
        need(version(STORE) == now, "the check leaves it alone too")

    with part("one with another key"):
        release = p.LIST[0]
        good, release["name"] = release["assets"], "Store [force]"
        bad = p.APPS / f"{STORE}-{NEXT}-otherkey.apk"
        release["assets"] = [{"name": bad.name, "size": bad.stat().st_size, "browser_download_url": f"http://10.0.2.2:{p.PORT}/{bad.name}"}]
        shell("logcat -b main -c")
        job()
        until("its refusal", lambda: said("key that is not allowed"), 90)
        need(version(STORE) == now, "a required one with another key is refused")
        release["assets"] = good

    with part("while the car shows an app"):
        need("start=true" in p.car("car_open", MAPS), "the car opens an only-in-the-car app")
        shell("logcat -b main -c")
        job()
        until("the Store waits", lambda: said("the Store waits"), 90)
        need(version(STORE) == now and not p.hidden(MAPS), "the Store's own update waits and the app stays in the car")
        p.car("car_closed")
        p.blocked(MAPS, "Only in the car, after the car closed")

    with part("Car is blocked too"):
        p.open_controls(p.FIRST)
        p.choose("Car", "Blocked", "Blocked", car=False)
        until("Car hidden", lambda: p.hidden(CAR), 30)

    with part("the Store updates itself"):
        p.adb("push", str(p.APPS / f"{RADIO}-2.0.apk"), "/data/local/tmp/radio.apk")
        p.while_on("the update")
        # Somebody who never stops trying, from before the update until after it.
        shell("rm -f /data/local/tmp/stop /data/local/tmp/tries; logcat -b main -c")
        shell("setsid nohup sh -c 'while [ ! -e /data/local/tmp/stop ]; do "
              f"am start -n {GAMES}/com.shomer.test.Main; pm install -r /data/local/tmp/radio.apk; date +%s; "
              "done' >/data/local/tmp/tries 2>&1 </dev/null &")
        before = pid()
        job()
        until("the new Store", lambda: version(STORE) == NEXT, 180)
        on_guard("right after its own update")
        time.sleep(10)
        shell("touch /data/local/tmp/stop")
        time.sleep(3)
        tries = shell("cat /data/local/tmp/tries")
        count = len(re.findall(r"(?m)^\d{10}$", tries))
        print(tries[-600:], flush=True)
        need(count >= 5, f"somebody kept trying during it, {count} times")
        print("SEEN:", shell("logcat -d -b main -s ShomerStore:I | grep 'own update'").strip(), "| got in:", tries.count("Success"), "of", count, flush=True)
        need("Success" not in tries and version(RADIO) == "1.0", "no install got around the Store meanwhile")
        need(f"{GAMES} opened" not in shell("logcat -d -s ShomerTest:I"), "the blocked app never opened meanwhile")
        need(pid() != before, "it is a new process")
        need("codePath=/data/app" in shell(f"dumpsys package {STORE}"), "the new version is in /data, over the one in /system")
        saved = shell(f"cat /data/data/{STORE}/shared_prefs/store.xml")
        need(f"Store {NEXT}" in saved, "the result was not lost with the old process")
        p.blocked(GAMES, "Blocked, after the Store updated itself")
        p.blocked(MAPS, "Only in the car, after the Store updated itself")
        ours_blocked("after the Store updated itself")
        need(p.hidden(CAR), "Car blocked, after the Store updated itself")
        p.store()
        p.shot("60-after-self-update")

    with part("the new Store works"):
        p.publish(GAMES, "Games", "2.0", force=True)
        job()
        until("a required update of a blocked app", lambda: version(GAMES) == "2.0", 90)
        time.sleep(3)
        p.blocked(GAMES, "Blocked, after its required update by the new Store")

    with part("the Store is killed"):
        before = pid()
        shell(f"kill -9 {before}")
        until("it is back by itself", lambda: pid() not in ("", before), 90)
        on_guard("after being killed")
        p.blocked(GAMES, "Blocked, after the Store was killed")

    with part("by hand, with the controls off"):
        p.publish(STORE, "Store", LATER)
        p.open_controls(p.FIRST)
        p.switch(False)
        look_for_updates(controls_on=False)
        shell("logcat -b main -c")
        p.update_works("Store", STORE, LATER)
        until("it says so", lambda: said(rf"own update to {re.escape(LATER)}: DONE"), 60)
        on_guard("after the update by hand")
        need(p.opens(GAMES) > 0, "off: the blocked app opens again")
        p.open_controls(p.FIRST)
        need(all(p.state(n) == "Blocked" for n in ("Games", "Messages", "Camera", "Car")), "the choices are kept")
        own.messages_there("off")
        need(not p.hidden(own.CAMERA) and not p.hidden(CAR), "off: Camera and Car are back")
        p.open_controls(p.FIRST)
        p.go("Parental controls")
        p.switch(True)
        p.blocked(GAMES, "Blocked again")

    with part("a restart"):
        p.restart()
        need(version(STORE) == LATER, "the updated Store stays after a restart")
        on_guard("after the restart")
        p.blocked(GAMES, "Blocked, after the restart")
        ours_blocked("after the restart")
        need(p.hidden(CAR), "Car blocked, after the restart")
        p.open_controls(p.FIRST)
        for name in ("Messages", "Camera", "Car"):
            p.choose(name, "Allowed", "Allowed", car=False)
        own.messages_there("allowed again")
        need(not p.hidden(own.CAMERA) and p.in_launcher(own.CAMERA) and not p.hidden(CAR), "allowed again: Camera and Car are back")
        p.store()
        p.shot("61-after-restart")

    p.base.check_crash(STORE)
    p.finish()
    print("PASS: the Store updates itself.", flush=True)


if __name__ == "__main__":
    p.OUT.mkdir(exist_ok=True)
    try:
        main()
    except Exception:
        try:
            p.shot("self-update-failed")
            (p.OUT / "self-update-logcat.txt").write_text(p.adb("logcat", "-d", check=False), encoding="utf-8")
        except Exception as e:
            print("no diagnostics:", e)
        raise
