"""Run only the ordinary Store state contract on the disposable emulator left by base smoke test."""
import importlib.util
from pathlib import Path

spec = importlib.util.spec_from_file_location("android_e2e", Path(__file__).with_name("android-e2e.py"))
assert spec is not None and spec.loader is not None
base = importlib.util.module_from_spec(spec)
spec.loader.exec_module(base)

def main():
    base.disposable_emulator()
    assert base.packages() == {base.PACKAGE}, base.packages()
    # An unsigned/untrusted shell caller cannot read the signature-protected provider.
    denied = base.adb("shell", "content", "query", "--uri", "content://com.shomer.store.parental/state", check=False)
    assert "Permission Denial" in denied or "SecurityException" in denied, denied
    base.install_exact("app/build/outputs/apk/androidTest/debug", test=True)
    # Raw output includes the Activity.RESULT_OK code; normal -w prints only the stream.
    result = base.adb("shell", "am", "instrument", "-w", "-r", "com.shomer.store.test/com.shomer.store.OrdinaryPolicyInstrumentation")
    print(result, flush=True)
    assert "PASS ordinary provider:" in result and "INSTRUMENTATION_CODE: -1" in result, result
    print("PASS signature permission rejects untrusted shell; same-signed instrumentation verifies read-only state.")
if __name__ == "__main__":
    main()
