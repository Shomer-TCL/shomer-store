"""Parental controls with the real Store, Launcher, Car and Settings together on Android 11, all signed as the
phone's own apps are (with the emulator's public platform key). The car's screen is Car's own, on a picture
instead of the cable: what this can't show is a real car."""
import importlib.util
import pathlib
import re
import struct
import time

spec = importlib.util.spec_from_file_location("p", pathlib.Path(__file__).with_name("parental-e2e.py"))
p = importlib.util.module_from_spec(spec)
spec.loader.exec_module(p)
adb, shell, key, until, ui, need, ok = p.adb, p.shell, p.key, p.until, p.ui, p.need, p.ok
GAMES, RADIO, MAPS, CAR, STORE = p.GAMES, p.RADIO, p.MAPS, p.CAR, p.STORE
NOTES, LAUNCHER, SETTINGS = "com.shomer.test.notes", "com.shomer.launcher", "com.shomer.settings"


def shot(name):
    p.base.shot("phone-" + name)


# ---- the Launcher ------------------------------------------------------------------------------------------

def name(node):
    return node.get("content-desc") or node.get("text") or ""


def seen(pkg):
    return [name(n) for n in ui().iter("node") if n.get("package") == pkg and name(n)]


def home():
    key("HOME")
    until("Home", lambda: {"Alerts", "Apps"} <= set(seen(LAUNCHER)), 40)
    time.sleep(1)


def phone_in_front():
    """An app just opened on the car's display has the keys and is what the screen reader reads: back to the phone's own screen."""
    shell("am start --display 0 -a android.intent.action.MAIN -c android.intent.category.HOME -f 0x10000000")
    time.sleep(1)


def drawer(find=None):
    """Every name in the Apps pages. With [find], stops with that app focused."""
    home()
    key("SOFT_RIGHT")
    until("the Apps pages", lambda: any(re.fullmatch(r"\d+ of \d+", t) for t in seen(LAUNCHER)))
    names = set()
    for _ in range(12):
        time.sleep(0.8)
        now = seen(LAUNCHER)
        names.update(re.sub(r", (more than )?\d+ notifications?$", "", t) for t in now)
        if find and any(re.match(find + r"(,|$)", t) for t in now):
            focus(find)
            return names
        page = next((t for t in now if re.fullmatch(r"\d+ of \d+", t)), "1 of 1").split(" of ")
        if page[0] == page[1]:
            break
        key("SOFT_RIGHT")
    if find:
        raise RuntimeError(f"No {find} in the Apps pages: {sorted(names)}")
    return names


def focus(label):
    for _ in range(12):
        nodes = [n for n in ui().iter("node") if n.get("package") == LAUNCHER]
        box = lambda n: list(map(int, re.findall(r"-?\d+", n.get("bounds"))))
        at = next((n for n in nodes if n.get("focused") == "true"), None)
        to = next((n for n in nodes if re.match(label + r"(,|$)", n.get("content-desc", ""))), None)
        if at is None or to is None:
            time.sleep(0.5)
            continue
        if at is to:
            return
        a, b = box(at), box(to)
        key("DPAD_DOWN" if b[1] - a[1] > 8 else "DPAD_UP" if a[1] - b[1] > 8 else "DPAD_RIGHT" if b[0] > a[0] else "DPAD_LEFT")
        time.sleep(0.3)
    raise RuntimeError(f"Could not focus {label}")


def walk(pkg, wanted):
    """Down until the row whose name starts with [wanted] has the focus."""
    for _ in range(25):
        if any(n.get("focused") == "true" and any(name(k).startswith(wanted) for k in n.iter("node")) for n in ui().iter("node")
               if n.get("package") == pkg):
            return
        key("DPAD_DOWN")
        time.sleep(0.3)
    raise RuntimeError(f"No row {wanted}: {seen(pkg)}")


def launcher_hidden():
    """The Launcher's own list of hidden apps."""
    home()
    adb("shell", "input", "keyevent", "--longpress", "KEYCODE_SOFT_RIGHT")
    until("Home settings", lambda: "Home settings" in seen(LAUNCHER))
    walk(LAUNCHER, "Hidden apps")
    key("DPAD_CENTER")
    until("the hidden apps", lambda: "Home settings" not in seen(LAUNCHER) and any("idden apps" in t for t in seen(LAUNCHER)))
    time.sleep(1)
    return " | ".join(seen(LAUNCHER))


