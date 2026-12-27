# Putting Shomer Store in the ROM

Target: TCL Flip 2, Android 11 (API 30). None of this has been tried on a phone yet.

## 1. The APK

- Put the APK at `/system/priv-app/ShomerStore/ShomerStore.apk` (dir 0755, file 0644, context `u:object_r:system_file:s0`).
- It must be signed with the **production key**, the same key as every other Shomer app. The store only installs APKs signed with the certificate set at build time (see 4).
- The store is the only installer on the phone. As device owner it is kept running by Android itself, through its `DeviceAdminService` (`.core.OwnerService`): bound when it becomes the owner (that is when it locks installs), at the start of the phone, after its own update, and again if the process is killed.
- From 0.1.5 on the store is not `android:persistent`, so it can update itself from the releases like any other app; the update goes to /data and keeps the privileges the copy in /system has. Up to 0.1.4 it was persistent, and Android refuses every update of a persistent system app ("Persistent apps are not updateable"). So **a phone gets this only with a ROM that has 0.1.5 or newer in /system**, and a store release that asks for a new privileged permission still needs a ROM: Android gives an updated system app no privilege its /system copy does not ask for. Never put `android:persistent` back.
- From 0.1.7 on the store updates other persistent system apps too (System UI): same platform key, higher `versionCode`, a release like any other app. The update is prepared at once and put in by "Restart now" in the store; a restart by the phone's own menu does not do it (`core/SystemUpdate.kt`). It needs no line in the privapp-permissions file. A version that keeps stopping is taken off again, so /system must always hold a good one.
- TCL's stock framework also refuses every install after boot while `sys.system_server.install.enable=1` (vendor `build.prop`); the error shows as "INSTALL_FAILED_INSUFFICIENT_STORAGE: Failed rename". The ROM must set it to `0` and make `def_allow_install_app` true (framework overlay) or Settings.System `install_enable` 0.

## 2. Privileged permissions

Copy `docs/privapp-permissions-com.shomer.store.xml` to `/system/etc/permissions/`.
It must list every privileged permission in the manifest. If the ROM has `ro.control_privapp_permissions=enforce` and one is missing, the phone does not boot.

Note: on Android 11, `CLEAR_APP_USER_DATA`, `GRANT_RUNTIME_PERMISSIONS` and `REVOKE_RUNTIME_PERMISSIONS` are `signature|installer`, so a priv-app signed with our key may not get them. The store does these jobs through device-owner calls first (`clearApplicationUserData`, `setPermissionGrantState`), so being device owner matters.

## 3. Device owner

The store must be device owner. It uses that to block other installs, block uninstall/disable of itself and the core apps, hide apps and set permissions. Two ways:

**a) Pre-seed the files (no adb needed).** On first boot, before system_server starts (an init `post-fs-data` step, only if the files are missing), write:
- `/data/system/device_owner_2.xml` (example: `docs/device_owner_2.xml`)
- `/data/system/device_policies.xml` (example: `docs/device_policies.xml`)

Both `system:system`, mode `0600`, context `u:object_r:system_data_file:s0`. Check the examples against a real Android 11 phone where `dpm set-device-owner` was run (pull both files); the format must match exactly.

**b) adb, once:** `adb shell dpm set-device-owner com.shomer.store/.core.AdminReceiver` (works only before any account is added).

After a factory reset, (a) runs again; (b) has to be done again.

## 4. Build-time settings (`gradle.properties` or `-P...`)

| Setting | Meaning |
| --- | --- |
| `STORE_ALLOWED_CERT_SHA256` | SHA-256 of the cert every installable APK must carry (lower-case hex, no colons). Empty = the store's own cert. For the ROM build, leave empty and sign the store with the production key, or set the production cert's hash. |
| `STORE_RELEASES_REPO` | Where releases come from. Default `Shomer-TCL/releases`. |
| `STORE_INDEX_PUBKEY` | Base64 EC P-256 public key for the signed `index.json`. Empty = read GitHub releases directly. |
| `STORE_PROTECTED_PACKAGES` | Core apps that can't be uninstalled, disabled, hidden or force-stopped. Holds the Shomer core apps: store `com.shomer.store`, settings `com.shomer.settings`, car `com.shomer.aare`, phone `com.shomer.phone`, messages `com.shomer.messages`, contacts `com.shomer.contacts`, launcher `com.shomer.launcher`, keyboard `com.shomer.keyboard`, camera `com.shomer.camera`, clock `com.shomer.clock`, plus the system core (android, phone, systemui, stock Settings `com.android.settings`, providers (calendar included), the file picker `com.android.documentsui`, permissioncontroller, networkstack, telecom, bluetooth, nfc). Stock Settings stays protected because Android still opens some of its screens. The stock apps the Shomer ones replace (launcher3, dialer, mms, contacts, the stock keyboard, the setup wizard) are not in the list: the store re-enables and unhides every protected package, which would bring them back. Add any core app a new ROM swaps in. |

Signing (env vars): `STORE_KEYSTORE`, `STORE_KEYSTORE_PASSWORD`, `STORE_KEY_ALIAS`, `STORE_KEY_PASSWORD`. Without them the build uses the Android debug key (dev only). Sign the production build offline, on a machine that holds the key. The key never goes into this repo or into CI.

## 5. What the store does on the phone

- Sets user restrictions `no_install_apps`, `no_install_unknown_sources(_globally)` and `no_debugging_features`, and turns `adb_enabled` off (best-effort). In normal locked operation its own installer may briefly lift install restrictions for its sessions.
- There is no Store PIN enrollment or developer menu. The future authenticated companion can request the same limited Store-operated install/ADB policy for one expiry-bounded session; see the [companion contract](../README.md#private-developer-session-companion-contract). Do not deploy the interface with shared debug or public test signing keys. Firmware and OS-level Developer Options are unchanged.
- **Guard:** on every package add/replace, and every 10 minutes while the phone is awake, any app that is not a system app and not signed with the allowed cert is force-stopped and uninstalled (hidden and disabled if uninstall fails). **This includes any TCL or carrier apps preloaded in /data**: move them to /system or add them to the system image.
- Checks for updates every 3 hours and after boot. If any newer release of an installed app is marked `[force]`, it installs the latest one silently.

## 6. Checklist for the ROM

- [ ] APK in `/system/priv-app/ShomerStore/`, signed with the production key
- [ ] privapp XML in `/system/etc/permissions/`
- [ ] device owner set (pre-seeded files or adb)
- [ ] protected list matches the ROM's core apps (the Shomer names are in; recheck if the ROM adds or swaps a core app)
- [ ] no third-party apps left in /data (the guard will remove them)
- [ ] remove or disable any other installer UI (e.g. the stock package installer's launcher entry) if wanted
