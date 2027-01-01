"""Messages, Camera and Car blocked by the parental controls, with the real apps as they were released.
"store": the Store alone beside them, signed with a throwaway key as an ordinary app, so it can only suspend Messages.
"phone": with our Launcher, Settings, Car and Contacts from their full-parental branches, all signed as the phone's own
apps are, so its screens go off as well.
Texts come in through the emulator's own radio. Uses the helpers of phone-e2e.py and parental-e2e.py."""
import importlib.util
import pathlib
import re
import sys
import time

spec = importlib.util.spec_from_file_location("q", pathlib.Path(__file__).with_name("phone-e2e.py"))
q = importlib.util.module_from_spec(spec)
spec.loader.exec_module(q)
p = q.p
adb, shell, key, until, ui, need, part, field, titles = p.adb, p.shell, p.key, p.until, p.ui, p.need, p.part, p.field, p.titles
GAMES, RADIO, MAPS, CAR, STORE = p.GAMES, p.RADIO, p.MAPS, p.CAR, p.STORE
MESSAGES, CAMERA, CONTACTS, PHONE = "com.shomer.messages", "com.shomer.camera", "com.shomer.contacts", "com.shomer.phone"
RELEASED = {MESSAGES: "0.1.4", CAMERA: "0.1.1", CONTACTS: "0.1.4", PHONE: "0.1.7"}
STOCK = ("com.android.messaging", "com.android.camera2")   # the ROM has neither
FRIEND, OTHER = "2025550111", "2025550107"
WHITELIST = "2580"
DRAFT = "ShomerSyntheticDraft"
phone = False   # the mode
our_contacts = False   # Contacts from its full-parental branch (phone-apks/contacts.apk), not the released one


def shot(name):
    p.base.shot("own-" + name)


def seen_text():
    return " | ".join(q.name(n) for n in ui().iter("node") if q.name(n))


def tap(what):
    """Taps the first thing with this id or, else, this text."""
    nodes = list(ui().iter("node"))
    hit = next((n for n in nodes if n.get("resource-id", "").endswith("/" + what)), None)
    if hit is None:
        hit = next((n for n in nodes if re.fullmatch(what, q.name(n))), None)
    if hit is None:
        raise RuntimeError(f"nothing called {what} to tap: {seen_text()}")
    p.base.tap_node(hit)
    time.sleep(1.5)


def inside(node):
    return " ".join(q.name(n) for n in node.iter("node") if q.name(n))


def press(what, steps=12):
    """Goes down with the D-pad (and up again) to what has this text and presses OK, as on the phone, which has no touch
    screen to speak of."""
    seen = []
    for n in range(2 * steps):
        at = next((n for n in ui().iter("node") if n.get("focused") == "true"), None)
        if at is not None and at.get("class") == "android.widget.ListView":   # the ring is on the list, the row is the selected one
            at = next((n for n in at.iter("node") if n.get("selected") == "true"), at)
        seen.append(inside(at) if at is not None else "nothing")
        if re.search(what, seen[-1]):
            key("DPAD_CENTER")
            time.sleep(1.5)
            return
        key("DPAD_DOWN" if n < steps else "DPAD_UP")
        time.sleep(0.4)
    raise RuntimeError(f"the D-pad finds no {what}: {seen}; on the screen: {seen_text()}")


def in_front():
    return " ".join(re.findall(r"(?:mR|topR)esumedActivity[:=] ?ActivityRecord\{\S+ u\d+ (\S+)", shell("dumpsys activity activities")))


def screens(pkg):
    """Every open screen of this app, in whichever app's task."""
    return sorted(set(re.findall(r"Hist #\d+: ActivityRecord\{\S+ u\d+ (" + re.escape(pkg) + r"/[^ }]+)", shell("dumpsys activity activities"))))


# ---- before the Store owns the phone -----------------------------------------------------------------------