def alerts():
    home()
    key("SOFT_LEFT")
    time.sleep(2)
    found, before, same = set(), None, 0
    for _ in range(40):
        now = seen(LAUNCHER)
        found.update(now)
        same = same + 1 if now == before else 0   # the ring may move a few times before the list does
        if same == 6:
            break
        before = now
        key("DPAD_DOWN")
        time.sleep(0.3)
    return " | ".join(found)


# ---- Settings and Car --------------------------------------------------------------------------------------

def settings(page):
    """Opens one page afresh: the Store keeps Android from stopping Settings, so an older page would come back."""
    shell(f"am start -W -f 0x10008000 -n {SETTINGS}/.PageActivity --es com.shomer.settings.SCREEN {page}")
    title = {"apps": "Apps", "car_apps": "Car apps", "data_usage": "Data usage"}[page]
    until(f"Settings' {title} page", lambda: title in seen(SETTINGS)[:1], 30)
    time.sleep(3)


RING = bytes((61, 139, 255))


def ringed(nodes, raw):
    """The text in the row with the blue ring. Settings draws its own ring and tells Android no focus, so the
    picture says where it is."""
    w, h = struct.unpack("<II", raw[:8])
    start = len(raw) - w * h * 4
    for n in nodes:
        if n.get("package") != SETTINGS or not name(n):
            continue
        x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", n.get("bounds")))
        y = (y1 + y2) // 2
        if 0 <= y < h and any(raw[start + (y * w + x) * 4:][:3] == RING for x in range(max(0, min(x1, 12)))):
            return name(n)
    return None


def picture():
    adb("shell", "screencap", "/sdcard/ring.raw")
    adb("pull", "/sdcard/ring.raw", str(p.OUT / "ring.raw"))
    raw = (p.OUT / "ring.raw").read_bytes()
    (p.OUT / "ring.raw").unlink()
    return raw


def page_by_name(pkg):
    """An app's page in Settings, asked for by another app (Radio, which is allowed)."""
    shell(f"am start -W -f 0x10008000 -n {RADIO}/com.shomer.test.Main --es page {pkg}")
    until(f"Settings' page of {pkg}", lambda: pkg in seen(SETTINGS), 30)
    return seen(SETTINGS)


def settings_row(wanted):
    """Down to the Settings row that starts with [wanted]."""
    passed = []
    for _ in range(40):
        now = ringed(list(ui().iter("node")), picture())
        if now and now.startswith(wanted):
            return
        if len(passed) > 2 and now == passed[-1] == passed[-2]:
            break
        passed.append(now)
        key("DPAD_DOWN")
        time.sleep(0.3)
    raise RuntimeError(f"No Settings row {wanted}: went over {passed}; on screen {seen(SETTINGS)}")


def settings_list(page):
    settings(page)
    return down_the_list()


def data_usage():
    """Every row of Settings' Data usage, on mobile data and on Wi-Fi (the emulator may use either)."""
    found = settings_list("data_usage")
    settings("data_usage")
    settings_row("Show apps by")
    key("DPAD_RIGHT")
    until("the apps on Wi-Fi", lambda: ("Show apps by", "Wi-Fi") in zip(seen(SETTINGS), seen(SETTINGS)[1:]), 30)
    on_wifi = down_the_list()
    need("APPS ON MOBILE DATA" in found and "APPS ON WI-FI" in on_wifi, "Settings' Data usage read for mobile data and for Wi-Fi")
    return found + on_wifi


def no_data_rows(why, name=None):
    rows = data_usage()
    if name:
        shot(name)
    # An app Android has no name for would show as "app 10123".
    need("Radio" in rows and not {"Maps", "Notes", "Games", MAPS, NOTES, GAMES} & set(rows) and not any(re.fullmatch(r"app 1\d{4}", t) for t in rows),
         f"{why}: Settings' Data usage lists Radio and none of the blocked apps")


def down_the_list():
    found, before, same = [], None, 0
    for _ in range(60):
        now = seen(SETTINGS)
        found += [t for t in now if t not in found]
        same = same + 1 if now == before else 0   # the ring may move a few times before the list does
        if same == 4:
            break
        before = now
        key(*["DPAD_DOWN"] * 3)
        time.sleep(0.3)
    return found


