# Shomer Store

The app store and installer for Shomer phones (TCL Flip 2, Android 11). Package `com.shomer.store`.

- Lists apps from [Shomer-TCL/releases](https://github.com/Shomer-TCL/releases) and the apps on the phone (icon or a generic one), with a menu toggle to show system apps.
- Actions per app: install, update, choose version, uninstall, open, hide, disable/enable, force stop, clear data, clear cache, permissions (view/grant/revoke), app info (version, size).
- Installs silently (no prompts) as a privileged system app and device owner.
- Only installs APKs signed with the allowed certificate (any package name; the key decides). Refuses downgrades. "Install from file" (a D-pad file picker) follows the same rules.
- Updates are optional, except: if any newer release of an installed app is marked `[force]`, the store installs the latest one silently.
- Blocks every other way of installing apps. A guard removes anything that doesn't pass. A PIN-locked developer mode allows adb.
- 100% D-pad: Up/Down to move, Left/Right to switch tabs, OK to open, hold OK for actions, left soft key for the menu, Back to go back.

## Releases

See the releases repo README. In short: tag `<package>-<versionName>` (e.g. `com.shomer.clock-1.2.0`), one APK per release, `[force]` in the title makes it a forced update.

## Build

```
./gradlew assembleRelease
```

Without the signing env vars this signs with the Android debug key (dev only). See [docs/ROM-INTEGRATION.md](docs/ROM-INTEGRATION.md) for the production key, build-time settings and how to put the store in the ROM.

## Code

- `dpad/`: key handling for a phone with no touch screen.
- `ui/`: list screens, dialogs, the actions menu.
- `core/`: releases, download, verify, install, policy (device owner), guard, developer mode, updates.

Private repo: the silent-install approach was studied from another project with no licence; this code is our own.
