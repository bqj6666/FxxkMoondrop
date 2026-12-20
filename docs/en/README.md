<div align="center">

[简体中文](../README.md) | **English**

[Back to project](../../README.en.md)

</div>

# MoonEar documentation

## Quick links

- [Download the latest release](https://github.com/bqj6666/FxxkMoondrop/releases/latest)
- [Install guide](install.md)
- [Supported devices and bug reports](devices.md)
- [Issues](https://github.com/bqj6666/FxxkMoondrop/issues)

## User guides

| Page | Content |
|---|---|
| [Install guide](install.md) | Requirements, LSPosed scopes, permissions and the tour, no-root mode, Fast Pair popup support per system |
| [Supported devices](devices.md) | Three-protocol auto-detection, model compatibility table, collecting logs and reporting problems |
| [Feature details](features.md) | Hook points, protocol commands and device-code mappings behind each feature |
| [Background monitoring](../background-monitoring.md) | When background monitoring starts and stops, the non-waking watchdog, permissions and fallbacks, device validation checklist |

## Engineering references

| Page | Content | When to read |
|---|---|---|
| [Development guide](development.md) | Build environment and commands, signing, `g9.sh`, directory layout, versioning, LSPosed metadata, dependencies, components, debugging, release checklist | Before building locally, modifying the code or opening a PR |
| [Architecture](../architecture.md) (Chinese) | Process model, cross-process communication and authentication, core modules, gates that keep other devices untouched, key data flows, popup layout, protocol architecture and connection strategy | Before large changes |
| [Adaptation notes](../adaptation.md) (Chinese) | BLE UUIDs, GAIA V3 and 9ECA frame formats, ANC paths and device codes, battery queries, connection strategy, issue log, PUDDING adaptation | When adding a model or debugging connection or protocol problems |
| [ROM integration](../rom-integration.md) (Chinese) | Three ways for a ROM to support Moondrop earbuds natively on the Bluetooth details page, plus a protocol cheat sheet | ROM or system app work |
| [Material 3 alignment audit](../m3-alignment-audit.md) (Chinese) | Where the UI departs from the M3 spec, progress on fixes, how to wire dynamic color correctly | Before changing the UI |
| [Module repository page](../module/README.md) (Chinese) | The README synced to the LSPosed module repository | When changing what the module repository shows |

## Releases and changelog

- [CHANGELOG.md](../../CHANGELOG.md) (Chinese): release notes from 3.4.1 on. It also feeds the GitHub release notes and the in-app changelog.
- [Version history](version-history.md): archived release notes for 2.0 to 3.3.1.
- Version format: `major.minor[.patch]` since 3.0, `alpha.x.y` before that. See [versioning](development.md#versioning) in the development guide.
