"""One new app beside one released one, as phones have them while updates arrive: Home 0.1.6 with this Store
("old-home"), or the new Home with Store 0.1.4 ("old-store"). Nothing may crash, and what is blocked must not show or
open on Home. All real apps, signed alike with the emulator's public platform key. Uses the helpers of phone-e2e.py and ownapps-e2e.py."""
import importlib.util
import pathlib
import re
import sys
import time

spec = importlib.util.spec_from_file_location("own", pathlib.Path(__file__).with_name("ownapps-e2e.py"))
own = importlib.util.module_from_spec(spec)
spec.loader.exec_module(own)
own.phone = own.our_contacts = True
q = own.q
p = q.p
adb, shell, key, until, need = p.adb, p.shell, p.key, p.until, p.need
GAMES, RADIO, NOTES, STORE, LAUNCHER = p.GAMES, p.RADIO, q.NOTES, p.STORE, q.LAUNCHER
OLD_HOME, OLD_STORE = "0.1.6", "0.1.4"
BLOCKED = {"Games", "Notes", "Camera"}
pair = ""


def shot(name):
    p.base.shot(f"{pair}-{name}")


def opens_on_home(name, pkg, why):
    """Opened with the keys, from Home's Apps."""
    shell(f"am force-stop {pkg}")   # opened anew, so it says so
    q.drawer(name)
    shell("logcat -b main -c")
    key("DPAD_CENTER")
    until(f"{why}: {name} opens from Home", lambda: f"{pkg} opened" in shell("logcat -d -s ShomerTest:I"), 20)
    p.ok(f"{why}: {name} opens from Home")


def kept_off(why):
    until(f"{why}: Home leaves the blocked apps out", lambda: not BLOCKED & q.drawer(), 90)
    names = q.drawer()
    shot("apps-" + why.replace(" ", "-"))
    need("Radio" in names and not BLOCKED & names, f"{why}: Home shows Radio and none of the blocked apps")
    listed = q.launcher_hidden()
    need(not any(n in listed for n in BLOCKED), f"{why}: nor are they in its Hidden apps")
    opens_on_home("Radio", RADIO, why)


def alerts_kept_off(why):
    notes = q.alerts()
    need(RADIO in notes and GAMES not in notes and NOTES not in notes, f"{why}: Home's Alerts has Radio's notification and none of theirs")


def everything_back():
    until("off: Home shows them again", lambda: BLOCKED <= q.drawer(), 90)
    p.ok("off: Home shows them again")
    shot("apps-off")
    opens_on_home("Games", GAMES, "off")


# ---- this Store, which hides blocked apps through Android ---------------------------------------------------

def old_home_and_messages(why):
    """Home 0.1.6 doesn't know that Messages can be blocked, and is no part of what keeps it shut. What it still shows is told here."""
    own.messages_blocked(why, ways=False)
    q.home()
    shot("messages-home")
    front = q.seen(LAUNCHER)
    names = q.drawer()
    shot("messages-apps")
    notes = q.alerts()
    shot("messages-alerts")
    print(f"SEEN: {why}, Home {OLD_HOME}: its first screen {front}; Messages in Apps: {'Messages' in names}; Alerts: {notes}", flush=True)
    key("HOME")
    key("ENVELOPE")
    own.shut_out(f"{why}: the Messages key on Home {OLD_HOME}", "pair-messages-key")
    if "While blocked" in notes:
        q.home()
        key("SOFT_LEFT")
        time.sleep(2)
        rows = [t for t in q.seen(LAUNCHER) if "While blocked" in t or "Messages" in t]
        print("its rows:", rows, flush=True)
        q.walk(LAUNCHER, rows[0])
        shot("messages-alert-chosen")
        key("DPAD_CENTER")
        print("SEEN: the alert opened gives:", own.shut_out(f"{why}: the alert on Home {OLD_HOME}", "pair-messages-alert"), flush=True)


