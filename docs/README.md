<div align="center">

**简体中文** ｜ [English](en/README.md)

[返回项目主页](../README.md)

</div>

# MoonEar 文档

## 快速链接

- [下载最新版本](https://github.com/bqj6666/FxxkMoondrop/releases/latest)
- [安装指南](install.md)
- [支持设备与问题反馈](devices.md)
- [Issues](https://github.com/bqj6666/FxxkMoondrop/issues)

## 使用指南

| 文档 | 内容 |
|---|---|
| [安装指南](install.md) | 系统要求、LSPosed 作用域、权限与使用引导、无 Root 模式、各系统的 Fast Pair 弹窗适配 |
| [支持设备](devices.md) | 三协议自动识别、型号兼容表、收集日志与反馈问题 |
| [功能细节](features.md) | 每项功能用到的 Hook 点、协议命令和设备码映射 |
| [后台监听](background-monitoring.md) | 后台监听的启停时机、非唤醒看门狗、权限与失败回退、设备验证清单（英文） |

## 工程参考

| 文档 | 内容 | 何时阅读 |
|---|---|---|
| [开发指南](development.md) | 构建环境与命令、签名、`g9.sh`、目录结构、版本号规范、LSPosed 元信息、依赖、组件、调试、发布清单 | 本地编译、二次开发、提 PR 前 |
| [架构文档](architecture.md) | 进程模型、跨进程通信与鉴权、核心模块、非目标设备零介入门禁、关键数据流、弹窗布局、协议架构与连接策略 | 做较大改动前 |
| [适配说明](adaptation.md) | BLE UUID、GAIA V3 与 9ECA 帧格式、ANC 路径与设备码映射、电量查询、连接策略、问题记录、布丁适配 | 新增耳机适配、排查连接或协议问题 |
| [ROM 原生集成](rom-integration.md) | 让 ROM 在系统蓝牙详情页原生支持水月雨耳机的三种做法与协议速查 | ROM 或系统 App 开发 |
| [Material 3 对齐审计](m3-alignment-audit.md) | 界面与 M3 规范的偏离清单、整改进度、动态取色的正确接法 | 修改界面前 |
| [模块仓库说明页](module/README.md) | 同步到 LSPosed 模块仓库的 README | 修改模块仓库展示内容时 |

## 版本与更新日志

- [CHANGELOG.md](../CHANGELOG.md)：3.4.1 起的更新日志，也是 Release 说明和应用内更新日志的来源。
- [版本历史](version-history.md)：2.0 至 3.3.1 的版本说明存档。
- 版本号格式：3.0 起为 `主版本.次版本[.补丁]`，此前为 `alpha.x.y`。详见 [开发指南的版本号规范](development.md#版本号规范)。
