# 第三方声明与许可证说明

TWS Latency 源码采用 [Apache License, Version 2.0](LICENSE) 开源发布。

## 随 APK 打包的第三方组件

构建生成的 APK 内包含以下开源运行时依赖及其许可文本（亦见 `app/src/main/assets/THIRD_PARTY.txt`）：

- **Shizuku API / Provider / Shared / AIDL `13.1.5`**
  - 许可证：MIT License（完整文本见 [`licenses/Shizuku-API-MIT.txt`](licenses/Shizuku-API-MIT.txt) 及 APK 内 `assets/Shizuku-API-MIT.txt`）
  - 上游项目：<https://github.com/RikkaApps/Shizuku-API>
- **AndroidX Annotation `1.3.0`**
  - 许可证：Apache License 2.0（Copyright The Android Open Source Project）
  - 上游说明：<https://developer.android.com/jetpack/androidx/releases/annotation>

## 仅编译期与构建工具依赖

以下组件仅在构建或编译阶段由 `tools/prepare_deps.py` 按固定 SHA-256 获取使用，**不随 APK 或本源码仓库分发**：

- **Xposed Bridge API `82`**（编译期存根，`tools/check_apk.py` 会校验产物 DEX 中绝不包含 `de.robv.android.xposed.*` 类）
- **Android SDK Platform `35` / `34` 存根库**、**Eclipse Compiler for Java (ECJ) `3.38.0`**、**Android R8/D8 `8.7.18`**

## 独立性声明

本仓库不包含任何手机厂商固件、提取的 DEX/APK、反编译代码、蓝牙抓包或签名私钥。本项目为独立开源实现，与 vivo、iQOO、OriginOS、LSPosed、RikkaApps / Shizuku 及 KernelSU 无隶属、赞助或官方背书关系。