def before():
    for pkg, v in RELEASED.items():
        own = pkg == CONTACTS and our_contacts   # built like a release
        apk = pathlib.Path("phone-apks/contacts.apk") if own else p.APPS / f"{pkg}-{v}.apk"
        need("Success" in adb("install", "-g", str(apk), wait=180), f"{pkg} {p.version(pkg)}, {'from its full-parental branch' if own else 'as released'}, put on the phone")
    for pkg in STOCK:
        print(f"{pkg} taken off:", shell(f"pm uninstall --user 0 {pkg}").strip(), flush=True)
    print(shell(f"cmd role add-role-holder android.app.role.SMS {MESSAGES}; dumpsys deviceidle whitelist +{MESSAGES}"), flush=True)
    until("Messages takes the texts", texts_go_to_messages, 30)


def texts_go_to_messages():
    return bool(re.search(r"name=android\.app\.role\.SMS\s+holders=com\.shomer\.messages\b", shell("dumpsys role")))


# ---- texts -------------------------------------------------------------------------------------------------

def saved_texts():
    return shell("content query --uri content://sms/inbox --projection address:body")


def send(text):
    """A text from outside, through the emulator's console, and whether Android's own store of texts has it."""
    answer = p.host("adb", "-s", "emulator-5554", "emu", "sms", "send", FRIEND, text)
    try:
        until(f"the text {text!r}", lambda: text in saved_texts(), 40)
    except RuntimeError:
        print("console:", answer, "| saved:", saved_texts(), flush=True)
        return False
    return True


def cards():
    """Messages' notifications: whether Android hides each of them."""
    out = shell("dumpsys notification --noredact")
    found = []
    for record in re.split(r"(?=NotificationRecord\()", out)[1:]:
        if f"pkg={MESSAGES} " in record[:200]:
            m = re.search(r"mHidden=+(\w+)", record)
            found.append(m.group(1) == "true" if m else None)
    return found


def alarms(anew=False):
    """How often a notification of Messages made a sound, buzzed or lit up since the last count [anew], by Android's
    own event log."""
    if anew:
        shell("logcat -b events -G 4M; logcat -b events -c")
        return 0
    return len(re.findall(r"notification_alert.*" + re.escape(MESSAGES), shell("logcat -b events -d")))


def shade(name=None):
    key("HOME")
    shell("cmd statusbar expand-notifications")
    time.sleep(2)
    text = seen_text()
    if name:
        shot(name)
    shell("cmd statusbar collapse")
    time.sleep(1)
    return text


# ---- Messages ----------------------------------------------------------------------------------------------

def messages_list():
    shell(f"am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {MESSAGES}/.ui.MainActivity")

    def there():
        if "SoftkeyConfigActivity" in in_front():   # the first start's soft key set-up
            key("BACK")
            time.sleep(1)
        return ".ui.MainActivity" in in_front() and any(n.get("resource-id", "").endswith("/convoList") for n in ui().iter("node"))
    until("the list of chats", there, 60)
    time.sleep(1)
    return seen_text()


def whitelist_screen():
    key("HOME")
    time.sleep(1)
    shell(f"am start -W -f 0x18000000 -n {MESSAGES}/{MESSAGES}.ui.settings.ChatFilterActivity")


def type_there(password):
    adb("shell", "input", "text", password)
    key("DPAD_CENTER")
    time.sleep(1.5)


def drafts():
    return sorted(set(re.findall(r'<\w+ name="draft_[^\n]+', shell(f"cat /data/data/{MESSAGES}/shared_prefs/*.xml"))))


def whitelist_lock():
    return shell(f"cat /data/data/{MESSAGES}/shared_prefs/chat_filter_lock.xml")


def compose(body, to=OTHER):
    """Writes a text in the chat with this number, with keys."""
    shell(f"am start -W -a android.intent.action.SENDTO -d smsto:{to} -p {MESSAGES}")
    until("the chat", lambda: "ThreadActivity" in in_front(), 40)
    time.sleep(2)
    adb("shell", "input", "text", body)
    until("the text being written", lambda: any(q.name(n) == body for n in ui().iter("node")), 20)


kept = {}


def alerts_on():
    """A wiped emulator starts as a phone that isn't set up yet, and Android then keeps every notification silent until
    the status bar's flags change for the first time, as its first set-up does (NotificationManagerService, onStart)."""
    shell("cmd statusbar disable-for-setup true")
    time.sleep(1)
    shell("cmd statusbar disable-for-setup false")
    time.sleep(1)


