"""Real Store hide/unhide behavior, disposable Android 11 only, using local synthetic releases."""
import importlib.util
import pathlib
import time

spec=importlib.util.spec_from_file_location("parental",pathlib.Path(__file__).with_name("parental-e2e.py"))
p=importlib.util.module_from_spec(spec)
spec.loader.exec_module(p)
NOTES="com.shomer.test.notes"

def refresh():
    p.menu("Check for updates")
    p.until("catalog refreshed",lambda: p.visible("App list updated."),60)

def app(tab,name,action):
    p.store()
    p.tab(tab)
    p.pick(name)
    p.until(name+" details",lambda:p.field("screen_title")==name)
    p.menu(action)
    time.sleep(1.5)
    p.key("BACK")
    p.until("Store returned",lambda:p.field("screen_title")=="Store")

def unhide(name):
    p.store()
    p.menu("Hidden in Store")
    p.until("unhide menu",lambda:p.visible("Hidden in Store"))
    p.pick(name)

def before():
    p.publish(p.GAMES,"Games","2.0")
    p.publish(NOTES,"Notes fixture","1.0")

def main():
    p.prepare((f"{p.GAMES}-1.0",f"{p.RADIO}-1.0"),before=before)
    p.store()
    p.until("two updates visible",lambda:p.badge("Games")=="Update" and p.badge("Radio")=="Update",60)
    app("New","Notes fixture","Hide from Store")
    p.store(); p.tab("New")
    p.need("Notes fixture" not in p.titles(),"new app hidden")
    p.need(p.version(NOTES) is None or p.version(NOTES)=="","not accidentally installed")
    app("Updates","Games","Hide this update")
    app("Updates","Radio","Hide future updates")
    p.store(); p.tab("Updates")
    p.until("no optional updates",lambda:p.visible("Everything is up to date"),60)
    p.key("SOFT_LEFT")
    p.until("Store menu",lambda:p.field("soft_left")=="Close")
    p.need("Update all" not in p.titles(),"hidden updates excluded from batch")
    p.key("BACK")
    p.tab("Installed"); p.pick("Radio")
    p.until("Radio detail",lambda:p.field("screen_title")=="Radio")
    p.need(p.field("soft_right")!="Update","hidden update cannot be installed from installed details")
    p.key("SOFT_LEFT")
    p.until("installed app options",lambda:p.field("soft_left")=="Close")
    p.go("Hide from app menu")  # existing device/launcher action, intentionally not activated
    p.go("Show updates in Store")  # independent visibility preference
    p.key("BACK","BACK")
    p.restart(); p.store(); p.tab("Updates")
    p.until("hides survive reboot",lambda:p.visible("Everything is up to date"),60)
    p.publish(p.GAMES,"Games","3.0")
    refresh(); p.tab("Updates")
    p.until("newer version revealed",lambda:p.badge("Games")=="Update",60)
    # Once a fresh catalog reveals the next version, the old one-time preference
    # must be cleared durably: no stale entry in hidden management, even if that
    # next release temporarily disappears later.
    p.need('update:'+p.GAMES not in p.shell(f"cat /data/data/{p.STORE}/shared_prefs/store_visibility.xml"),"one-time hide cleared durably")
    app("Updates","Games","Hide future updates")
    # Mark the existing release as required; do not duplicate a tag.
    next(r for r in p.LIST if r["tag_name"]==p.GAMES+"-3.0")["name"]="Games [force]"
    p.shell(f"cmd jobscheduler run -f {p.STORE} 3001")
    p.until("hidden required update installed",lambda:p.version(p.GAMES)=="3.0",90)
    p.store(); p.tab("Updates")
    p.until("required update still hidden in Store",lambda:p.visible("Everything is up to date"),60)
    p.need(p.version(p.RADIO)=="1.0","ordinary hidden update not installed")
    unhide("Radio")
    p.store(); p.tab("Updates")
    p.until("Radio update unhidden",lambda:p.badge("Radio")=="Update",60)
    unhide("Notes fixture")
    p.store(); p.tab("New")
    p.go("Notes fixture")
    p.ok("all hidden app/update journeys passed")
    p.finish()

if __name__=="__main__":
    main()
