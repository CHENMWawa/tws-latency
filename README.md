# TWS Latency / 蓝牙低延迟开关

**0.1.0-rc1 是测试候选版，不是已实机验收的稳定版。** 一个 APK，两个独立后端。当前只接受 iQOO 9（`V2171A`）、OriginOS 5 / Android 15、固件 `PD2171_A_15.3.19.0.W10`，目标耳机 iQOO TWS 2；只支持设备主用户。修改适配检查并不能让其他固件获得兼容性。

| 后端 | 行为与条件 |
| --- | --- |
| **LSPosed · 蓝牙直切（默认）** | 需要可用的 LSPosed；只勾选系统蓝牙 `com.android.bluetooth`，然后手动重启。模块在蓝牙进程里对已检查的 A2DP 耳机调用 vivo 原有编码切换方法，不写游戏场景设置。只接受本应用的签名权限和系统提供的发送者身份。模块不在线、不应答或拒绝时，不会自动走 Shizuku。 |
| **Shizuku · 游戏场景兼容（主动选择）** | 需要已启动的 Shizuku v13+，由用户授权。仅此模式显示包名设置，默认 `com.tencent.tmgp.dfm`（三角洲行动国服）。**没有特殊需求请保持默认。** 修改包名只影响下次开启，不会启动游戏或伪装成该进程。应用只写 `Settings.System` 的 `current_game_package` 和 `is_game_mode`；不禁用游戏魔盒，不写 `Settings.Secure`。共享场景可能引来其他系统优化，也可能被系统覆盖。 |

### 使用和恢复

1. 连接耳机并将它选为媒体输出，退出游戏；先点「刷新状态」。不需要让播放器开始播放才能发起请求。
2. 点「开启」，再刷新区分**请求已提交**、A2DP 编码和厂商标志。普通 SBC 或调用成功不等于低延迟，更不是毫秒数测量。切换可能短暂断音，本应用不会控制播放器。
3. 点「关闭」后刷新核对；固件恢复编码可延后。直切只尝试恢复本模块在当前蓝牙进程中持有的原耳机；掉线时先重连原耳机。若模块无法通讯或蓝牙异常，停用模块并手动重启手机，重连后核对编码。
4. 切后端或卸载前先关闭旧请求。场景后端会先保存本地回滚记录，核对值再写；遇到外部接管不会强制清场。若还原失败，保留应用数据，退出游戏后用同一后端点「关闭」。清数据或卸载会丢失场景还原记录。Android Settings 不提供这两项设置的原子比较交换；如果其他程序同时写入，特别是写入完全相同的值，不能可靠区分所有者。

### 隐私

应用不申请联网权限，不上传或持久化耳机名称、蓝牙地址、系统日志或音频。只在本地保存后端选择、用户输入的包名及回滚所需状态；禁用应用备份。蓝牙模块会使用连接设备对象执行切换，但不会导出它。应用没有遥测；OriginOS 自身的蓝牙、游戏场景日志与厂商诊断不由此项目控制。APK 和源码包不分发研究设备日志、固件、HCI 抓包、个人资料、签名私钥或密码。

## 从源码构建

需要 Linux、Bash、JDK 17+、Python 3.11+、curl，以及可运行的 `aapt`（旧版 aapt v1）、`zipalign`、`apksigner`。Ubuntu 24.04 可用 `sudo apt install aapt zipalign apksigner openjdk-21-jdk-headless python3 curl`。也可用环境变量 `AAPT`、`ZIPALIGN`、`APKSIGNER`、`JAVA` 指定本机工具路径。

```sh
FETCH=1 bash build.sh
```

依赖按版本和 SHA-256 校验，缓存默认在 `.deps/`（可用 `DEPS_DIR` 指定绝对路径）。第一次约需下载 180 MB。命令跑主机测试并生成 `build/tws-latency-unsigned.apk`；该文件不能直接安装。默认使用 Android 35 Java API/DEX 库，旧 `aapt` 链只用 Android 34 的框架资源打包；产物仍要求/面向 API 35。无需从手机提取 OEM 文件，无需设置环境变量指向此前的私有工程目录。没有承诺各工具版本间逐字节复现。

要生成自己的可安装 APK，请使用**自行生成和保管**的签名证书。以下是 Bash 示例：

```sh
keytool -genkeypair -alias tws -keystore tws-release.p12 -storetype PKCS12 \
  -keyalg RSA -keysize 3072 -validity 9125 -dname 'CN=TWS Latency'
read -rsp 'Keystore password: ' APK_KS_PASS; echo
export APK_KS_PASS
APK_KEYSTORE="$PWD/tws-release.p12" APK_KEY_ALIAS=tws bash build.sh
unset APK_KS_PASS
```

签名安装包在 `build/tws-latency.apk`（目录可由 `OUT_DIR` 指定）。构建在输出前检查 ZIP、DEX、应用组件、权限白名单、对齐及 APK 签名。候选件使用独立的 RC 证书，不保证能覆盖其他证书签的构建；如要卸载重装，务必先关闭和核对原请求。

## 发布前验证

- 已验证：主机上的场景状态机测试（含重复开启、只读刷新、部分写入和第三方接管）、两条后端与 Shizuku 依赖的静态打包检查、签名和对齐。
- 既有原型：shell 身份下用普通 App 包名触发过 SBC 和厂商低延迟 MTU。这不是本 APK 的验收结果；默认三角洲包名也没有实测。
- 待验证：见 [实机验收清单](docs/TESTING.md)。未经验证，不建议作为稳定版公开分发。

源码使用 [Apache-2.0](LICENSE)。保留 [Shizuku API 的 MIT 许可证](licenses/Shizuku-API-MIT.txt) 与 [第三方依赖说明](app/src/main/assets/THIRD_PARTY.txt)。Xposed API 只在编译时使用，不随 APK 分发。项目与 iQOO、vivo、LSPosed 和 Shizuku 无隶属关系。