<div align="center">

[简体中文](../development.md) | **English**

[Docs home](README.md) | [Back to project](../../README.en.md)

</div>

# Development guide

> Applies to 3.4.2 (versionCode 402)

## Build environment

These versions come from `build.gradle.kts`, `app/build.gradle.kts` and `gradle/wrapper/gradle-wrapper.properties`:

| Item | Version |
|---|---|
| JDK | 21 (`compileOptions` and Kotlin `jvmTarget` are both 21, and CI uses 21) |
| Gradle | 9.6.0 (pinned by the wrapper) |
| AGP | 9.4.1 (AGP 9 has built-in Kotlin support, so the `app` module no longer applies `org.jetbrains.kotlin.android`) |
| Kotlin | 2.4.10 (the Compose compiler plugin uses the same version) |
| compileSdk / minSdk / targetSdk | 37 / 32 / 37 |
| versionName / versionCode | 3.4.2 / 402 |
| ABIs | `arm64-v8a`, `armeabi-v7a` (dropping DexKit's x86 libraries saves about 0.8 MB) |

Stack: Kotlin (plus two Java files, `BleSourceProtocol.java` and `BleSourceSwitchClient.java`), the Material 3 theme `Theme.Material3Expressive.DayNight.NoActionBar` with dynamic color, package name `com.fxxkmoondrop.secret`.

## Build commands

```bash
# Release build (R8 shrinking is on)
./gradlew :app:assembleRelease -PfxxkKeypass=<signing password>

# Debug build
./gradlew :app:assembleDebug

# JVM unit tests (the command CI runs)
./gradlew testDebugUnitTest
```

The APK lands in `app/build/outputs/apk/release/app-release.apk`.

`scope.list`, `java_init.list` and `module.prop` live in `app/src/main/resources/META-INF/xposed/`. The `packaging.resources.merges += "META-INF/xposed/*"` rule merges them into the APK at packaging time, so no post-processing step is needed. The old `postEdf` task and `tools/post_edf.py` were deleted in 3.2.13: nothing ever called the task, and the `ascope.list` it injected never existed.

### Signing

`signingConfigs.release` in `app/build.gradle.kts` reads:

- Password: the `FXXK_KEYPASS` environment variable first, then the `-PfxxkKeypass=` Gradle property.
- Alias: the `-PfxxkKeyAlias=` Gradle property, default `fxxk`.
- Keystore: `app2.keystore` in the project root. Bring your own; it is not in the repository.

### Local build wrapper `g9.sh`

`g9.sh` exists only for the author's ARM64 PRoot / container setup. On other machines, use `./gradlew`. In that setup the JDK's `Files.getFileStore()` throws "Mount point not found" for every path outside `/dev`, and Gradle 9 calls it when it creates temporary directories. The script therefore:

1. Points `GRADLE_USER_HOME` at `/dev/gh2` (it must be a real directory, a symlink fails) and bind-mounts the on-disk Gradle caches into it instead of copying them to tmpfs.
2. Points the launcher JVM's `-Djava.io.tmpdir` at `/dev/gtmp2`. `JAVA_OPTS`, `GRADLE_OPTS` and `-Dorg.gradle.jvmargs` have no effect here, so the script starts `gradle-launcher-9.6.0.jar` directly.
3. Copies `~/.gradle/gradle.properties` across so the local AAPT2 override survives.

Local AAPT2 override: ARM64 needs a qemu-wrapped AAPT2 whose version matches AGP (currently 9.4.1). When building through `g9.sh`, set `FM_AAPT2=/absolute/path/to/aapt2 ./g9.sh ...`. By default `g9.sh` checks `/workspace/tools/aapt2-941/aapt2` and its legacy workspace fallback; when either executable exists, `g9.sh` appends `-Pandroid.aapt2FromMavenOverride=$AAPT2` at the end of the argument list, which overrides an earlier `-Pandroid.aapt2FromMavenOverride=...` passed on the CLI because Gradle uses the last value. Pass `-Pandroid.aapt2FromMavenOverride=/absolute/path/to/aapt2` (or put it in `~/.gradle/gradle.properties`) when invoking `./gradlew` directly or on machines where those default paths do not exist. Never commit a local AAPT2 path to the repository, and replace the wrapper whenever you upgrade AGP.

```bash
./g9.sh assembleDebug
./g9.sh testDebugUnitTest
./g9.sh :app:assembleRelease -PfxxkKeypass=<signing password>
```

`tools/test_g9.py` tests the script with a fake JVM and sandbox paths, so it runs without an ARM64 host: `python3 tools/test_g9.py`.

## Directory layout

```
FxxkMoondrop/
├── app/
│   ├── build.gradle.kts            # AGP config, signing, R8, dependencies
│   ├── proguard-rules.pro          # keep rules for the LSPosed entry and manifest components
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── assets/             # CHANGELOG.md copy (in-app changelog fallback), ga2_icon.png
│       │   ├── res/
│       │   └── resources/META-INF/xposed/
│       │       ├── java_init.list  # entry class com.fxxkmoondrop.secret.XposedEntry
│       │       ├── module.prop     # LSPosed module metadata
│       │       └── scope.list      # scopes: gms + settings
│       └── test/                   # JVM unit tests and fixtures
├── src/com/fxxkmoondrop/secret/    # all source code (single source of truth)
│   ├── *.kt / *.java               # app process code
│   ├── hook/
│   │   ├── FastPairHookEntry.kt    # GMS process: Fast Pair popup and BLE scanning
│   │   ├── HalfSheetPanelHook.kt   # GMS process: half-sheet popup panel
│   │   └── HearableControlHook.kt  # GMS process: bridge to the official Hearable Controls panel
│   └── ui/miuix/                   # HyperOS look (disabled, code kept)
├── docs/                           # documentation; English pages in docs/en/
│   └── module/README.md            # page synced to the LSPosed module repository
├── tools/
│   ├── release_notes.py            # builds GitHub release notes from CHANGELOG.md
│   ├── check_vectors.py            # vector icon geometry check
│   └── test_g9.py                  # tests for g9.sh
├── screenshots/                    # README screenshots and tip code
├── gradle/wrapper/                 # Gradle 9.6.0 wrapper
├── build.gradle.kts                # root project: plugin versions only (apply false)
├── settings.gradle.kts
├── g9.sh                           # local Gradle 9 wrapper
├── CHANGELOG.md                    # changelog (read by release_notes.py)
├── SUMMARY / SCOPE / SOURCE_URL    # LSPosed module repository metadata
└── README.md / README.en.md
```

`app/build.gradle.kts` registers `src/` (as `../src`) in both `kotlin.directories` and `java.directories`; the code is not copied into `app/src/main/java/`. Both must be registered. With only the Java entry, Kotlin compilation reports NO-SOURCE.

## Versioning

| Item | Format | Current value |
|---|---|---|
| versionName | `{major}.{minor}[.{patch}]`, for example `3.4.2`. Before 3.0, builds used `alpha.x.y` (`x` is the milestone, `y` the iteration) | `3.4.2` |
| versionCode | Integer that only increases | `402` |
| Release tag | `{versionCode}-{versionName}`, for example `402-3.4.2` | |

A release updates five places:

1. `app/build.gradle.kts`: `versionCode` and `versionName`.
2. `CHANGELOG.md`: add a `## {versionName} ({versionCode})` section at the top. `tools/release_notes.py` splits the file on these headings to build release notes.
3. `app/src/main/assets/CHANGELOG.md`: a copy of `CHANGELOG.md`. The in-app changelog falls back to it when GitHub is unreachable.
4. `app/src/main/resources/META-INF/xposed/module.prop`: `version`, shown in LSPosed Manager. It must match `versionName`.
5. `app/src/main/AndroidManifest.xml`: the `android:versionCode` / `android:versionName` attributes in the text manifest. AGP overrides them with the values from `build.gradle.kts` during merging, but the repository should not keep old numbers.

The README no longer keeps a version history. Its version number comes from the release badge, and notes for 3.3.1 and earlier are archived in the [version history](version-history.md).

Commit messages follow Conventional Commits, for example `fix(ui): ...`, `build: ...`, `chore(release): 3.4.2 (402)`.

## LSPosed module metadata

Entry point, `META-INF/xposed/java_init.list`:

```
com.fxxkmoondrop.secret.XposedEntry
```

Module properties, `META-INF/xposed/module.prop` (excerpt):

```
minApiVersion=101
targetApiVersion=102
staticScope=true
autoHotReload=true
```

Scopes, `META-INF/xposed/scope.list`:

```
com.google.android.gms
com.android.settings
```

Routes in `XposedEntry.onPackageReady`:

| Package | Purpose | In `scope.list` |
|---|---|---|
| `com.google.android.gms` | Fast Pair popup, BLE scanning, Hearable Controls bridge | Yes |
| `com.android.settings` | Settings entry, Bluetooth details panel and Slice | Yes |
| `com.android.bluetooth` | A2DP connection state listener (`hookBluetooth`) | No, dormant |
| `com.moondroplab.moondrop.moondrop_app` | Reverse-engineering reference for the official GATT path (`hookMoondrop`) | No, dormant |

LSPosed does not inject packages missing from `scope.list`, so their hook code never runs.

## Dependencies

| Dependency | Version | Purpose |
|---|---|---|
| `io.github.libxposed:api` | 102.0.0 | Xposed API, compileOnly, provided by LSPosed at runtime |
| `com.google.android.material:material` | 1.14.0 | Material 3 (including M3 Expressive) components |
| `com.materialkolor:material-color-utilities` | 5.0.1 | HCT color math for the "M3 standard" palette |
| `org.luckypray:dexkit` | 2.3.0 | Finds obfuscated GMS class names by signature at runtime |
| `androidx.slice:slice-core` / `slice-builders` | 1.0.0 | The "Earbud controls" Slice on the Bluetooth details page (`HearableSliceProvider`) |
| `androidx.appcompat:appcompat` | 1.7.0 | AppCompat |
| `androidx.fragment:fragment` | 1.7.1 | Fragments |
| `androidx.core:core` | 1.16.0 | AndroidX core |
| `androidx.recyclerview:recyclerview` | 1.3.2 | Lists |
| `androidx.lifecycle:*` | 2.7.0 | Lifecycle |
| `org.jetbrains.kotlin:kotlin-stdlib` | 2.4.10 | Kotlin standard library |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.7.3 | Coroutines |
| `junit:junit` | 4.13.2 | Unit tests |
| `org.json:json` | 20260719 | Real JSON implementation for unit tests (the one in android.jar is a stub) |

See `app/build.gradle.kts` for the full list.

The HyperOS look (`UiStyle.MIUIX`) is still in the dependencies: Compose BOM 2026.05.01, `miuix-ui-android` / `miuix-preference-android` 0.9.4, `androidx.navigation:navigation-runtime` 2.10.0 and `navigationevent` 1.1.1. It has been disabled since 3.2.20 with its code kept, which is why the Compose compiler plugin and compileSdk 37 are still required (the Miuix AARs declare `minCompileSdk=37`).

## Android components

`app/src/main/AndroidManifest.xml` is the source of truth.

### Activities (10)

| Class | exported | Description |
|---|---|---|
| `MainActivity` | true | Main screen: three Fragments (Overview / Settings / About) with bottom navigation |
| `PermissionActivity` | false | Permission check |
| `OnboardingActivity` | false | First-launch tour (7 swipeable pages) |
| `ThemeSettingsActivity` | false | Theme settings |
| `EqEditorActivity` | false | Equalizer editor |
| `EqSppActivity` | false | EQ channel (SPP) debug page |
| `ServiceProbeActivity` | false | Service probe (GATT) debug page |
| `ConnectLogActivity` | false | Connection log |
| `DebugLogActivity` | false | Debug log |
| `ManualConnectActivity` | false | Manual connect |

### Services (2)

| Class | exported | Description |
|---|---|---|
| `HeadsetDetectService` | false | Plain background service that runs while earbuds are connected. It is not a foreground service: the manifest has no `foregroundServiceType` and requests no `FOREGROUND_SERVICE*` permission. It handles connection monitoring, the GAIA link and ANC polling, and stops 30 seconds after the last earbuds leave |
| `AncTileService` | true | Quick Settings "ANC" tile, guarded by `BIND_QUICK_SETTINGS_TILE` so only the system can bind it |

### Content providers (2)

| Class | Authority | Description |
|---|---|---|
| `PrefsProvider` | `com.fxxkmoondrop.secret.prefs` | Cross-process settings access, authenticated by installed host UID since 3.3.1 |
| `HearableSliceProvider` | `com.fxxkmoondrop.secret.slices` | The "Earbud controls" Slice on the Bluetooth details page, rendered by the system SliceView |

### Receivers (3)

| Class | exported | Description |
|---|---|---|
| `BootReceiver` | true | Boot, package update, ACL / A2DP / HEADSET connection broadcasts, and `BT_EVENT` |
| `AliveReceiver` | false | Non-waking watchdog |
| `NotifActionReceiver` | false | ANC mode buttons in the notification |

## Development notes

### Popup layout

Popup coordinates are stored in the `FastPairHookEntry.PopupProfile` data class (`PopupProfile` itself has no companion object). The baseline `PROFILE_61` (1216x2640) and placeholder `PROFILE_63` constants live in `FastPairHookEntry`'s companion object.

`FastPairHookEntry.resolveScreenProfile(act)` dynamically scales `PROFILE_61` to the current display width and height (scaling absolute pixel fields `iconSizePx`, `iconTopPx`, `batteryTopPx` and `modeBarTopPx` against 1216x2640 while keeping dp-based fields `modeItem*Px`, `settingsOffsetFromBtnPx`, `iconTitleGapPx` and `modeBarGapPx` unchanged). If a specific device needs measured override coordinates, add the profile constant in `FastPairHookEntry`'s companion object, match it before the dynamic fallback in `resolveScreenProfile()`, and mark the coordinates as measured after testing on the device.

Battery text goes into GMS's own `subhead` (the subtitle under the earbud name) when it exists. Only when `subhead` is missing does the module draw its own text, positioned from `PopupProfile`.

### ANC mapping

`AncProfileLib` holds the GET and SET mappings. After testing a new model:

1. Add an entry to `AncProfileLib.PROFILES`, keyed by a device-name keyword.
2. Fill in the SET direction (UI mode to device code) and the GET direction (device code to UI mode) separately.
3. User custom mappings take priority over the profile library.
4. PUDDING has 5 ANC levels (an extra "adaptive ANC"), with SET mapping `[0, 4, 2, 3, 1]`.

Protocol bytes and measurements are in the [adaptation notes](../adaptation.md) (Chinese).

### Bluetooth details page injection

Injection into the Settings process lives in `XposedEntry.hookDeviceDetailsPanel`, and `ControlPanel`, `DeviceDetailsPanel` and `CtrlBus` render the panel. These classes only handle UI and callbacks; they never call the BLE or GAIA singletons directly. The panel refreshes through a `ContentObserver` on `content://com.fxxkmoondrop.secret.prefs/dc_cmd` and unregisters it on detach. The full flow is in the [architecture doc](../architecture.md#4-蓝牙设备详情页控制面板注入) (Chinese).

### Cross-process broadcasts

- Action names start with `com.fxxkmoondrop.secret.`.
- Declare the constants in `GaiaConstants` or `FastPairHookEntry`.
- On the app side, send and receive in `AncBridge` or `PopupGate`.
- In the GMS process, `registerReceiver` must pass `Context.RECEIVER_EXPORTED`.

### LE address discovery

Never hardcode a MAC address. Discovery is a self-healing loop:

1. `GaiaBleClient.requestRemoteScan()` broadcasts `ACTION_REQ_LE_SCAN`.
2. The GMS process scans and broadcasts `ACTION_LE_ADDR_FOUND`.
3. The app persists the address to a file and SharedPreferences only after the service confirms it.
4. When the address changes, discovery runs again.

### CapabilityProbe

- Call `reset()` on disconnect and on every new GATT session.
- The probe times out after 3500 ms and resends.
- Once `ancPath` is locked, the probe does not run again until disconnect.

## Debugging

### Log tags

| Tag | Process | Content |
|---|---|---|
| `MoondropHeadset` | App | Bluetooth connection, background service, popup triggers |
| `GaiaBleClient` | App | GAIA BLE link |
| `MoondropSpp` | App | SPP channel (EQ) |
| `CapabilityProbe` | App | ANC path probing |
| `AncBridge` | App | ANC mode bridge |
| `FastPairHook` | GMS | Popup hooks and broadcasts |
| `FxxkMoondrop` | GMS / Settings | Module entry routing and hook helpers |

With "Debug mode" on (Settings, Diagnostics), the "Debug log" page shows in-app logs and related logcat.

### Log collection

"Collect logs" in Settings packs six logs into a ZIP: `01_system`, `02_app_settings`, `03_bluetooth`, `04_env`, `05_logcat`, `06_runtime_log` (Chinese file names when the app is in Chinese).

### Tests

```bash
./gradlew testDebugUnitTest      # JVM unit tests
python3 tools/test_g9.py         # g9.sh tests
python3 tools/check_vectors.py   # vector icon geometry check
```

The JVM unit tests live in `app/src/test/java/com/fxxkmoondrop/secret/`. They cover GAIA and 9ECA frame building and receive validation, RFCOMM framing, the serialized GATT queue, ANC mappings and model profiles, hook return-value safety and IPC authentication, background monitoring, the update checker, EQ presets and M3 spec checks. The case count changes between releases; trust the output of `./gradlew testDebugUnitTest`.

The core classes under test, such as `GaiaCommands` and `AncProfileLib`, are pure byte logic and need no Robolectric. `testOptions.unitTests.isReturnDefaultValues = true` returns defaults for missing framework stubs, and tests that need real JSON parsing use `org.json:json`.

## Release checklist

- [ ] `versionCode` and `versionName` updated in `app/build.gradle.kts`
- [ ] `version` in `app/src/main/resources/META-INF/xposed/module.prop` matches
- [ ] `android:versionCode` and `android:versionName` in `app/src/main/AndroidManifest.xml` match
- [ ] New entry at the top of `CHANGELOG.md`, copied to `app/src/main/assets/CHANGELOG.md`
- [ ] `./gradlew testDebugUnitTest` passes
- [ ] `assembleRelease` succeeds
- [ ] Real-device check: popup, ANC control, battery readout
- [ ] Push the `{versionCode}-{versionName}` tag; CI runs `tools/release_notes.py` to build the release notes
