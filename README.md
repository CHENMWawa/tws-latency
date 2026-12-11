# TWS Latency / 蓝牙低延迟开关

**0.2.0-rc1 是第二版测试候选，不是实机验收后的稳定版。** 一个 APK，两条独立后端。没有手机型号、厂商名称、构建号或 Android 15 白名单；也不按耳机名称或厂商支持名单拦截。依然使用 vivo 私有接口，允许尝试不代表已验证兼容。已有接口分析来自 iQOO 9（OriginOS 5 / Android 15）和 iQOO TWS 2，不外推到其他固件或耳机。

| 后端 | 使用条件 |
| --- | --- |
| **LSPosed · 蓝牙直切（默认）** | Android 14+，需要 Android 的广播发送者身份校验 API。启用模块，只勾选系统蓝牙 `com.android.bluetooth`，然后手动重启。对活动 A2DP 设备调用固件的切换接口，不写游戏场景，也不会回退到 Shizuku。 |
| **Shizuku · 免 Root** | Android 13+，需启动 Shizuku v13+（可用无线调试）并授权。仅此模式可修改游戏场景包名，默认 `com.tencent.tmgp.dfm`（三角洲行动国服），只影响下次开启，不启动游戏。只写 `Settings.System` 的 `current_game_package` 和 `is_game_mode`，不会写 `Settings.Secure`，不要求固定耳机路由；场景键缺失或厂商标志未知时仍允许尝试。 |

### 使用

1. 连接耳机，退出游戏。启动主页自动读取状态；顶部切换后端，底部「主页／关于」。关于页的 GitHub 仓库地址暂留空。
2. 用状态卡开／关。直切会短时复查 SBC 编码与厂商标志，这不是端到端延迟测量。兼容模式的「场景已开启」只表示场景状态已写入，不表示耳机低延迟已确认。切换可能短暂断音，本应用不控制播放器。
3. 「控制中心」里分别点击「添加 LSPosed」和「添加免 Root」，由系统弹窗确认。若系统没弹窗，下拉控制中心 → 编辑，查找「低延迟 · LSPosed」和「低延迟 · 免 Root」。两个磁贴不依赖主页所选后端；点击前会重新核对实际状态，打开面板时也会自动读取。免 Root 磁贴缺少授权或服务时会打开设置页，不会自动开启。
4. 覆盖升级前如有首版遗留请求，先在旧版关闭；同一签名可保留应用数据。切换后端、清数据或卸载前先确认旧请求已关闭。直切掉线时先重连原耳机；无法通讯或蓝牙异常时停用模块并重启。场景恢复失败时保留应用数据并退出游戏，再用同一后端重试关闭。

两条路径都保留调用鉴权和互斥。涉及设备共享蓝牙状态和用户 0 的游戏场景，两条路径只在手机主用户使用；副用户或工作资料不会写入主用户状态。场景后端在写入前保留回滚记录，能区分原值为 `0`、空字符串和不存在。仅在当前值仍匹配本次请求时恢复，不抢写其他游戏场景。注意系统设置不提供原子比较交换；同时写入完全相同的值时无法可靠区分所有者。

### 隐私

应用不申请联网权限，不上传或持久化耳机名称、蓝牙地址、系统日志或音频。只在本地保存后端选择、用户输入的包名及回滚所需状态；禁用应用备份。蓝牙模块会使用连接设备对象执行切换，但不会导出它。应用没有遥测；OriginOS 自身的蓝牙、游戏场景日志与厂商诊断不由此项目控制。APK 和源码包不分发研究设备日志、固件、HCI 抓包、个人资料、签名私钥或密码。

## 从源码构建

需要 Linux、Bash、JDK 17+、Python 3.11+、curl，以及可运行的 `aapt`（旧版 aapt v1）、`zipalign`、`apksigner`。Ubuntu 24.04 可用 `sudo apt install aapt zipalign apksigner openjdk-21-jdk-headless python3 curl`。也可用环境变量 `AAPT`、`ZIPALIGN`、`APKSIGNER`、`JAVA` 指定本机工具路径。

```sh
FETCH=1 bash build.sh
```

依赖按版本和 SHA-256 校验，缓存默认在 `.deps/`（可用 `DEPS_DIR` 指定绝对路径）。第一次约需下载 180 MB。命令跑主机测试并生成 `build/tws-latency-unsigned.apk`；该文件不能直接安装。默认使用 Android 35 Java API/DEX 库，旧 `aapt` 链只用 Android 34 的框架资源打包；产物最低 API 33、目标 API 35；LSPosed 后端最低 API 34。无需从手机提取 OEM 文件，无需设置环境变量指向此前的私有工程目录。没有承诺各工具版本间逐字节复现。

要生成自己的可安装 APK，请使用**自行生成和保管**的签名证书。以下是 Bash 示例：

```sh
keytool -genkeypair -alias tws -keystore tws-release.p12 -storetype PKCS12 \
  -keyalg RSA -keysize 3072 -validity 9125 -dname 'CN=TWS Latency'
read -rsp 'Keystore password: ' APK_KS_PASS; echo
export APK_KS_PASS
APK_KEYSTORE="$PWD/tws-release.p12" APK_KEY_ALIAS=tws bash build.sh
unset APK_KS_PASS
```

签名安装包在 `build/tws-latency.apk`（目录可由 `OUT_DIR` 指定）。构建在输出前检查 ZIP、DEX、应用组件、权限白名单、对齐及 APK 签名。本次发布与首版使用同一 RC 签名；不能覆盖其他证书签的构建；如要卸载重装，务必先关闭和核对原请求。

## 发布前验证

- 已完成：主机场景测试（状态及操作方向、空／缺失原值、只读查询、局部写入、接管与回滚）、两后端及磁贴声明静态检查、签名与对齐。
- 原型实验曾在特定固件触发厂商低延迟，但不是此 APK 的实机验收；默认游戏包名亦未验收。实机步骤见 [验收清单](docs/TESTING.md)。

源码使用 [Apache-2.0](LICENSE)。保留 [Shizuku API 的 MIT 许可证](licenses/Shizuku-API-MIT.txt) 与 [第三方说明](app/src/main/assets/THIRD_PARTY.txt)。Xposed API 只用于编译，不随 APK 分发。项目与 iQOO、vivo、LSPosed、Shizuku 和 KernelSU 无隶属关系。