def messages_before():
    alerts_on()
    print("the Messages list:", messages_list(), flush=True)
    alarms(anew=True)
    key("HOME")
    need(send("Before the block"), "a text that arrives before the block is saved")
    until("its notification", lambda: False in cards(), 30)
    time.sleep(2)
    need("Before the block" in shade("messages-before-shade"), "before: its notification is in the shade")
    try:
        until("the sound", lambda: alarms() > 0, 20)
        p.ok("before: and it made a sound")
    except RuntimeError:
        p.fail("before: and it made a sound: " + shell("logcat -b events -d | grep notification_ | tail -8"))
    whitelist_screen()
    until("the new whitelist password", lambda: "New password" in seen_text(), 30)
    type_there(WHITELIST)
    until("the second time", lambda: "Type it again" in seen_text(), 20)
    type_there(WHITELIST)
    until("the whitelist's settings", lambda: "Which chats to show" in seen_text(), 30)
    compose(DRAFT)
    key("HOME")
    time.sleep(3)
    kept["drafts"], kept["lock"] = drafts(), whitelist_lock()
    need(DRAFT in str(kept["drafts"]), f"a draft is saved: {kept['drafts']}")
    need("hash" in kept["lock"], "and the whitelist password")
    messages_list()   # in the recent apps
    # Another app's screen, with a text of Messages begun on top of it. An ordinary app's Store can't close that one.
    shell(f"am start -W -n {RADIO}/com.shomer.test.Main --es sms smsto:{OTHER}")
    until("a text begun from another app", lambda: MESSAGES + "/" in in_front(), 30)
    need(any(MESSAGES in line for line in recents()), "before: Messages is among the recent apps")
    if not phone:
        key("BACK")
        time.sleep(1)
        key("BACK")
        time.sleep(1)
        print("SEEN: left open in another app:", screens(MESSAGES), flush=True)
    key("HOME")


def android_has(pkg):
    """Android's own line about this app for the phone's user, and the screens that are switched off."""
    state = shell(f"dumpsys package {pkg}")
    state = state[state.index("Packages:"):]
    user = re.search(r"User 0: .*(?:installed|suspended)=.*", state)
    off = re.search(r"disabledComponents:((?:\s+\S+\.\S+(?=\n|$))+)", state)
    return user.group(0) if user else "", " ".join(off.group(1).split()) if off else ""


def store_said():
    return " / ".join(shell("logcat -d -s ShomerParental:V ShomerStore:W").splitlines()[1:][-6:])


def recents():
    return re.findall(r"\* Recent #\d+: .*", shell("dumpsys activity recents"))


def ways_in():
    main = "-a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
    yield "its icon", f"am start -W {main} -n {MESSAGES}/.ui.MainActivity"
    yield "an sms link", f"am start -W -a android.intent.action.SENDTO -d smsto:{OTHER}"
    yield "an sms link to look at", f"am start -W -a android.intent.action.VIEW -d sms:{OTHER}"
    yield "something shared", f"am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT hello -p {MESSAGES}"
    yield "Android's list of notification settings", f"am start -W -a android.intent.action.MAIN -c android.intent.category.NOTIFICATION_PREFERENCES -p {MESSAGES}"
    yield "a touched notification", f"am start -W -n {MESSAGES}/.notify.NotificationOpenActivity"
    yield "a link inside another app", f"am start -W -n {RADIO}/com.shomer.test.Main --es sms smsto:{OTHER}"


def shut_out(why, name=None):
    """What came up instead. Nothing of Messages may be open anywhere, not even behind it."""
    time.sleep(2.5)
    left = screens(MESSAGES)
    now = seen_text()
    if name:
        shot(name)
    need(not left and MESSAGES + "/" not in in_front(), f"{why} does not open Messages {left}; on the screen: {now[:160]}")
    key("BACK")
    key("HOME")
    time.sleep(1)
    return now


