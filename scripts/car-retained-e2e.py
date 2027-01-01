"""Exact retained whole-phone Car session closure path using the original assertion."""
import importlib.util,pathlib
spec=importlib.util.spec_from_file_location("own",pathlib.Path(__file__).with_name("ownapps-e2e.py"))
own=importlib.util.module_from_spec(spec);spec.loader.exec_module(own)
own.phone=own.our_contacts=True
p=own.p
p.OUT.mkdir(exist_ok=True)
p.base.disposable_emulator()
own.q.set_up(own.before)
p.first_password()
p.choose("Maps","Only in the car","Car only")
p.switch(True)
own.choose_all("Blocked")
# This is the original full session test including the Store's Binder acknowledgment,
# exact session-end proof, night mode restored, no remaining process, restart and allow again.
own.car_of_the_phone()
p.base.check_crash(own.STORE)
p.base.check_crash(own.CAR)
p.finish()
print("PASS exact retained whole-phone original Car closure journey",flush=True)
