"""Disposable Android 11 actual system-app rollback; never targets a real app."""
import importlib.util, pathlib, time
spec=importlib.util.spec_from_file_location("selftest",pathlib.Path(__file__).with_name("self-update-e2e.py"))
s=importlib.util.module_from_spec(spec);spec.loader.exec_module(s)
p=s.p
pkg=p.GAMES
p.base.disposable_emulator()
p.adb("root");time.sleep(5);p.adb("wait-for-device")
p.adb("shell","avbctl disable-verification",check=False);p.adb("disable-verity",check=False)
s.reboot();p.adb("remount",check=False)
path="/system/app/StoreRollbackFixture"
p.shell(f"mkdir -p {path} && chmod 755 {path}",check=True)
p.adb("push",str(p.APPS/f"{pkg}-1.0.apk"),f"{path}/Fixture.apk")
p.shell(f"chmod 644 {path}/Fixture.apk; chcon -R u:object_r:system_file:s0 {path};sync",check=True)
s.reboot()
assert p.version(pkg)=="1.0"
p.prepare((),slowly=True)
def publish(version,removable=False,force=False):
    p.publish(pkg,"Games",version,force=force)
    if removable:p.LIST[0]["name"]+=" [removable]"
def refresh():
    p.store();p.menu("Check for updates")
    p.until("fixture catalog",lambda:p.visible("App list updated"),90)
def update(version):
    if p.version(pkg)!=version:
        p.tab("Updates");p.go("Games");p.key("SOFT_RIGHT")
    p.until("installed exact chosen fixture",lambda:p.version(pkg)==version,90)
    p.store()
def detail():
    p.tab("Installed");p.go("Games");p.key("DPAD_CENTER")
    p.until("fixture details",lambda:p.field("screen_title")=="Games")
p.LIST.clear();publish("1.0");publish("2.0",removable=True)
refresh();update("2.0")
# A marker alone, or a different signed APK with the same version, must not authorize removal.
asset=p.LIST[0]["assets"][0]; correct=asset.pop("digest")
refresh();detail();p.key("SOFT_LEFT")
p.until("missing digest protects the core",lambda:p.visible("Can't remove updates"))
assert not p.visible("Remove updates…") and p.version(pkg)=="2.0"
asset["digest"]="sha256:"+"0"*64
refresh();detail();p.menu("Remove updates…");p.pick("Restore")
p.until("different installed digest is refused",lambda:p.visible("Failed"))
assert p.version(pkg)=="2.0"
p.pick("OK")
asset["digest"]=correct
refresh();detail();p.menu("Remove updates…")
p.until("explicit restore confirmation",lambda:p.visible("App data may be erased") and p.visible("Restore") and p.visible("Cancel"))
p.pick("Restore")
p.until("system update removed and original still installed",lambda:p.version(pkg)=="1.0",90)
assert "/system/" in p.shell(f"pm path {pkg}")
if p.visible("Later"):p.pick("Later")
print("PASS exact Android update removal restores built-in package",flush=True)
p.LIST.clear();publish("1.0");publish("2.0",force=True);publish("3.0",removable=True)
refresh();update("3.0")
detail();p.key("SOFT_LEFT")
p.until("protected base floor explanation",lambda:p.visible("Can't remove updates"))
assert not p.visible("Remove updates…")
assert p.version(pkg)=="3.0"
p.base.check_crash(p.STORE)
print("PASS required/non-removable floor blocks factory rollback",flush=True)
