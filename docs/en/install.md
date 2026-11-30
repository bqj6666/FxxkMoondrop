<div align="center">

[简体中文](../install.md) | **English**

[Docs home](README.md) | [Back to project](../../README.en.md)

</div>

# Install guide

## Requirements

| Item | Requirement |
|---|---|
| System | Android 12L (API 32) or later, on a device with Bluetooth Low Energy |
| Framework | LSPosed 2.1.1 or later (libxposed API 102). Without LSPosed you can only control the earbuds from the notification and the app's main screen |
| Root | Optional; see "No-root mode and module activation" below |
| Fast Pair popup | A complete Google Play services install; see "Fast Pair popup support" below |

## Download and install

1. Download the latest APK from [Releases](https://github.com/bqj6666/FxxkMoondrop/releases/latest) and install it. Release tags look like `402-3.4.2` (`versionCode-versionName`).
2. Open LSPosed Manager and enable MoonEar in the module list.
3. Select the scopes listed in the next section, then restart Google Play services and Settings. Rebooting the phone is the simplest way.
4. Open MoonEar and grant permissions in the tour.
5. Connect your Moondrop earbuds.

## LSPosed scopes

Only two scopes are needed:

| Scope | Used for | Required |
|---|---|---|
| `com.google.android.gms` | Fast Pair popup (card and connected state), finding the earbuds' LE address through GMS BLE scanning, the bridge to Google's official earbud control panel | Yes |
| `com.android.settings` | The Settings entry and the earbud control panel on the Bluetooth details page | No, but without it there is no details-page panel |

The source also keeps two chains outside the scope. LSPosed never injects the module into those processes, so that code never runs:

| Dormant chain | Target package | Status |
|---|---|---|
| `hookMoondrop` | `com.moondroplab.moondrop.moondrop_app` | Disabled, not a scope |
| `hookBluetooth` | `com.android.bluetooth` | Disabled, not a scope |

- The code stays in place for future multi-device work.
- The module does not hook the official Moondrop app, so it cannot conflict with that app's own logic.
- The app's own process detects earbud connections: `HeadsetReceiver` sends a `BT_EVENT` broadcast when the Bluetooth state changes, so no injection into `com.android.bluetooth` is needed.

The obfuscated class names the Fast Pair popup relies on (`dtes`, `dthi`, `dtok`) can change whenever Google Play services is rebuilt. The module uses DexKit to look up the new names from stable strings in the dex. It only does this when the original names fail to load, and falls back to the original names if the lookup fails, so none of the behavior above changes. The background is in the 2.50 entry of the [version history](version-history.md).

## Permissions and the tour

On first launch a 7-page swipeable tour appears: About, Permissions, Connection, System integration, Headset control, Adaptation and diagnostics, Welcome. Each switch in the tour is the same switch as in Settings and takes effect at once. The tour does not open again after you finish or skip it; you can reopen it from the bottom of Settings.

The "Check permissions" page in Settings checks 6 items live, in two groups:

| Group | Items |
|---|---|
| Required | Bluetooth permission, notification permission, GAIA direct link |
| Optional | Battery optimization exemption, root, FastPairHook module |

Each row acts according to its check type: Bluetooth and notifications launch Android runtime permission prompts, battery exemption opens the system exemption dialog, root re-probes root and hook status after you grant access in your root manager, and the FastPairHook module and GAIA direct link rows display live status only. The verdict counts only required items, so a missing optional item does not count as "permissions not set up".

The manifest requests only the permissions the app uses: `BLUETOOTH_CONNECT`, `BLUETOOTH_SCAN`, `BLUETOOTH`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `INTERNET` (for update checks and fetching GitHub release notes), plus the custom signature-level `com.fxxkmoondrop.secret.permission.HOOK_IPC` permission for hook IPC authentication.

## No-root mode and module activation

Root access for the app and LSPosed module activation are separate checks:

- **Module-dependent features (no root required):** the Fast Pair popup, the system Bluetooth details panel, the Google Hearable Controls bridge and custom popup icons served through `PrefsProvider` run inside the GMS and Settings hooks. As long as the LSPosed module is active, these work without granting root to the app.
- **Root-only extras (optional):** writing a custom icon into GMS's private directory, reading the active Bluetooth codec label for the overview badge through dumpsys, and using root copy when exporting logs. Without root these skip quietly with no errors or dialogs.
- **Neither root nor an active module:** the app enters no-root mode. Direct GAIA BLE and SPP connections still read battery and switch ANC from the notification, Quick Settings tile and main app UI, while official-integration toggles stay disabled because the module is inactive.
- **Background monitoring needs no root** and is on by default. Only you can grant the battery optimization exemption; the app never changes `deviceidle` or `appops` through root.

See the "无 Root 模式" section of the [architecture doc](../architecture.md#无-root-模式) (Chinese) for design notes, and [background monitoring](../background-monitoring.md) for start and stop timing.

## Fast Pair popup support

The Fast Pair popup depends on a complete Google Play services (GMS) install. Whether it appears depends on how complete your system's GMS is, not on the earbud model. The module does not install any GMS components itself.

| System | Fast Pair popup | Notes |
|---|---|---|
| AOSP-based or stock (full GMS) | Supported | Works fully |
| ColorOS (OPPO, realme, OnePlus) | Needs extra modules | Works with [oplus-cn2global (Magisk module)](https://github.com/AndroPlus-org/magisk-module-oplus-cn2global) and [Luckytool (Xposed module that lifts GMS restrictions)](https://github.com/Xposed-Modules-Repo/com.luckyzyx.luckytool) |
| Other systems | Untested | Any system with full GMS should work, but not every one has been tested. You can try [unlock-cn-gms](https://github.com/fei-ke/unlock-cn-gms) |

If the popup does not appear, the notification and main-screen controls still work. You can turn the popup off with the "Connection popup" switch under Settings, Features, Official integration.
