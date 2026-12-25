"""Store 0.1.4 as published, updated to this one: the password, the switch and the blocked list stay.
Runs on the disposable emulator after parental-state-e2e.py. 0.1.4's own check leaves the state behind."""
import importlib.util
import subprocess
from pathlib import Path

spec = importlib.util.spec_from_file_location("android_e2e", Path(__file__).with_name("android-e2e.py"))
assert spec is not None and spec.loader is not None
base = importlib.util.module_from_spec(spec)
spec.loader.exec_module(base)
STORE = base.PACKAGE
TEST = STORE + ".test"


def prefs(name):
    return base.adb("shell", "run-as", STORE, "cat", f"shared_prefs/{name}.xml")


def instrument(name, *more):
    # Longer than the helper's own limit: the check sits out a wait of 30 seconds.
    result = subprocess.run(["adb", "shell", "am", "instrument", "-w", "-r", *more, f"{TEST}/{STORE}.{name}"], timeout=150,
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True).stdout
    print(result, flush=True)
    assert "INSTRUMENTATION_CODE: -1" in result, result
    return result


def install(path, *how):
    result = base.adb("install", "-t", *how, path)
    assert "Success" in result, result


def main():
    base.disposable_emulator()
    assert base.packages() == {STORE, TEST}, base.packages()
    for pkg in (TEST, STORE):
        base.adb("uninstall", pkg)
    install("store-0.1.4/store.apk")
    install("store-0.1.4/test.apk")
    assert "versionName=0.1.4" in base.adb("shell", "dumpsys", "package", STORE)
    assert "PASS ordinary provider:" in instrument("OrdinaryPolicyInstrumentation")
    # That check ends with the switch off. Turn it on in its file, as its own screen would have saved it.
    base.adb("shell", "am", "force-stop", STORE)
    base.adb("shell", "run-as", STORE, "sed", "-i",
             '\'s/name="enabled" value="false"/name="enabled" value="true"/\'', "shared_prefs/ordinary_parental.xml")
    assert 'name="enabled" value="true"' in prefs("ordinary_parental"), prefs("ordinary_parental")
    lock = prefs("parental_lock")
    assert 'name="hash"' in lock

    new, = Path("app/build/outputs/apk/debug").glob("*.apk")
    test, = Path("app/build/outputs/apk/androidTest/debug").glob("*.apk")
    install(str(new), "-r")
    install(str(test), "-r")
    assert "versionName=0.1.4" not in base.adb("shell", "dumpsys", "package", STORE)
    assert prefs("parental_lock") == lock, "the update itself touched the password"
    assert "PASS update from Store 0.1.4:" in instrument("ParentalInstrumentation", "-e", "upgraded", "1")
    base.check_crash(STORE)
    print("PASS: Store 0.1.4 updated in place keeps the password, its wait, the switch, the list and the number.")


if __name__ == "__main__":
    main()