def messages_blocked(why, ways=True):
    p.while_on(why)
    print("the Store said:", store_said(), flush=True)
    user, off = android_has(MESSAGES)
    need("suspended=true" in user and "hidden=false" in user, f"{why}: Android holds Messages back, but it is there: {user}")
    if phone:
        need(".ui." in off, f"{why}: and its screens are off, among them {off}")
    need(texts_go_to_messages(), f"{why}: it still is the app that takes the texts")
    need("Blocked by parental controls" in shell("cat /data/system/device_policies.xml"), f"{why}: our words are kept for Android's dialog")
    alarms(anew=True)
    text = f"While blocked, {why}"
    need(send(text), f"{why}: a text that arrives now is saved")
    time.sleep(10)
    now = cards()
    need(now and all(x is True for x in now), f"{why}: Android hides every notification of Messages ({len(now)} of them)")
    need(alarms() == 0, f"{why}: no sound")
    need(MESSAGES + "/" not in in_front() and not screens(MESSAGES), f"{why}: and nothing of it is on the screen {screens(MESSAGES)}")
    need("While blocked" not in shade("messages-blocked-shade"), f"{why}: the text is not in the shade")
    kept.setdefault("texts", []).append(text)
    if phone:
        need(not p.in_launcher(MESSAGES), f"{why}: not among the launcher's apps")
    if ways:
        need(not any(MESSAGES in line for line in recents()), f"{why}: gone from the recent apps")
        for n, (way, command) in enumerate(ways_in()):
            shell(command)
            now = shut_out(f"{why}: {way}", f"messages-way-{n}")
            if way == "an sms link":
                need("Blocked by parental controls" in now, f"{why}: and Android says why, in our words")
        key("ENVELOPE")
        shut_out(f"{why}: the Messages key", "messages-way-key")


def messages_from_contacts_and_phone(blocked):
    """The two apps that offer to send a text. Not blocked: it does open, so what is pressed here is the right thing."""
    def came(app, name):
        if blocked:
            shut_out(f"sending a text from {app}", name)
            return
        try:
            until("Messages", lambda: MESSAGES + "/" in in_front(), 15)
            p.ok(f"before: sending a text from {app} opens Messages")
        except RuntimeError:
            p.fail(f"before: sending a text from {app} opens Messages; in front {in_front()}: {seen_text()[:160]}")
        key("HOME")
        time.sleep(1)
    when = "blocked" if blocked else "allowed"
    contact_page()
    shot("contacts-page")
    press("Send SMS")
    came("Contacts", f"messages-from-contacts-{when}")
    p.base.check_crash(CONTACTS)
    shell(f"am start -W -f 0x10008000 -a android.intent.action.DIAL -d tel:{FRIEND} -p {PHONE}")
    until("the number in Phone", lambda: PHONE in in_front(), 40)
    time.sleep(2)
    key("MENU")
    time.sleep(1.5)
    shot("phone-menu")
    tap("Send SMS")
    came("Phone", f"messages-from-phone-{when}")
    p.base.check_crash(PHONE)


def messages_there(why):
    """Messages as before the block, with every text that came meanwhile."""
    print("the Store said:", store_said(), flush=True)
    user, off = android_has(MESSAGES)
    need("suspended=false" in user and "hidden=false" in user, f"{why}: Android holds nothing back: {user}")
    need(not off, f"{why}: every screen of Messages is back {off}")
    need(p.in_launcher(MESSAGES), f"{why}: it is among the launcher's apps")
    need(texts_go_to_messages(), f"{why}: it is still the app that takes the texts")
    need("parental controls" not in shell("cat /data/system/device_policies.xml"), f"{why}: our words are gone from Android's dialog")
    now = shade("messages-back-shade")
    print(f"SEEN: {why}, the shade:", now, "| hidden:", cards(), flush=True)
    listed = messages_list()
    shot("messages-back-list")
    need(kept["texts"][-1] in listed, f"{why}: the list shows the last text that came meanwhile: {listed[:300]}")
    everything = saved_texts()
    need(all(t in everything for t in kept["texts"]), f"{why}: all {len(kept['texts'])} texts that came meanwhile are there")


def messages_back(why):
    messages_there(why)
    need(set(kept["drafts"]) <= set(drafts()), f"{why}: the draft is there {drafts()}")
    need(whitelist_lock() == kept["lock"], f"{why}: the whitelist password is unchanged")
    whitelist_screen()
    until("the whitelist password is asked", lambda: "Whitelist password" in seen_text(), 30)
    type_there("1111")
    need("Wrong password" in seen_text(), f"{why}: a wrong whitelist password is refused")
    key("DEL", "DEL", "DEL", "DEL")
    type_there(WHITELIST)
    until("the whitelist's settings", lambda: "Which chats to show" in seen_text(), 30)
    p.ok(f"{why}: the right one opens it")
    key("HOME")