def with_this_store():
    p.first_password()
    p.choose("Messages", "Blocked", "Blocked", car=False)
    p.choose("Camera", "Blocked", "Blocked", car=False)
    p.choose("Games", "Blocked", "Blocked")
    p.choose("Notes", "Blocked", "Blocked")
    p.switch(True)
    for when in ("on", "after a restart"):
        for pkg in (GAMES, NOTES):
            p.blocked(pkg, f"{when}, {pkg}")
        need(p.opens(RADIO) > 0, f"{when}: Radio opens")
        kept_off(when)
        if when == "on":
            alerts_kept_off(when)
        with p.part(f"Messages, {when}"):
            old_home_and_messages(when)
        if when == "on":
            p.restart()
    p.open_controls(p.FIRST)
    p.switch(False)
    everything_back()
    own.messages_there("off")
    # Exact old Home 0.1.6 AppRules.DOCK and Arrange.pages intentionally keep the trio
    # Phone/Messages/Contacts on Home, not duplicated in Apps pages. Test the actual location
    # and real keypad launch; the prior drawer-only assertion was impossible for a pinned app.
    q.home()
    until("restored Messages on the old Home dock",
          lambda: any(re.match(r"Messages(,|$)", t) for t in q.seen(LAUNCHER)), 90)
    shot("messages-back-dock")
    p.ok(f"off: Home {OLD_HOME} restores Messages on its dock")
    q.focus("Messages")
    key("DPAD_CENTER")
    until("old Home dock opens restored Messages",
          lambda: own.MESSAGES + "/" in own.in_front() and
          any(n.get("resource-id", "").endswith("/convoList") for n in p.ui().iter("node")), 40)
    p.ok("off: actual old Home D-pad dock action opens Messages")
    q.home()
    key("ENVELOPE")
    until("old Home Envelope key opens restored Messages",
          lambda: own.MESSAGES + "/" in own.in_front() and
          any(n.get("resource-id", "").endswith("/convoList") for n in p.ui().iter("node")), 40)
    p.ok("off: old Home Messages key opens Messages again")
    need("Messages" not in q.drawer(), f"off: Home {OLD_HOME} correctly keeps dock-only Messages out of Apps pages")
    shot("messages-back")


# ---- Store 0.1.4 as released, with its own screens. It only tells Home what is blocked -----------------------

def old_store():
    key("HOME")
    time.sleep(1)
    shell(f"am start -W -f 0x10008000 -n {STORE}/.MainActivity")   # afresh, on its first tab
    until("the old Store's list", lambda: len(p.titles()) > 1)
    time.sleep(2)


def old_controls():
    old_store()
    key("MENU")
    until("its menu", lambda: "Parental controls" in p.titles())
    p.pick("Parental controls")


def old_type(password):
    adb("shell", "input", "text", password)
    key("DPAD_CENTER")
    time.sleep(2.5)


def old_list():
    until("its list of apps", lambda: len(p.titles()) > 2 and p.titles()[0].startswith("Controls "), 30)


def old_choose(name):
    p.pick(name)
    until(f"{name} is Blocked", lambda: p.badge(name) == "Blocked", 20)


def old_open_row(name):
    """Whether the old Store itself offers to open this app, in the menu under a held OK."""
    old_store()
    key("DPAD_RIGHT", "DPAD_RIGHT")   # Installed; this Store reads the real release list, which may have the same names
    time.sleep(2)
    p.go(name)
    adb("shell", "input", "keyevent", "--longpress", "KEYCODE_DPAD_CENTER")
    until(f"{name}'s menu", lambda: "Uninstall" in p.titles())   # the row after Open
    rows = p.titles()
    shot("store-menu-" + name.lower())
    key("BACK")
    return "Open" in rows


