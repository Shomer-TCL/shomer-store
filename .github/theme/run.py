#!/usr/bin/env python3
"""Pictures of the Store's screens in Light and Dark on a disposable emulator, with a small app list of its own."""
import http.server
import json
import subprocess
import sys
import threading
import time
from pathlib import Path

STORE, APPS, PORT = "com.shomer.store", Path("testapps-out"), 8099
LIST = []


def adb(*args):
    out = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=120)
    print("$", *args, (out.stdout + out.stderr).strip()[-200:], flush=True)
    return out.stdout


def publish(pkg, name, version, force=False):
    f = APPS / f"{pkg}-{version}.apk"
    LIST.append({"tag_name": f"{pkg}-{version}", "name": name + (" [force]" if force else ""), "draft": False,
                 "body": f"{name} {version} (versionCode {version[0]}).\n\nA test app.\n\n- Faster start.\n- Bigger text in the list.\n",
                 "assets": [{"name": f.name, "size": f.stat().st_size, "browser_download_url": f"http://10.0.2.2:{PORT}/{f.name}"}]})


class Handler(http.server.SimpleHTTPRequestHandler):
    def do_GET(self):
        apk = self.path.endswith(".apk")
        data = (APPS / Path(self.path).name).read_bytes() if apk else json.dumps([] if "page=2" in self.path else LIST).encode()
        self.send_response(200)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        # An app comes slowly, so that its progress can be seen.
        step = len(data) // 20 + 1 if apk else len(data) + 1
        for at in range(0, len(data), step):
            self.wfile.write(data[at:at + step])
            self.wfile.flush()
            if apk:
                time.sleep(1)

    def log_message(self, *args):
        pass


# None is required: the Store would start to put it on at once, over its own pictures.
publish("com.shomer.test.games", "Games", "2.0")
publish("com.shomer.test.radio", "Radio", "2.0")
publish("com.shomer.test.maps", "Maps", "1.0")
threading.Thread(target=http.server.ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever, daemon=True).start()

adb("root")   # only to open the Store's inner screens straight away and to forget the test password
time.sleep(4)
adb("wait-for-device")
for apk in ("com.shomer.test.games-1.0", "com.shomer.test.radio-1.0", "com.shomer.test.notes-1.0"):
    adb("install", str(APPS / f"{apk}.apk"))
assert "Success" in adb("install", "-t", "-g", str(next(Path("app/build/outputs/apk/debug").glob("*.apk"))))
adb("shell", "wm size 240x320; wm density 160; settings put system screen_off_timeout 1800000; wm dismiss-keyguard")
adb("shell", "svc wifi enable")
adb("shell", f"appops set {STORE} REQUEST_INSTALL_PACKAGES allow")
adb("shell", "settings delete secure enabled_input_methods; settings delete secure default_input_method")
adb("shell", "mkdir -p /sdcard/Download/Music /sdcard/Download/Books")
adb("push", str(APPS / "com.shomer.test.maps-1.0.apk"), "/sdcard/Download/maps.apk")
time.sleep(3)
sys.exit(subprocess.run([sys.executable, ".github/theme/theme_pics.py", STORE, ".github/theme/plan.json", "shots"]).returncode)
