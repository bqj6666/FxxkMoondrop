# MoonEar

MoonEar（前身 FxxkMoondrop）是水月雨（Moondrop）蓝牙耳机助手，一个 LSPosed / Xposed 模块。耳机连上就弹出 Fast Pair 卡片，不装官方 App 也能看电量、切降噪、调均衡器。最低系统要求 Android 12L。

> 作者：[bqj6666](https://github.com/bqj6666) ｜ 版本：见 [Releases](https://github.com/bqj6666/FxxkMoondrop/releases/latest) ｜ 许可证：GPL-3.0（见 [LICENSE](https://github.com/bqj6666/FxxkMoondrop/blob/main/LICENSE)）

这个仓库是 LSPosed 模块索引和发布页，不含源码。源码、文档、Issue 和最新版本在源码仓库：

- 源码仓库：[bqj6666/FxxkMoondrop](https://github.com/bqj6666/FxxkMoondrop)
- 下载：[Releases](https://github.com/bqj6666/FxxkMoondrop/releases/latest)
- 文档：[文档首页](https://github.com/bqj6666/FxxkMoondrop/blob/main/docs/README.md) ｜ [English docs](https://github.com/bqj6666/FxxkMoondrop/blob/main/docs/en/README.md)

## 功能

- 耳机连接时弹出 Google Fast Pair 半屏卡片，显示左右耳电量，可直接切换降噪。
- 直连耳机读取电量、切换降噪档位，不需要水月雨官方 App。
- 系统蓝牙详情页里直接控制降噪、抗风、增益、指示灯，以及系统自带的空间音频与头部跟踪开关。
- Google 官方耳机控制面板的点击会真正发到耳机。
- 一条常驻通知显示电量和降噪按钮，另有快捷设置「降噪」磁贴。
- 5 段参数均衡器，支持耳机预设、本地自定义预设和撤销更改。
- 自动识别 GAIA V3、GAIA V4 和水月雨私有 9ECA 三种协议。
- 不需要 Root，后台监听默认开启。

完整功能列表见 [功能细节](https://github.com/bqj6666/FxxkMoondrop/blob/main/docs/features.md)。

## 截图

<div align="center">
  <img src="screenshots/home.png" alt="主页概览" width="30%">
  <img src="screenshots/settings.png" alt="设置" width="30%">
  <img src="screenshots/about.png" alt="关于" width="30%">
  <img src="screenshots/fastpair.png" alt="Fast Pair 弹窗" width="30%">
  <img src="screenshots/notif.png" alt="设备通知" width="30%">
  <img src="screenshots/detail.png" alt="蓝牙设备详情" width="30%">
</div>

## 安装

1. 从 [Releases](https://github.com/bqj6666/FxxkMoondrop/releases/latest) 下载 APK 并安装。
2. 在 LSPosed 中启用，勾选作用域 `com.google.android.gms`；想在系统蓝牙详情页里控制耳机，再勾选 `com.android.settings`。
3. 打开应用，按首次启动的使用引导授予权限。
4. 连接水月雨耳机。

没有 Root 也能用。弹窗、蓝牙详情页面板和官方控制面板桥接依赖 LSPosed 模块激活，不要求给 App 授 Root；Root 仅用于 GMS 图标文件写入、编解码器读取等可选增强。即使既无 Root 也未激活模块，应用仍可通过直连在通知栏、快捷设置磁贴和主界面读取电量、切换降噪。Fast Pair 弹窗需要完整的 Google Play 服务，ColorOS 等系统需要额外模块。详见 [安装指南](https://github.com/bqj6666/FxxkMoondrop/blob/main/docs/install.md)。

## 支持设备

兼容性按耳机暴露的蓝牙服务判断，不看型号名。主控为高通 QCC 或中科蓝讯的水月雨耳机都会自动探测并接入。

已实机验证：梦回2 / Golden Ages 2、梦回1979、太空漫游2 / Space Travel 2、太空漫游2 ULTRA、U.C.T.S（MD-OWS-014，硬件没有降噪）、布丁 PUDDING（MD-TWS-056）、猫咖 MOCA。

完整型号表和问题反馈步骤见 [支持设备](https://github.com/bqj6666/FxxkMoondrop/blob/main/docs/devices.md)。

## 声明

- 应用代码部分由 AI 辅助生成，已人工审查并在真机上验证，但仍可能存在逻辑错误、安全缺陷或兼容性问题。请先核对代码再使用，风险自负。
- 项目借助水月雨官方 App 的私有接口实现，仅供学习研究。项目不包含官方 App 的任何代码、资源或反编译产物，请勿用于商业用途。