# ---- Camera ------------------------------------------------------------------------------------------------

def friend_uri():
    m = re.search(r"_id=(\d+)", shell("content query --uri content://com.android.contacts/contacts --projection _id --where \"display_name='Friend'\""))
    return f"content://com.android.contacts/contacts/{m.group(1)}"


def contact_page():
    shell(f"am start -W -f 0x10008000 -a android.intent.action.VIEW -d {friend_uri()} -p {CONTACTS}")
    until("the contact", lambda: "Send SMS" in seen_text(), 40)
    time.sleep(1)


def make_friend():
    shell("content insert --uri content://com.android.contacts/raw_contacts --bind account_type:n: --bind account_name:n:")
    raw = re.findall(r"_id=(\d+)", shell("content query --uri content://com.android.contacts/raw_contacts --projection _id"))[-1]
    data = f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{raw} --bind mimetype:s:vnd.android.cursor.item/"
    shell(data + "name --bind data1:s:Friend")
    shell(data + f"phone_v2 --bind data1:s:{FRIEND} --bind data2:i:2")
    print("the contact:", friend_uri(), flush=True)


CAMERA_WAYS = ("STILL_IMAGE_CAMERA", "STILL_IMAGE_CAMERA_SECURE", "IMAGE_CAPTURE", "IMAGE_CAPTURE_SECURE", "VIDEO_CAMERA", "VIDEO_CAPTURE")


def camera_opens(why):
    shell(f"am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p {CAMERA}")
    try:
        until("Camera in front", lambda: CAMERA + "/" in in_front(), 40)
        p.ok(f"{why}: Camera opens")
    except RuntimeError:
        p.fail(f"{why}: Camera opens; in front: {in_front()}")
    time.sleep(2)
    shot("camera-open")
    key("HOME")
    time.sleep(1)


def camera_blocked(why):
    p.while_on(why)
    until("Camera hidden", lambda: p.hidden(CAMERA), 30)
    need(not p.in_launcher(CAMERA), f"{why}: Camera is not among the launcher's apps")
    need(not screens(CAMERA) and not any(CAMERA in line for line in recents()), f"{why}: nor open, nor among the recent apps")
    asks = [f"-a android.media.action.{a}" for a in CAMERA_WAYS] + [f"-n {CAMERA}/.CameraLauncher", f"-n {CAMERA}/.CameraActivity", f"-n {CAMERA}/.QrScannerActivity"]
    for ask in asks:
        answer = shell(f"am start -W {ask}")
        time.sleep(1)
        need("Error" in answer and "amera" not in in_front(), f"{why}: {ask} opens no camera: {answer.strip().splitlines()[-1][:120]}; in front {in_front()}")
    key("CAMERA")
    adb("shell", "input", "keyevent", "--longpress", "KEYCODE_CAMERA")
    time.sleep(2)
    need("amera" not in in_front(), f"{why}: a camera key opens none either, in front {in_front()}")
    key("HOME")


def photo_in_messages(why):
    """A photo asked for in a text that is being written."""
    compose("KeepThis", "2025550123")
    tap("btnAttach")
    shot("camera-from-messages-menu")
    press("^Attach$")
    press("^Camera$")
    shot("camera-from-messages-choice")
    press("^Photo$")
    time.sleep(2)
    shot("camera-from-messages")
    need("No camera app found on this phone" in seen_text(), f"{why}: Messages says there is no camera: {seen_text()[:200]}")
    key("DPAD_CENTER")
    time.sleep(1)
    if "No camera app" in seen_text():
        key("BACK")
    time.sleep(1)
    shot("camera-from-messages-after")
    need("ThreadActivity" in in_front() and "KeepThis" in seen_text(), f"{why}: and the text being written is still there: {seen_text()[:200]}")
    key("HOME")
    p.base.check_crash(MESSAGES)


