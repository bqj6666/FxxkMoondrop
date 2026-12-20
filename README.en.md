<div align="center">

[简体中文](README.md) | **English**

<img src="app/src/main/res/mipmap-xxxhdpi-v4/ic_launcher.png" alt="MoonEar icon" width="128" height="128">

# MoonEar

Moondrop Bluetooth earbud assistant. Shows a Fast Pair card when your earbuds connect, and reads battery, switches ANC and edits EQ without the official app.

[![Latest release](https://img.shields.io/github/v/release/bqj6666/FxxkMoondrop?style=for-the-badge&label=Latest%20release)](https://github.com/bqj6666/FxxkMoondrop/releases/latest)
[![License](https://img.shields.io/badge/License-GPL--3.0-blue?style=for-the-badge)](LICENSE)
![Android](https://img.shields.io/badge/Android-12L%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Xposed](https://img.shields.io/badge/Xposed-API_102-E64A19?style=for-the-badge)

</div>

MoonEar is an LSPosed / Xposed module, formerly called FxxkMoondrop (the repository keeps that name). Author: [bqj6666](https://github.com/bqj6666).

> [!WARNING]
> <details>
> <summary>AI-assisted code notice</summary>
>
> Part of the application code was written with AI assistance. The developer reviewed it by hand and tested it on real devices, but it may still contain logic errors, security flaws or compatibility problems. Review the code before you use it, at your own risk.
>
> </details>

> [!WARNING]
> <details>
> <summary>Reverse-engineering notice</summary>
>
> This project controls the earbuds and reads their status through private interfaces of the official Moondrop app (`com.moondroplab.moondrop.moondrop_app`), for study and research only. It contains no code, resources or decompiled output from the official app, and refers to hook target class names only as strings. Do not use it commercially. You are responsible for any consequences.
>
> </details>

## Features

- Shows the Google Fast Pair half-sheet card when the earbuds connect, with left and right battery levels and ANC buttons. The card's "Settings" button opens the system Bluetooth details page for that pair.
- Connects to the earbuds directly to read left and right battery and switch ANC, transparency, wind reduction and other modes. The official Moondrop app is not needed.
- Adds ANC, wind reduction, gain and LED controls to the system Bluetooth details page, and turns on the system's own "Spatial audio" and "Head tracking" switches.
- Taps on Google's official earbud control panel (ANC, transparency, volume slider, "Sounds and vibration") reach the earbuds, and the panel highlights the mode the earbuds are really in.
- One persistent notification shows left and right battery and ANC mode buttons. It only lists the modes this pair supports.
- A Quick Settings "ANC" tile moves to the next mode on each tap.
- 5-band parametric EQ: read and write frequency, gain, Q and preamp, switch the earbuds' built-in presets, save local custom presets and revert unapplied changes.
- Detects three protocols (GAIA V3, GAIA V4 and Moondrop's private 9ECA) automatically. Unlisted Moondrop models are probed on first connect.
- No root needed. When the LSPosed module is active, the popup, Bluetooth details panel and official control bridge work without root. With neither root nor an active module, battery readout and ANC switching still work from the notification, Quick Settings tile and main app screen.
- Background monitoring is on by default. It starts on boot and when earbuds connect, and stops 30 seconds after the last earbuds disconnect.
- Popup timing is adjustable: wait until the earbuds are ready or show at once, delay 0, 1, 2 or 5 seconds, skip on the lock screen or in landscape.
- The permission check page splits checks into required and optional groups: Bluetooth and notifications trigger permission prompts, battery exemption opens the system dialog, root triggers a re-probe, and the module and GAIA link rows report live status.
- One tap collects six categories of adaptation logs into a ZIP you can attach to an issue.
- The online update check is optional and off by default. While it is off, no update-check requests are sent. Opening Changelog on the About page separately tries to fetch uncached release notes from GitHub and falls back to the bundled `CHANGELOG.md` when offline.
- Material 3 interface that follows system dark mode and wallpaper colors, in Chinese or English.

For the hook points, protocol commands and device-code mappings behind each feature, see [feature details](docs/en/features.md).

## Screenshots

<div align="center">
  <img src="screenshots/home.png" alt="Overview" width="30%">
  <img src="screenshots/settings.png" alt="Settings" width="30%">
  <img src="screenshots/about.png" alt="About" width="30%">
  <img src="screenshots/fastpair.png" alt="Fast Pair popup" width="30%">
  <img src="screenshots/notif.png" alt="Device notification" width="30%">
  <img src="screenshots/detail.png" alt="Bluetooth device details" width="30%">
</div>

## Download and install

<div align="center">

[![Download APK](https://img.shields.io/badge/GitHub-Download%20APK-24292F?style=for-the-badge&logo=github)](https://github.com/bqj6666/FxxkMoondrop/releases/latest)

Requires Android 12L (API 32) or later. The full set of hook features requires LSPosed 2.1.1 or later.

</div>

1. Download the latest APK from [Releases](https://github.com/bqj6666/FxxkMoondrop/releases/latest) and install it.
2. Enable MoonEar in LSPosed and select the `com.google.android.gms` scope. To control the earbuds from the system Bluetooth details page, also select `com.android.settings`.
3. Open MoonEar and grant permissions in the tour that appears on first launch. If you skipped it, reopen it from the bottom of Settings.
4. Connect your Moondrop earbuds and wait for the Fast Pair card.

Root is optional. The popup, Bluetooth details panel and Google Hearable Controls bridge depend on the LSPosed module being active, not on root access for the app itself. Root is only used for optional extras such as writing the legacy GMS icon file and reading the active Bluetooth codec label. With neither root nor an active module, the app still reads battery and switches ANC over the direct link.

The Fast Pair popup needs a complete Google Play services install. ColorOS and some other systems need extra modules; see the [install guide](docs/en/install.md).

## Supported devices

MoonEar picks the protocol from the Bluetooth services the earbuds expose, not from the model name. A GAIA service over BLE uses GAIA V3, a GAIA service over classic Bluetooth RFCOMM/SPP uses GAIA V4, and Moondrop's private `9ECA0000` service uses the private protocol. Moondrop earbuds built on Qualcomm QCC or Bluetrum chips are probed and connected automatically.

Models verified on real devices:

- 梦回2 / Golden Ages 2 (GA2)
- 梦回1979 / Golden Ages
- 太空漫游2 / Space Travel 2
- 太空漫游2 ULTRA
- U.C.T.S (MD-OWS-014, no ANC hardware)
- 布丁 PUDDING (MD-TWS-056)
- 猫咖 MOCA

For the other models, their chips and protocol evidence, and how to collect logs and report problems, see [supported devices](docs/en/devices.md).

## Documentation and contributing

- [Docs home](docs/en/README.md): install guide, supported devices, development guide and engineering references.
- [CHANGELOG.md](CHANGELOG.md): release notes from 3.4.1 on (written in Chinese).
- [Version history](docs/en/version-history.md): archived release notes for 2.0 to 3.3.1.
- Bug reports and model support: [Issues](https://github.com/bqj6666/FxxkMoondrop/issues).

Build from source:

```bash
./gradlew :app:assembleRelease -PfxxkKeypass=<signing password>
```

See the [development guide](docs/en/development.md) for the build environment, signing and release checklist.

<a id="support"></a>

## Support

<div align="center">

If this project helped you, you can leave a tip by scanning the code below.

<details>
<summary>Show WeChat tip code</summary>

<img src="screenshots/reward.png" alt="WeChat tip code" width="280">

</details>

</div>

## Special thanks

<table>
  <tr>
    <td align="center"><a href="https://github.com/JingMatrix"><img src="https://github.com/JingMatrix.png" width="80" alt="JingMatrix"></a></td>
    <td><a href="https://github.com/JingMatrix"><b>JingMatrix</b></a><br>Maintains <a href="https://github.com/JingMatrix/LSPosed">LSPosed</a> and <a href="https://github.com/JingMatrix/Vector">Vector</a>. MoonEar's interface and interaction design follow LSPosed Manager, and its toolchain comes from the LSPosed ecosystem.</td>
  </tr>
  <tr>
    <td align="center"><a href="https://github.com/JingMatrix/LSPlant"><img src="https://github.com/LSPosed.png" width="80" alt="LSPosed"></a></td>
    <td><a href="https://github.com/JingMatrix/LSPlant"><b>LSPlant</b></a> and the Xposed / LSPosed community</td>
  </tr>
  <tr>
    <td align="center"><a href="https://github.com/lingbai-rong"><img src="https://github.com/lingbai-rong.png" width="80" alt="lingbai-rong"></a></td>
    <td><a href="https://github.com/lingbai-rong/PuddingPods"><b>lingbai-rong/PuddingPods</b></a><br>Its protocol reverse-engineering notes made PUDDING (MD-TWS-056) support possible: GAIA V4 over RFCOMM/SPP, the 5-level ANC device-code mapping, three battery readings (including the case), and gain and LED control.</td>
  </tr>
  <tr>
    <td align="center">AI</td>
    <td>Several AI assistants helped with development.</td>
  </tr>
</table>

## Disclaimer

> [!WARNING]
> This project is for studying Android reverse engineering and Bluetooth protocols only. Do not use it commercially or to infringe on anyone's rights. You are responsible for any consequences of using it.