def with_old_store():
    old_controls()
    until("its new password", lambda: p.visible("New password"))
    old_type(p.FIRST)
    until("the repeat", lambda: p.visible("Repeat password"))
    old_type(p.FIRST)
    old_list()
    old_choose("Games")
    old_choose("Notes")
    old_choose("Camera")
    rows = []
    while (now := p.focused()) not in rows:
        rows.append(now)
        key("DPAD_DOWN")
        time.sleep(0.25)
    key(*["DPAD_UP"] * 30)
    print(f"SEEN: Store {OLD_STORE} offers below that: {rows}", flush=True)
    p.pick("Controls off")
    until("its switch", lambda: "Controls on" in p.titles(), 20)
    shot("store-on")
    for when in ("on", "after a restart"):
        saved = shell(f"cat /data/data/{STORE}/shared_prefs/ordinary_parental.xml")
        need('name="enabled" value="true"' in saved and GAMES in saved and NOTES in saved, f"{when}: the old Store has the switch and both apps saved")
        kept_off(when)
        need(old_open_row("Radio"), f"{when}: the old Store offers to open Radio")
        need(not old_open_row("Games"), f"{when}: but not Games")
        if when == "on":
            need(p.notified(GAMES) and p.notified(NOTES), "on: Android still has the blocked apps' notifications, so Home has to leave them out")
            alerts_kept_off(when)
            print(f"SEEN: with Store {OLD_STORE}, Android itself {'still starts' if p.opens(GAMES) else 'does not start'} a blocked app when "
                  "something other than Home or the Store asks", flush=True)
            p.restart()
    old_controls()
    until("its password", lambda: p.visible("Parental controls password"))
    old_type(p.FIRST)
    old_list()
    p.pick("Controls on")
    until("its switch", lambda: "Controls off" in p.titles(), 20)
    everything_back()


def main():
    old_home = pair == "old-home"
    launcher = f"pair-apks/launcher-{OLD_HOME}.apk" if old_home else "phone-apks/launcher.apk"
    need("Success" in adb("install", "-t", "-g", launcher), f"{launcher} put on the phone")
    p.prepare((f"{GAMES}-1.0", f"{RADIO}-1.0", f"{NOTES}-1.0"), "app/build/outputs/apk/debug" if old_home else "pair-apks/store",
              old_store=not old_home, before=own.before)
    home, store = p.version(LAUNCHER), p.version(STORE)
    print(f"PAIR: Home {home} with Store {store}", flush=True)
    need((home == OLD_HOME) == old_home and (store == OLD_STORE) != old_home and home and store, "one of the two is the released one, the other is new")
    need("com.shomer.store.permission.READ_PARENTAL_STATE: granted=true" in shell(f"dumpsys package {LAUNCHER}"), "Home may read the parental state")
    shell(f"cmd package set-home-activity {LAUNCHER}/.HomeActivity")
    shell(f"cmd notification allow_listener {LAUNCHER}/{LAUNCHER}.NotifListener")
    for pkg in (GAMES, RADIO, NOTES):
        need(p.opens(pkg) == 1, f"{pkg} opens before any block")
    need(BLOCKED | {"Radio"} <= q.drawer(), "before: Home shows all three")
    shot("apps-before")
    opens_on_home("Games", GAMES, "before")

    with_this_store() if old_home else with_old_store()

    for pkg in (STORE, LAUNCHER, GAMES, RADIO, NOTES, own.MESSAGES, own.CAMERA):
        p.base.check_crash(pkg)
    p.ok("no crash of Home, the Store or the test apps, from the start to here")
    p.finish()
    print(f"PASS: Home {home} and Store {store} together.", flush=True)


if __name__ == "__main__":
    pair, = sys.argv[1:]
    assert pair in ("old-home", "old-store"), pair
    p.OUT.mkdir(exist_ok=True)
    try:
        main()
    except Exception:
        try:
            shot("failed")
            (p.OUT / f"{pair}-window.txt").write_text("\n".join(q.name(n) for n in p.ui().iter("node")), encoding="utf-8")
            (p.OUT / f"{pair}-logcat.txt").write_text(adb("logcat", "-b", "all", "-d", check=False), encoding="utf-8")
        except Exception as e:
            print("no diagnostics:", e)
        raise