def photo_in_contacts(why):
    """A photo asked for in a contact that is being made and, where it can be, in one that is there. (Contacts 0.1.4
    crashes by itself when one with only a number is changed.)"""
    shell(f"am start -W -f 0x10008000 -a android.intent.action.INSERT -t vnd.android.cursor.dir/contact --es name KeepName -p {CONTACTS}")
    photo_in_form(f"{why}, a new contact", "KeepName")
    if our_contacts:
        contact_page()
        press("^Edit contact$", 25)
        until("the form", lambda: "EditContactActivity" in in_front(), 40)
        time.sleep(2)
        key("MOVE_END")
        shell("input text Typed")
        photo_in_form(f"{why}, a contact that is there", "FriendTyped")


def photo_in_form(why, name):
    until("the contact's form", lambda: "EditContactActivity" in in_front() and name in seen_text(), 40)
    time.sleep(2)
    shot(f"contacts-form-{name}")
    press("(?i)change photo")
    shot(f"contacts-photo-choice-{name}")
    press("(?i)take photo|take a photo")
    shot(f"camera-from-contacts-{name}")
    need(CONTACTS + "/" in in_front() and name in seen_text(), f"{why}: Contacts stays on its form, the name is still in it: {in_front()} {seen_text()[:200]}")
    key("HOME")
    p.base.check_crash(CONTACTS)


# ---- Car ---------------------------------------------------------------------------------------------------

def car_line(on):
    line = "Car is blocked, so only-in-the-car apps are too."
    need(p.visible(line) == on, f"parental controls {'say' if on else 'no longer say'}: {line}")


class Session(q.CarScreen):
    """A whole car session, Car's own, with a made-up car on the other end (AARE's CarCheck)."""

    def __init__(self, pkg):
        q.runs += 1
        self.id = f"r{q.runs}"
        shell("setprop debug.shomer.car open; logcat -b main -c")
        shell(f"nohup am instrument -w -e session true -e app {pkg} -e id {self.id} com.shomer.aare.test/net.prototux.aare.CarCheck "
              "</dev/null >/data/local/tmp/car.txt 2>&1 &")
        self.night = self.said(r"night before (.*)")
        self.picture = self.said(r"first picture in the car (.*)")
        m = re.match(r"(-?\d+) opened (\w+) (.*)", self.said(r"display (.*)"))
        self.display, self.opened = m.group(1), m.group(2) == "true"
        print("the session:", self.picture, m.group(0), flush=True)
        self.said("(holding)")


def handles_the_cable():
    return CAR in shell("cmd package query-activities --brief -a android.hardware.usb.action.USB_ACCESSORY_ATTACHED")


def car_with_only_the_store():
    """A small app under Car's name, which knows nothing of ending a session, as an older Car."""
    need("start=true" in p.car("car_open", MAPS) and not p.hidden(MAPS), "Car shows the only-in-the-car app")
    key("HOME")
    p.open_controls(p.FIRST)
    p.choose("Car", "Blocked", "Blocked", car=False)
    car_line(True)
    shot("car-blocked-controls")
    until("Car hidden", lambda: p.hidden(CAR), 30)
    p.blocked(MAPS, "Car blocked while it showed Maps")
    need(p.opens(CAR) == 0, "Car itself can't be opened")
    p.open_controls(p.FIRST)
    p.choose("Car", "Allowed", "Allowed", car=False)
    car_line(False)
    need(not p.hidden(CAR), "allowed again: Car is back")
    need("start=true" in p.car("car_open", MAPS) and not p.hidden(MAPS), "and shows the only-in-the-car app again")
    p.car("car_closed")
    p.blocked(MAPS, "after the car")


def car_settings_page(name):
    """Settings' page of the car's apps, whatever it says."""
    q.settings("car_apps")
    text = " | ".join(q.seen(q.SETTINGS))
    shot(name)
    return text


def settings_front():
    key("HOME")
    shell(f"am start -W -f 0x10008000 -a android.intent.action.MAIN -n {q.SETTINGS}/.ScreenActivity")
    time.sleep(3)
    rows = q.down_the_list()
    return rows


