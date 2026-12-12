<div align="center">

[简体中文](../devices.md) | **English**

[Docs home](README.md) | [Back to project](../../README.en.md)

</div>

# Supported devices

MoonEar targets the whole Moondrop Bluetooth earbud lineup.

## Protocol auto-detection

Compatibility comes from the Bluetooth transport and service fingerprint, not from the model name:

| Service the earbuds expose | Transport | Protocol used |
|---|---|---|
| Qualcomm GAIA service | BLE GATT | GAIA V3 |
| Qualcomm GAIA service | Classic Bluetooth RFCOMM/SPP | GAIA V4 (for example PUDDING) |
| Moondrop private `9ECA0000` service | BLE GATT | Private protocol (audio source switch, EQ, MIC, SN) |

For Moondrop earbuds built on Qualcomm QCC or Bluetrum chips, the module probes the protocol fingerprint on connect and hooks in, with no per-model setup. Unlisted models are also probed on first connect, and a model that passes the probe stays allowed.

Dual-mode earbuds fall back to RFCOMM/SPP when BLE fails. Classic-only earbuds (such as PUDDING) go straight to SPP instead of waiting for a BLE timeout. To avoid disturbing other brands' earbuds, each device is probed at most twice per session, and a device proven unsupported is not reconnected.

UUIDs, frame formats and device-code mappings are in the [adaptation notes](../adaptation.md) (Chinese). The probe flow is in the "三协议自动识别" section of the [architecture doc](../architecture.md#三协议自动识别) (Chinese).

## Model list

| Status | Model | SoC / protocol | Evidence |
|---|---|---|---|
| Supported | 梦回2 / Golden Ages 2 (GA2) | TWS-01 custom SoC (GAIA) | Verified on a real device (ANC codes 1=Off, 2=ANC, 3=Wind, 4=Transparency, stored) |
| Supported | 梦回1979 / Golden Ages | Same platform and SoC as GA2 (GAIA) | Verified on a real device |
| Supported | 太空漫游2 / Space Travel 2 | BT8932F (9ECA) | Verified on a real device (ANC codes 1=Off, 2=ANC, 3=Wind, 4=Transparency; gain codes 0=High, 1=Mid, 2=Low, stored) |
| Supported | 太空漫游2 ULTRA | Domestic SoC (model not public) | Verified on a real device |
| Supported | U.C.T.S (MD-OWS-014, open-ear) | Qualcomm QCC (GAIA) | Verified on a real device (issue #9: recognized, controls work, left and right battery correct, popup works). The hardware has no ANC, so ANC is unavailable and the app hides the ANC buttons |
| Supported | 布丁 PUDDING (MD-TWS-056) | Domestic SoC (GAIA V4, RFCOMM/SPP) | Adapted from the [PuddingPods](https://github.com/lingbai-rong/PuddingPods) protocol notes: 5-level ANC, three battery readings (including the case), gain, LED |
| Supported | 猫咖 MOCA | Probably Bluetrum (Bluetooth 5.4 / LC3 traits) | Real-device log plus user confirmation; extended-control profile stored (3-level gain, LED) |
| Theoretically supported | 爱丽丝 ALICE | QCC5151 (GAIA) | SoC confirmed, protocol auto-detects |
| Theoretically supported | 火花 SPARKS | QCC3040 (GAIA) | SoC confirmed, protocol auto-detects |
| Theoretically supported | 旅行者 VOYAGER (neckband) | QCC5144 (GAIA) | SoC confirmed, protocol auto-detects |
| Theoretically supported | 猫饼 NEKOCAKE | BT8922E (9ECA) | SoC confirmed, protocol auto-detects |
| Theoretically supported | 音乐胶囊 PILL | BT8932F (9ECA) | SoC confirmed, protocol auto-detects |
| Theoretically supported | 超声波 ULTRASONIC | BT8952F (9ECA) | SoC confirmed, protocol auto-detects |
| Theoretically supported | 知更鸟 Robin | BT8952F (9ECA) | SoC confirmed, protocol auto-detects. Fixed in 3.2.20 for issue #12: an empty service discovery result used to be judged "unsupported protocol" and blocked for good; the app now retries service discovery after a delay. Its model profile is stored (ANC=1, Transparency=2) |
| Theoretically supported | 太空漫游 / Space Travel (gen 1) | Probably Bluetrum (model unconfirmed) | Waiting for real-device testing |
| Theoretically supported | 方糖 BLOCK | Probably Bluetrum BT8922 family | Waiting for real-device testing |
| Theoretically supported | 羽翼 EDGE / EDGE2 | Domestic SoC (model not public) | Waiting for real-device testing |

- Supported: verified by the developer on a real device.
- Theoretically supported: the SoC and protocol auto-detect and the model is a current Moondrop product, but it has not been tested item by item on a real device.

## Report real-device results

The "theoretically supported" models are inferred from their SoC and protocol. If you own one, connect it once and post the result in [Issues](https://github.com/bqj6666/FxxkMoondrop/issues). Please also report a supported model that misbehaves.

To collect logs:

1. Connect the earbuds and reproduce the problem once.
2. Tap "Collect logs" in Settings to export a ZIP. It holds six logs: `01_system`, `02_app_settings`, `03_bluetooth`, `04_env`, `05_logcat`, `06_runtime_log` (Chinese file names when the app is in Chinese).
3. For live logs, turn on "Debug mode" under Settings, Diagnostics. A "Debug log" entry then appears, showing in-app logs and related logcat (including SPP TX/RX frames).
4. Open an issue with the earbud model, phone model and Android version, MoonEar version, and which feature fails, and attach the ZIP.

You can read the exported logs yourself before you upload them.