def car_apps():
    """What Car offers Settings: package -> (label, chosen, only in the car)."""
    rows = shell("content query --uri content://com.shomer.aare.carapps/apps")
    found = re.findall(r"package=(\S+), label=(.*?), chosen=(\d), nav=\d, only_car=(\d)", rows)
    if not found:
        raise RuntimeError(f"Car's list: {rows}")
    return {pkg: (label, chosen == "1", only == "1") for pkg, label, chosen, only in found}


def tick_in_settings(pkg):
    """Ticks an app on Settings' Car apps page with the D-pad."""
    offered = car_apps()
    settings("car_apps")
    until("Car apps", lambda: any("shown on the car" in t.lower() for t in seen(SETTINGS)))
    settings_row(offered[pkg][0])
    shot("car-apps-before")
    key("DPAD_CENTER")
    time.sleep(1.5)
    shot("car-apps-after")
    now = car_apps()
    need(now[pkg][1], f"Settings adds {offered[pkg][0]} to the car's apps")
    place = lambda apps: sorted(apps, key=lambda a: (not apps[a][1], apps[a][0].lower())).index(pkg)
    need(place(now) < place(offered), f"its row moves up the page, from {place(offered) + 1} to {place(now) + 1}")
    ring = ringed(list(ui().iter("node")), picture())
    need((ring or "").startswith(offered[pkg][0]), f"and the ring goes with it: {ring}")


runs = 0


class CarScreen:
    """Car's own screen code, run without a cable (AARE's CarCheck)."""

    def __init__(self, pkg):
        global runs
        runs += 1
        self.id = f"r{runs}"
        shell("setprop debug.shomer.car open; logcat -b main -c")
        shell(f"nohup am instrument -w -e app {pkg} -e id {self.id} com.shomer.aare.test/net.prototux.aare.CarCheck "
              "</dev/null >/data/local/tmp/car.txt 2>&1 &")
        self.shown = self.said(r"shown (.*)").split(",")
        m = re.match(r"(\d+) opened (\w+)", self.said(r"display (.*)"))
        self.display, self.opened = m.group(1), m.group(2) == "true"
        if self.opened:
            self.said("(holding)")

    def said(self, what):
        got = []

        def look():
            m = re.search(rf"CarCheck\s*: {self.id} {what}", shell("logcat -d -s CarCheck:I"))
            got[:] = [m.group(1).strip()] if m else []
            return bool(m)
        try:
            until(f"the car screen: {what}", look, 60)
        except RuntimeError:
            print(shell("cat /data/local/tmp/car.txt; logcat -d -s CarCheck:I; logcat -d -t 200"), flush=True)
            raise
        return got[0]

    def close(self):
        shell("setprop debug.shomer.car close")
        return self.said("(let go.*)")

    def on_display(self, pkg):
        """The app is running on the car's display, by Android's own list."""
        parts = re.split(r"(?m)^Display #", shell("dumpsys activity activities"))
        return any(part.startswith(self.display + " ") and pkg + "/" in part for part in parts)


def pull_car_pictures():
    for f in shell(f"ls /data/data/{CAR}/files/").split():
        if f.endswith(".png"):
            adb("pull", f"/data/data/{CAR}/files/{f}", str(p.OUT / f"phone-{f}"), check=False)


# ---- one copy of each app ----------------------------------------------------------------------------------

def copies(activity):
    return len(re.findall(r"Hist #\d+: ActivityRecord\{\S+ u\d+ " + re.escape(activity) + r"[ }]", shell("dumpsys activity activities")))


def one_copy():
    opened = "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n"
    p.store()
    for pkg in (RADIO, RADIO, NOTES):
        shell(f"am start -W -a com.shomer.store.action.APP --es pkg {pkg}")
        time.sleep(1.5)
    need(p.field("screen_title") == "Notes", "the Store's page of an app, asked for another app, shows that one")
    need(copies(STORE + "/.AppActivity") == 1, "asked for three times, there is one page")
    shell(f"am start -W {opened} {STORE}/.MainActivity")
    p.store()
    need(copies(STORE + "/.MainActivity") == 1, "the Store is open once")
    home()
    shell(f"am start -W {opened} {LAUNCHER}/.HomeActivity")
    time.sleep(3)
    need(copies(LAUNCHER + "/.HomeActivity") == 1, "the Launcher, opened like an app, is still open once")
    need({"Alerts", "Apps"} <= set(seen(LAUNCHER)), "and Home shows")