def car_of_the_phone():
    need(handles_the_cable(), "before: Car is asked when a car's cable is plugged in")
    need("Car apps" in settings_front(), "before: Settings has its Car apps row")
    q.tick_in_settings(MAPS)
    session = Session(MAPS)
    need(session.picture.startswith("true") and session.opened and session.on_display(MAPS),
         f"a car session runs and shows the only-in-the-car app: {session.picture}")
    q.phone_in_front()
    p.open_controls(p.FIRST)
    p.choose("Car", "Blocked", "Blocked", car=False)
    car_line(True)
    shot("car-blocked-controls")
    said = shell("logcat -d -s ShomerParental:V CarCheck:I")
    print("the end of the session:", "\n".join(said.splitlines()[-8:]), flush=True)
    end = re.search(rf"{session.id} session ended, (.*); night (\S+); left (\w+); hidden=(\w+)", said)
    # The phone can kill the now-closed provider before Binder sends its response. Require
    # actual completion of this exact session and a successful goodbye BEFORE that lost
    # acknowledgment, never treat unrelated Binder failure alone as success.
    after_end = said[end.end():] if end else ""
    acknowledged = "the car session: true" in after_end
    goodbye = re.search(rf"{session.id} goodbye in the car true", after_end)
    lost_ack = re.search(r"ShomerParental: end the car session\s*\n[^\n]*ShomerParental: android\.os\.DeadObjectException", after_end)
    ended = end is not None and (acknowledged or goodbye is not None and lost_ack is not None and goodbye.end() < lost_ack.start())
    need(ended, "blocking Car ended the exact running session before successful or lost Binder acknowledgment")
    if end:
        need(end.group(2) == session.night and end.group(3) == "false" and end.group(4) == "true",
             f"cleanly: the night mode is as before ({session.night}), nothing of the session is left: {end.group(0)}")
    until("Car hidden", lambda: p.hidden(CAR), 30)
    need(not shell(f"pidof {CAR}").strip(), "Car no longer runs")
    p.blocked(MAPS, "Car blocked during a session")
    need(not handles_the_cable(), "blocked: nothing answers a car's cable")
    text = car_settings_page("settings-car-blocked")
    need("Car is blocked" in text, f"blocked: Settings' Car apps page says so: {text}")
    need("Car apps" not in settings_front(), "blocked: Settings has no Car apps row")
    shot("settings-front-car-blocked")
    p.restart()
    until("Car still hidden", lambda: p.hidden(CAR), 30)
    p.blocked(MAPS, "Car blocked, after Android started again")
    p.open_controls(p.FIRST)
    need(p.state("Car") == "Blocked", "the choice is still there")
    p.choose("Car", "Allowed", "Allowed", car=False)
    car_line(False)
    need(not p.hidden(CAR) and handles_the_cable(), "allowed again: Car answers a car's cable")
    need(q.car_apps().get(MAPS, ("", False, False))[1:] == (True, True), "and still has Maps among the car's apps, only in the car")
    need("Maps" in car_settings_page("settings-car-back"), "Settings' Car apps page works again")
    screen = q.CarScreen(MAPS)
    need(screen.opened and screen.on_display(MAPS), "and Car shows it in the car")
    need(not {MESSAGES, CAMERA} & set(screen.shown), "the car's launcher has neither Messages nor Camera")
    q.phone_in_front()
    screen.close()
    p.blocked(MAPS, "after the car")
    q.pull_car_pictures()


# ---- Home and Settings -------------------------------------------------------------------------------------

def home_shows(blocked, why):
    if not blocked:
        # Reading the texts in Messages took its notification away.
        need(send(f"{why}, for Home"), f"{why}: a text for Home's Alerts")
    q.home()
    front = q.seen(q.LAUNCHER)
    shot("home-" + ("blocked" if blocked else "allowed"))
    names = q.drawer()
    shot("apps-" + ("blocked" if blocked else "allowed"))
    notes = q.alerts()
    shot("alerts-" + ("blocked" if blocked else "allowed"))
    apps = q.settings_list("apps")
    print(f"{why}: Home {front}; Apps {sorted(names)}; Alerts {notes}; Settings {apps}", flush=True)
    everywhere = {t.split(",")[0] for t in front} | names
    if blocked:
        need(not {"Messages", "Camera"} & everywhere, f"{why}: Home has neither Messages nor Camera, not on its first screen and not in Apps")
        need(MESSAGES not in notes and not any(t in notes for t in kept["texts"]), f"{why}: nor a text in its Alerts")
        need(not {"Messages", "Camera"} & set(apps), f"{why}: Settings' Apps has neither")
    else:
        need({"Messages", "Camera"} <= everywhere, f"{why}: Home has Messages and Camera")
        need(f"{why}, for Home" in notes or "Messages" in notes or "new message" in notes, f"{why}: its Alerts have a text")
        need({"Messages", "Camera", "Car"} <= set(apps), f"{why}: Settings' Apps has all three")


