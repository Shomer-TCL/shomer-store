"""Launch the exact retained production-endpoint APK, not the local server fixture."""
import importlib.util, pathlib
spec=importlib.util.spec_from_file_location("base",pathlib.Path(__file__).with_name("android-e2e.py"))
b=importlib.util.module_from_spec(spec);spec.loader.exec_module(b)
b.disposable_emulator()
b.adb("shell","wm","size","240x320"); b.adb("shell","wm","density","160")
b.install_exact("app/build/outputs/apk/release")
b.launch(b.ACTIVITY)
b.until("production Store list",lambda:len(b.titles())>0,90)
b.check_crash(b.PACKAGE)
b.shot("production-launch")
print("PASS exact production endpoint APK launched on Android 11")