# ---- the check --------------------------------------------------------------------------------------------

def kept_off(why):
    p.while_on(why)
    names = drawer()
    need("Radio" in names and not {"Maps", "Notes", "Games"} & names, f"{why}: the Launcher shows Radio and none of the blocked apps")
    listed = launcher_hidden()
    need(not any(n in listed for n in ("Maps", "Notes", "Games")), f"{why}: nor are they in its Hidden apps")
    notes = alerts()
    need(RADIO in notes and not any(x in notes for x in (GAMES, NOTES, MAPS)), f"{why}: Alerts has Radio's notification and none of theirs")
    apps = settings_list("apps")
    need("Radio" in apps and not {"Maps", "Notes", "Games"} & set(apps), f"{why}: Settings' Apps leaves them out")
    offered = car_apps()
    need(GAMES not in offered and NOTES not in offered, f"{why}: Settings' Car apps does not offer the blocked ones")
    need(offered.get(MAPS, ("", False, False))[2], f"{why}: Settings' Car apps offers the only-in-the-car one, marked so")


def set_up(before=None):
    """The real apps and the test apps on the phone, the Store its owner, our Launcher its home screen."""
    for apk in ("launcher", "aare", "aare-test", "settings"):
        result = adb("install", "-t", "-g", f"phone-apks/{apk}.apk")
        need("Success" in result, f"{apk} put on the phone")
    need("INJECT_EVENTS: granted=true" in shell(f"dumpsys package {CAR}"), "the apps have the rights they have on the phone")
    p.prepare((f"{GAMES}-1.0", f"{RADIO}-1.0", f"{MAPS}-1.0", f"{NOTES}-1.0"), before=before)
    # Installed before the Store here, so Android has to grant this once the Store brings the permission.
    for pkg in ("com.shomer.launcher", "com.shomer.settings", "com.shomer.aare"):
        need("com.shomer.store.permission.READ_PARENTAL_STATE: granted=true" in shell(f"dumpsys package {pkg}"),
             f"{pkg} may read the parental state")
    shell(f"cmd package set-home-activity {LAUNCHER}/.HomeActivity")
    shell(f"cmd notification allow_listener {LAUNCHER}/{LAUNCHER}.NotifListener")