# ---- the check ---------------------------------------------------------------------------------------------

def choose_all(choice):
    p.open_controls(p.FIRST)
    for name in ("Messages", "Camera"):
        p.choose(name, choice, choice, car=False)
        shot(f"controls-{name.lower()}-{choice.lower()}")


def main():
    if phone:
        q.set_up(before)
    else:
        p.prepare((f"{GAMES}-1.0", f"{RADIO}-1.0", f"{MAPS}-1.0", f"{CAR}-9.9"), slowly=True, before=before)
    make_friend()
    with part("before any block"):
        messages_from_contacts_and_phone(False)
        messages_before()
        camera_opens("before")
        if phone:
            home_shows(False, "before")
    with part("the choices"):
        p.first_password()
        names = p.names_down()
        need({"Messages", "Camera", "Car"} <= set(names), f"Messages, Camera and Car can be chosen: {names}")
        need("Store" not in names and "Home" not in names, "and not the Store or Home")
        p.go("Messages")
        key("DPAD_CENTER")
        time.sleep(1.5)
        shot("messages-choices")
        key("BACK")
        p.choose("Maps", "Only in the car", "Car only")
        p.switch(True)
    with part("Messages blocked"):
        choose_all("Blocked")
        messages_blocked("on")
    with part("a text from Contacts and Phone"):
        messages_from_contacts_and_phone(True)
    with part("Camera blocked"):
        camera_blocked("on")
        photo_in_contacts("on")
    if phone:
        with part("Home and Settings"):
            home_shows(True, "on")
    with part("Android starts again"):
        p.restart()
        messages_blocked("after a restart", ways=phone)
        camera_blocked("after a restart")
    with part("Messages allowed, Camera blocked"):
        p.open_controls(p.FIRST)
        need(p.state("Messages") == "Blocked" and p.state("Camera") == "Blocked", "the choices are still there")
        p.choose("Messages", "Allowed", "Allowed", car=False)
        messages_back("allowed again")
        camera_blocked("Messages allowed again")
        photo_in_messages("on")
    with part("controls off"):
        p.open_controls(p.FIRST)
        p.choose("Messages", "Blocked", "Blocked", car=False)
        messages_blocked("blocked again", ways=False)
        p.open_controls(p.FIRST)
        p.switch(False)
        p.while_off("everything back")
        messages_back("controls off")
        need(not p.hidden(CAMERA) and p.in_launcher(CAMERA), "off: Camera is back")
        camera_opens("off")
        if phone:
            home_shows(False, "off")
        p.open_controls(p.FIRST)
        p.switch(True)
        messages_blocked("on again", ways=False)
        camera_blocked("on again")
        need(send("The very last"), "texts still come in")
    with part("Car"):
        car_of_the_phone() if phone else car_with_only_the_store()
    with part("everything allowed again"):
        choose_all("Allowed")
        kept["texts"].append("The very last")
        messages_back("everything allowed")
        camera_opens("everything allowed")
    for pkg in (STORE, MESSAGES, CAMERA, CONTACTS, PHONE, CAR) + ((q.LAUNCHER, q.SETTINGS) if phone else ()):
        p.base.check_crash(pkg)
    p.finish()
    print("PASS: Messages, Camera and Car.", flush=True)


if __name__ == "__main__":
    mode, = sys.argv[1:]
    assert mode in ("store", "phone"), mode
    phone = our_contacts = mode == "phone"
    p.OUT.mkdir(exist_ok=True)
    try:
        main()
    except Exception:
        try:
            shot("failed")
            (p.OUT / "own-window.txt").write_text(seen_text(), encoding="utf-8")
            (p.OUT / "own-logcat.txt").write_text(adb("logcat", "-b", "all", "-d", check=False), encoding="utf-8")
        except Exception as e:
            print("no diagnostics:", e)
        raise
