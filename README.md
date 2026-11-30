<div align="center">

**简体中文** ｜ [English](README.en.md)

<img src="app/src/main/res/mipmap-xxxhdpi-v4/ic_launcher.png" alt="MoonEar 图标" width="128" height="128">

# MoonEar

水月雨蓝牙耳机助手。耳机连上就弹出 Fast Pair 卡片，不装官方 App 也能看电量、切降噪、调均衡器。

[![最新版本](https://img.shields.io/github/v/release/bqj6666/FxxkMoondrop?style=for-the-badge&label=%E6%9C%80%E6%96%B0%E7%89%88%E6%9C%AC)](https://github.com/bqj6666/FxxkMoondrop/releases/latest)
[![License](https://img.shields.io/badge/License-GPL--3.0-blue?style=for-the-badge)](LICENSE)
![Android](https://img.shields.io/badge/Android-12L%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Xposed](https://img.shields.io/badge/Xposed-API_102-E64A19?style=for-the-badge)

</div>

MoonEar 是一个 LSPosed / Xposed 模块，前身叫 FxxkMoondrop（仓库名沿用）。作者：[bqj6666](https://github.com/bqj6666)。

> [!WARNING]
> <details>
> <summary>AI 辅助编写声明</summary>
>
> 本项目的应用代码部分由 AI 辅助生成。开发者已人工审查并在真机上验证，但代码仍可能存在逻辑错误、安全缺陷或兼容性问题。请先核对代码再使用，风险自负。
>
> </details>

> [!WARNING]
> <details>
> <summary>逆向声明</summary>
>
> 本项目借助水月雨官方 App（`com.moondroplab.moondrop.moondrop_app`）的私有接口实现耳机控制与状态读取，仅供学习研究。项目不包含官方 App 的任何代码、资源或反编译产物，所有 Hook 目标类名只以字符串形式引用。请勿用于商业用途，使用后果自负。
>
> </details>

## 功能

- 耳机连接时弹出 Google Fast Pair 半屏卡片，显示左右耳电量，可直接切换降噪；卡片上的「设置」键打开这副耳机的系统蓝牙详情页。
- 直连耳机读取左右耳电量，切换降噪、通透、抗风等档位，不需要水月雨官方 App。
- 系统蓝牙详情页里直接显示降噪、抗风、增益和指示灯控制，以及系统自带的「空间音频」「头部跟踪」开关。
- 在 Google 官方耳机控制面板里点降噪、通透、音量条或「提示音和振动」，命令会真正发到耳机，面板高亮与耳机状态一致。
- 一条常驻通知显示左右耳电量和降噪档位按钮，按钮只列出这副耳机实际支持的档位。
- 下拉快捷设置里有「降噪」磁贴，点一次切到下一档。
- 5 段参数均衡器：读写频点、增益、Q 值和预增益，切换耳机内置预设，保存本地自定义预设，撤销还没应用的更改。
- 自动识别三种协议（GAIA V3、GAIA V4、水月雨私有 9ECA），未收录的水月雨型号在首次连接时自动探测。
- 不需要 Root。只要 LSPosed 模块已启用，弹窗、系统详情页面板和官方控制面板桥接无需 Root 也能用；既无 Root 也未启用模块时，仍可通过通知栏、快捷设置磁贴和应用主界面读电量、切降噪。
- 后台监听默认开启：开机和耳机连接时启动，没有耳机 30 秒后停止。
- 弹窗时机可调：等耳机就绪再弹或立即弹，延迟 0、1、2、5 秒，锁屏或横屏时不弹。
- 权限检测页把检查项分成「必要」和「可选」两组：蓝牙和通知可直接发起授权，电池优化白名单可拉起系统申请窗，Root 项可触发重测，模块和 GAIA 直连项展示实时状态。
- 一键收集六类适配日志并打包成 ZIP，提 Issue 时直接附上。
- 联网检查更新是可选项，默认关闭，关闭时不发起更新检查请求；打开「关于 → 更新日志」时会单独尝试从 GitHub 拉取未缓存的发布说明，离线时回退到应用内置的 `CHANGELOG.md`。
- Material 3 界面，跟随系统深浅色和壁纸取色，界面语言可选中文或 English。

每项功能用到的 Hook 点、协议命令和设备码映射见 [功能细节](docs/features.md)。

## 截图

<div align="center">
  <img src="screenshots/home.png" alt="主页概览" width="30%">
  <img src="screenshots/settings.png" alt="设置" width="30%">
  <img src="screenshots/about.png" alt="关于" width="30%">
  <img src="screenshots/fastpair.png" alt="Fast Pair 弹窗" width="30%">
  <img src="screenshots/notif.png" alt="设备通知" width="30%">
  <img src="screenshots/detail.png" alt="蓝牙设备详情" width="30%">
</div>

## 下载与安装

<div align="center">

[![下载 APK](https://img.shields.io/badge/GitHub-%E4%B8%8B%E8%BD%BD%20APK-24292F?style=for-the-badge&logo=github)](https://github.com/bqj6666/FxxkMoondrop/releases/latest)

需要 Android 12L（API 32）或更高版本。完整 Hook 功能需要 LSPosed 2.1.1 或更高版本。

</div>

1. 从 [Releases](https://github.com/bqj6666/FxxkMoondrop/releases/latest) 下载最新 APK 并安装。
2. 在 LSPosed 中启用 MoonEar，勾选作用域 `com.google.android.gms`；想在系统蓝牙详情页里控制耳机，再勾选 `com.android.settings`。
3. 打开 MoonEar，按首次启动的使用引导授予权限。跳过了的话，设置页最底部可以重新打开引导。
4. 连接水月雨耳机，等 Fast Pair 卡片弹出。

没有 Root 也能用。弹窗、蓝牙详情页面板和 Google 官方耳机控制面板桥接依赖的是 LSPosed 模块激活，而不是 App 自身的 Root 权限；Root 仅用于 GMS 图标路径写入、当前编解码器读取等可选增强。即使既无 Root 也未激活模块，应用仍可通过直连读电量、切降噪。

Fast Pair 弹窗需要完整的 Google Play 服务。ColorOS 等系统需要额外模块，见 [安装指南](docs/install.md)。

## 支持设备

MoonEar 按耳机暴露的蓝牙服务判断协议，不看型号名：BLE 上的 GAIA 服务走 GAIA V3，经典蓝牙 RFCOMM/SPP 上的 GAIA 服务走 GAIA V4，水月雨私有 `9ECA0000` 服务走私有协议。主控为高通 QCC 或中科蓝讯的水月雨耳机，连接后都会自动探测并接入。

已在真机上验证的型号：

- 梦回2 / Golden Ages 2（GA2）
- 梦回1979 / Golden Ages
- 太空漫游2 / Space Travel 2
- 太空漫游2 ULTRA
- U.C.T.S（MD-OWS-014，硬件没有降噪）
- 布丁 PUDDING（MD-TWS-056）
- 猫咖 MOCA

其余型号、主控与协议依据，以及如何收集日志和反馈问题，见 [支持设备](docs/devices.md)。

## 文档与参与

- [文档首页](docs/README.md)：安装指南、支持设备、开发指南和工程参考。
- [CHANGELOG.md](CHANGELOG.md)：3.4.1 起的更新日志。
- [版本历史](docs/version-history.md)：2.0 至 3.3.1 的版本说明存档。
- 问题反馈与型号适配：[Issues](https://github.com/bqj6666/FxxkMoondrop/issues)。

从源码构建：

```bash
./gradlew :app:assembleRelease -PfxxkKeypass=<签名密码>
```

构建环境、签名和发版清单见 [开发指南](docs/development.md)。

<a id="support"></a>

## 赞赏 / Support

<div align="center">

如果这个项目帮到了你，欢迎扫码打赏。

<details>
<summary>显示微信赞赏码</summary>

<img src="screenshots/reward.png" alt="微信赞赏码" width="280">

</details>

</div>

## 致谢

<table>
  <tr>
    <td align="center"><a href="https://github.com/JingMatrix"><img src="https://github.com/JingMatrix.png" width="80" alt="JingMatrix"></a></td>
    <td><a href="https://github.com/JingMatrix"><b>JingMatrix</b></a><br>维护 <a href="https://github.com/JingMatrix/LSPosed">LSPosed</a> 与 <a href="https://github.com/JingMatrix/Vector">Vector</a>。本项目的界面与交互参考了 LSPosed Manager，工具链也来自 LSPosed 生态。</td>
  </tr>
  <tr>
    <td align="center"><a href="https://github.com/JingMatrix/LSPlant"><img src="https://github.com/LSPosed.png" width="80" alt="LSPosed"></a></td>
    <td><a href="https://github.com/JingMatrix/LSPlant"><b>LSPlant</b></a> 与 Xposed / LSPosed 社区</td>
  </tr>
  <tr>
    <td align="center"><a href="https://github.com/lingbai-rong"><img src="https://github.com/lingbai-rong.png" width="80" alt="lingbai-rong"></a></td>
    <td><a href="https://github.com/lingbai-rong/PuddingPods"><b>lingbai-rong/PuddingPods</b></a><br>借助该项目的协议逆向文档完成了布丁 PUDDING（MD-TWS-056）的适配：GAIA V4 over RFCOMM/SPP 连接、5 档降噪设备码映射、三路电量（含充电盒）读取、增益与指示灯控制。</td>
  </tr>
  <tr>
    <td align="center">AI</td>
    <td>多款 AI 助手参与了开发。</td>
  </tr>
</table>

## 免责声明

> [!WARNING]
> 本项目仅供学习与研究 Android 逆向和蓝牙协议，请勿用于商业用途或侵犯他人权益。使用本项目造成的一切后果由使用者自行承担。