def main():
    set_up()
    for pkg in (GAMES, RADIO, MAPS, NOTES):
        need(p.opens(pkg) == 1, f"{pkg} opens before any block")

    with p.part('before: everything is there, and Games is hidden by hand in the Launcher'):
        names = drawer()
        need({"Games", "Radio", "Maps", "Notes"} <= names, "before: the Launcher shows all four")
        shot("launcher-before")
        drawer("Games")
        adb("shell", "input", "keyevent", "--longpress", "KEYCODE_DPAD_CENTER")
        until("the app's options", lambda: "Hide from Apps" in seen(LAUNCHER))
        walk(LAUNCHER, "Hide from Apps")
        key("DPAD_CENTER")
        time.sleep(1)
        need("Games" not in drawer(), "Games is hidden by hand in the Launcher")
        need("Games" in launcher_hidden(), "and is in its Hidden apps")
        shot("launcher-hidden-before")
        need(all(x in alerts() for x in (GAMES, RADIO, MAPS, NOTES)), "before: Alerts has all four notifications")
        rows = data_usage()
        shot("data-usage-before")
        need({"Games", "Radio", "Maps", "Notes"} <= set(rows), f"before: Settings' Data usage lists all four")
        offered = car_apps()
        need({GAMES, RADIO, MAPS, NOTES} <= set(offered) and not any(v[2] for v in offered.values()), "before: Car can offer all four")

    with p.part('one copy of each app'):
        one_copy()

    with p.part('the block'):
        p.first_password()
        p.choose("Games", "Blocked", "Blocked")
        p.choose("Notes", "Blocked", "Blocked")
        p.choose("Maps", "Only in the car", "Car only")
        p.switch(True)
        for pkg in (GAMES, NOTES, MAPS):
            p.blocked(pkg, pkg)
        kept_off("On")
        no_data_rows("On", "data-usage-on")
        drawer()
        shot("launcher-on")

    with p.part('the car'):
        p.while_on("the car")
        screen = CarScreen(MAPS)
        need(MAPS not in screen.shown and not screen.opened and p.hidden(MAPS), "not added in Settings: the car neither shows nor opens it")
        tick_in_settings(MAPS)
        screen = CarScreen(GAMES)
        need(screen.shown == [MAPS], "added in Settings: the car's launcher shows it, and no blocked app")
        need(not screen.opened and p.hidden(GAMES), "the car won't open a blocked app")
        screen = CarScreen(MAPS)
        need(screen.opened and screen.on_display(MAPS), "the car opens the only-in-the-car app on its own display")
        need(copies(CAR + "/net.prototux.aare.launcher.CarLauncherActivity") <= 1, "Car's own screen is open at most once")
        phone_in_front()
        names = drawer()
        shot("launcher-while-in-car")
        need("Radio" in names and "Maps" not in names, "while the car shows it, the Launcher still doesn't")
        need(MAPS not in alerts(), "nor its notifications")
        need("Maps" not in settings_list("apps"), "nor Settings' Apps")
        for pkg, opens in ((MAPS, False), (GAMES, False), (RADIO, True)):
            page = page_by_name(pkg)
            if opens:
                need("Open" in page and "Blocked" not in page, f"another app asking Settings for {pkg}'s page, which is allowed, gets it")
            else:
                need({"Blocked", "by parental controls"} <= set(page) and not {"Open", "Notifications", "Permissions", "Force stop", "Uninstall"} & set(page),
                     f"another app asking Settings for {pkg}'s page sees only Blocked, by parental controls")
            shot("settings-by-name-" + pkg.rsplit(".", 1)[1])
        no_data_rows("While the car shows Maps", "data-usage-while-in-car")
        need(not p.hidden(MAPS) and screen.on_display(MAPS), "and all that time the car went on showing it")
        answer = screen.close()
        need("hidden=true" in answer and p.hidden(MAPS), "the car's screen gone: the app is hidden again at once")
        p.blocked(MAPS, "after the car")
        screen = CarScreen(MAPS)
        need(screen.opened and not p.hidden(MAPS), "opened in the car again")
        pids = shell(f"pidof {CAR}").split()
        need(pids, "Car is running")
        shell("kill -9 " + " ".join(pids))
        start = time.monotonic()
        until("the app hidden after Car died", lambda: p.hidden(MAPS), 30)
        took = time.monotonic() - start
        need(not set(pids) & set(shell(f"pidof {CAR}").split()), "Car's process was killed")
        need(took < 5, f"and the app was hidden again {took:.1f} s later")
        p.blocked(MAPS, "after Car died")
        pull_car_pictures()

    with p.part('uninstalling from Settings, as a way round'):
        p.while_on("uninstalling")
        settings("apps")
        settings_row("Radio")
        key("DPAD_CENTER")
        time.sleep(2)
        shot("settings-app")
        try:
            settings_row("Uninstall")
        except RuntimeError:
            ok("on: Settings has no Uninstall on an app's page")
        else:
            key("DPAD_CENTER")
            time.sleep(2)
            shot("settings-uninstall")
            for move in (None, "DPAD_RIGHT", "DPAD_RIGHT", "DPAD_DOWN"):
                if move:
                    key(move)
                if any(n.get("focused") == "true" and n.get("text", "").upper() == "OK" for n in ui().iter("node")):
                    key("DPAD_CENTER")
                    break
            time.sleep(4)
            shot("settings-uninstall-after")
            need(p.version(RADIO) == "1.0", "on: Uninstall in Settings removes nothing")
        for pkg in (GAMES, MAPS, RADIO):
            need("Success" not in shell(f"pm uninstall {pkg}") and p.version(pkg) == "1.0", f"on: Android refuses to uninstall {pkg}")

    with p.part('installs, an ordinary update, a required update'):
        # prepare() already published Radio 2.0. The real GitHub releases API has a unique
        # tag per release; a duplicate synthetic row invalidates the catalog rather than updating it.
        need(sum(r["tag_name"] == f"{RADIO}-2.0" for r in p.LIST) == 1, "ordinary Radio 2.0 is published exactly once")
        p.publish(GAMES, "Games", "2.0", force=True)
        p.while_on("installs and updates")
        shell(f"cmd jobscheduler run -f {STORE} 3001")
        until("the required update of a blocked app", lambda: p.version(GAMES) == "2.0", 90)
        time.sleep(3)
        p.blocked(GAMES, "after its required update")
        need(p.version(RADIO) == "1.0", "the ordinary update stayed out")
        p.update_off("Radio")
        shot("update-off")
        kept_off("After the required update")

    with p.part('the password'):
        p.open_controls()
        p.enter(p.WRONG)
        need(p.visible("Wrong password."), "a wrong password is refused")
        p.open_controls(p.FIRST)
        p.menu("Change password")
        p.enter(p.WRONG)
        need(p.visible("Wrong password."), "changing needs the present password")
        p.enter(p.FIRST)
        p.enter(p.SECOND)
        p.enter(p.SECOND)
        until("back in the list", lambda: p.badge("Parental controls") in ("On", "Off"))
        p.open_controls()
        p.enter(p.FIRST)
        need(p.visible("Wrong password."), "the old password is gone")

    with p.part('restart, off, on'):
        p.restart()
        for pkg in (GAMES, NOTES, MAPS):
            p.blocked(pkg, f"{pkg} after Android started again")
        need(p.opens(RADIO) >= 2, "Radio opens after Android started again")  # and tells its notification again
        kept_off("After Android started again")
        p.open_controls(p.SECOND)
        p.switch(False)
        p.while_off("everything back")
        names = drawer()
        need({"Radio", "Maps", "Notes"} <= names, "off: the Launcher shows them again")
        shot("launcher-off")
        need("Games" not in names and "Games" in launcher_hidden(), "off: the one hidden by hand is back in Hidden apps, not in Apps")
        need({"Radio", "Maps", "Notes", "Games"} <= set(settings_list("apps")), "off: Settings' Apps lists them again")
        rows = data_usage()
        need({"Radio", "Maps", "Notes", "Games"} <= set(rows), "off: Settings' Data usage lists them again")
        for pkg, times in ((GAMES, 2), (NOTES, 2), (MAPS, 3)):   # the car opened Maps too
            need(p.opens(pkg) >= times, f"off: {pkg} opens and kept its data")
        p.update_works("Radio", RADIO, "2.0")
        need(p.opens(RADIO) >= 2, "off: the updated Radio opens and kept its data")
        need("Success" in shell(f"pm uninstall {NOTES}"), "off: an app on the blocked list can be removed")
        p.publish(NOTES, "Notes", "1.0")
        p.store()
        p.menu("Check for updates")
        time.sleep(6)
        p.tab("New")
        need(p.state("Notes") == "New", "the removed app is in the Store's New tab")
        shot("store-new")
        key("SOFT_RIGHT")
        until("Notes is back", lambda: p.version(NOTES) == "1.0", 60)
        p.open_controls(p.SECOND)
        p.while_off("the choices kept")
        need(p.state("Notes") == "Blocked", "removed and installed again: still on the blocked list")
        need(p.state("Games") == "Blocked" and p.state("Maps") == "Car only", "off: the choices and the password are kept")
        p.switch(True)
        for pkg in (GAMES, NOTES, MAPS):
            p.blocked(pkg, f"{pkg}, on again")
        kept_off("On again")
    for pkg in (STORE, LAUNCHER, SETTINGS, CAR, GAMES):
        p.base.check_crash(pkg)
    p.finish()
    print("PASS: parental controls with the real Launcher, Car and Settings.")


if __name__ == "__main__":
    p.OUT.mkdir(exist_ok=True)
    try:
        main()
    except Exception:
        try:
            shot("failed")
            (p.OUT / "phone-window.txt").write_text("\n".join(name(n) for n in ui().iter("node")), encoding="utf-8")
            (p.OUT / "phone-logcat.txt").write_text(adb("logcat", "-d", check=False), encoding="utf-8")
            pull_car_pictures()
        except Exception as e:
            print("no diagnostics:", e)
        raise
