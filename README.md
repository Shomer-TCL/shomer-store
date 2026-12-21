# Shomer Store

The app store and installer for Shomer phones (TCL Flip 2, Android 11). Package `com.shomer.store`.

- Lists apps from [Shomer-TCL/releases](https://github.com/Shomer-TCL/releases) and the apps on the phone (icon or a generic one), with a menu toggle to show system apps.
- Actions per app: install, update, choose version, uninstall, open, hide, disable/enable, force stop, clear data, clear cache, permissions (view/grant/revoke), app info (version, size).
- Installs silently (no prompts) as a privileged system app and device owner.
- Only installs APKs signed with the allowed certificate (any package name; the key decides). Refuses downgrades. "Install from file" (a D-pad file picker) follows the same rules.
- Updates are optional, except: if any newer release of an installed app is marked `[force]`, the store installs the latest one silently.
- Blocks other installation routes by default. A guard removes anything that doesn't pass, including during a temporary authorized developer session.
- 100% D-pad: Up/Down to move, Left/Right to switch tabs, OK to open, hold OK for actions, left soft key for the menu, Back or the right soft key to go back.

## Releases

See the releases repo README. In short: tag `<package>-<versionName>` (e.g. `com.shomer.clock-1.2.0`), one APK per release, `[force]` in the title makes it a forced update.

## Private developer-session companion contract

There is no developer option or PIN enrollment in the Store UI. No companion ships here. The Store is locked by default and ignores all previous saved PIN/mode settings.

- Reserve application ID `com.shomer.store.unlocker` for the companion. The Store bound service is `com.shomer.store/com.shomer.store.core.DeveloperUnlockService` and requires `com.shomer.store.permission.REQUEST_DEVELOPER_SESSION` (declare it as a use in the companion). Bind the explicit component, wrap its Binder in an Android Messenger, and supply a reply Messenger. No intent action starts a session.
- Send Message `what=1`, `arg1` = whole minutes 1–240, `arg2` = caller correlation integer. The result is Message `what=2`, same `arg2`, `arg1` = 0 granted, 1 denied/unknown message, 2 invalid duration, 3 already active, 4 platform unavailable. Only result 0 includes Bundle long `expiresAtElapsedRealtimeMs` in the Store device's elapsed-realtime clock; it is also the maximum authorized deadline. A missing or lost result is not proof of a grant. In the future companion, keep the reply Binder private and verify the response sender is the installed Store UID before trusting it. One live session cannot be extended/replaced; a new request may be made after expiry.
- Caller identity is checked per IPC: Android Messenger supplies the Binder sending UID; Store requires the same Android user, exactly one package for that UID, the reserved installed package mapped to that UID, the signature permission, and one exact matching **current** APK signer on both Store and companion. A hidden action, private distribution, or reserved package name is not protection. Sign production Store and companion with the same private production certificate. **Never deploy this access on production devices with a debug, public test or shared untrusted key.** A debug-signed Store will not authenticate a production-signed companion; matching test keys are for isolated test devices only.
- The Store owns the committed boot identity and elapsed deadline, not the Binder client or companion. Unbinding, process loss or uninstall of the **companion** after admission does not end it. An ordinary Store process restart restores only a committed, unexpired session in the same verified boot. Reboot or an unreliable boot identity re-locks; no saved boolean or old PIN record can grant access. Store commits a non-restorable preparation record and arms an independent elapsed-realtime expiry alarm before applying policy, commits the active grant before acknowledging it, and reconciles at startup and during the existing Guard sweep. Android can defer alarm delivery, suppress broadcasts while Store is force-stopped, or refuse device-policy operations; this is not a hard real-time OS lease. Failed policy operations return unavailable, revoke Store authorization and trigger relock/reconciliation whenever Android permits.
- This only changes the same Store-owned install restrictions, debugging restriction and ADB setting that the old Store mode controlled. It does not enable Android's general Developer Options UI, add a new system privilege or suspend the Guard that checks/removes disallowed apps.

## ROM prerequisites

The normal package is `com.shomer.store`, launcher
`com.shomer.store.MainActivity`, minimum Android 11. A sideloaded APK is only
suitable for unprivileged viewing and testing; it is not a drop-in production
installer. The production image needs all of these independently:

- **Privileged system placement:** install the production APK under the intended
  partition's `priv-app` directory. Ship
  [the permission allowlist](docs/privapp-permissions-com.shomer.store.xml)
  under that same partition's `etc/permissions`; a normal sideload or an XML
  entry on a different partition does not grant privileged permissions.
- **Device owner:** provision the existing Store admin during managed device
  setup for the Store's device-policy restrictions and applicable management
  calls. Device owner does not make an app a system app and does not grant
  every manifest permission. Check signature/installer-only permissions
  separately on the actual ROM.
- **Usage access:** StorageStatsManager's per-package storage totals depend on
  `PACKAGE_USAGE_STATS` and Android's usage-access AppOp. Verify it for the
  production package/user if that screen needs the data; without it the app
  falls back to APK size. This access is independent of device owner.
- **Signing/package policy:** use the intended offline production signing
  identity and verify the production protected-package list and allowlist
  against the exact ROM. Never deploy an emulator/debug signer.

See [ROM integration](docs/ROM-INTEGRATION.md) for the existing configuration.
The emulator checks below do not validate or change reboot, owner, package
enforcement, or installation policy.

## Build

```
./gradlew assembleRelease
```

Without signing environment variables the existing local configuration uses the Android debug key for development only. Production signing and release publication are manual. See [ROM integration](docs/ROM-INTEGRATION.md) for the production key and build settings.

## Tests

[Store emulator E2E](https://github.com/Shomer-TCL/shomer-store/actions/workflows/android-e2e.yml)
uses JDK 17, Gradle 9.7.1, AGP 9.4.1 and SDK 36. It runs regular host tests
with synthetic fixtures, builds with a throwaway debug key and installs just
the Store on a fresh offline Android 11 emulator. It verifies About reports
no device owner, operates only the app display toggle, and checks the test
did not change the package list or ADB setting. It does not exercise install,
uninstall, update, device owner provisioning, reboot, or production guard
enforcement. Run it manually, or by changing the workflow file on main.

## Code

- `dpad/`: key handling for a phone with no touch screen.
- `ui/`: list screens, dialogs, the actions menu.
- `core/`: releases, download, verify, install, policy (device owner), guard, developer mode, updates.

Private repo: the silent-install approach was studied from another project with no licence; this code is our own.
