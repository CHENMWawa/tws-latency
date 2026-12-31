# TWS Latency / 蓝牙低延迟开关

**当前正式版：0.3.0。** 一个 APK，两条独立后端。没有手机型号、厂商名称、构建号或 Android 15 白名单；也不按耳机名称或厂商支持名单拦截。依然使用 vivo 私有接口，允许尝试不代表所有固件或耳机均已验证兼容。已有接口分析来自 iQOO 9（OriginOS 5 / Android 15）和 iQOO TWS 2，不外推到其他固件或耳机。

| 后端 | 使用条件 |
| --- | --- |
| **LSPosed · 蓝牙直切（默认）** | Android 14+，需要 Android 的广播发送者身份校验 API。启用模块，只勾选系统蓝牙 `com.android.bluetooth`，然后手动重启。对活动 A2DP 设备调用固件的切换接口，不写游戏场景，也不会回退到 Shizuku。 |
| **Shizuku · 免 Root** | Android 13+，需启动 Shizuku v13+（可用无线调试）并授权。仅此模式可修改游戏场景包名，默认 `com.tencent.tmgp.dfm`（三角洲行动国服），只影响下次开启，不启动游戏。只写 `Settings.System` 的 `current_game_package` 和 `is_game_mode`，不会写 `Settings.Secure`，不要求固定耳机路由；场景键缺失或厂商标志未知时仍允许尝试。 |

### 安装与升级

下载 [正式版 APK](https://github.com/CHENMWawa/tws-latency/releases/latest)。**0.1.0-rc1 至 0.3.0-rc1 与正式版签名不同，不能直接覆盖。** 先在旧版暂停自动化、关闭原后端并确认恢复，再决定是否卸载重装。卸载会清除设置、自动化规则和回滚记录；未恢复时不要卸载或清数据。使用 LSPosed 时，重新检查模块和蓝牙作用域后重启手机。

### 使用

1. 连接蓝牙音频设备并选作媒体输出，退出游戏。首次进入主页自动读取，切回主页沿用缓存，只有蓝牙或场景变化或手动刷新才重查。顶部切换后端，底部「主页／关于」；关于页可点击 [GitHub 仓库链接](https://github.com/CHENMWawa/tws-latency)，并可复制本次进程中最近一次手动操作或规则设置的结果。
2. 用状态卡开／关。直切会复查 SBC 编码与厂商标志。切换超时显示「操作未确认」并保留关闭或检查状态的入口；不强行清除蓝牙进程内部的等待标志。这不是端到端延迟测量。兼容模式的「场景已开启」只表示场景状态已写入，不表示耳机低延迟已确认。切换可能短暂断音，本应用不控制播放器。
3. 「控制中心」里分别点击「添加 LSPosed」和「添加免 Root」，由系统弹窗确认。若系统没弹窗，下拉控制中心 → 编辑，查找「低延迟 · LSPosed」和「低延迟 · 免 Root」。两个磁贴不依赖主页所选后端；点击前会重新核对实际状态，打开面板时也会自动读取。免 Root 磁贴缺少授权或服务时会打开设置页，不会自动开启。
4. 覆盖前先在旧版关闭正在使用的后端。同一签名可保留数据；升级后 LSPosed 用户需重启手机，让蓝牙进程加载新版本。切换后端、清数据或卸载前先确认旧请求已关闭。直切掉线时先重连原耳机；无法通讯或蓝牙异常时停用模块并重启。场景恢复失败时保留应用数据并退出游戏，再用同一后端重试关闭。

两条路径都保留调用鉴权和互斥。涉及设备共享蓝牙状态和用户 0 的游戏场景，两条路径只在手机主用户使用；副用户或工作资料不会写入主用户状态。场景后端在写入前保留回滚记录，能区分原值为 `0`、空字符串和不存在。仅在当前值仍匹配本次请求时恢复，不抢写其他游戏场景。注意系统设置不提供原子比较交换；同时写入完全相同的值时无法可靠区分所有者。

### LSPosed 自动化

规则默认关闭，可以组合使用，只作用于当前 A2DP 媒体输出。不依赖设备名或白名单；未使用 A2DP 的通话、LE Audio 等路径不在本版实现范围内。

| 规则 | 行为 |
| --- | --- |
| 始终开启 | 有可用媒体输出时尝试开启；已确认的状态意外掉落时尝试恢复。 |
| 按应用开启 | 选择应用并开启 Android「使用情况访问」后，所选应用在前台时开启。离开该应用或锁屏后恢复，除非仍有手动开启或其他规则维持。分屏和浮窗依据系统报告的活动事件，不保证能判定唯一前台。 |
| 意外掉落时恢复 | 只恢复本应用已确认开启且仍应保持的直切，不主动把关闭状态变成开启。失败不会无限重试。 |
| 连接时开启 | 蓝牙音频设备成为当前 A2DP 媒体输出时尝试一次；启用或恢复规则时，已有的媒体输出也适用。单独开启本规则不追踪恢复。 |

手动关闭优先，会暂停已启用的自动规则；直到手动开启或点「恢复自动化」，不会因重连或进入目标应用而擅自恢复。切到 Shizuku 前，先暂停自动化并确认直切已恢复；只切主页标签不会切换蓝牙状态。

### 隐私

应用不申请联网权限，不上传或持久化耳机名称、蓝牙地址、系统日志或音频。只在本地保存后端选择、用户指定的包名和规则及回滚所需状态；禁用应用备份。按应用规则在本机读取 Android 活动事件，蓝牙进程只接收规则位和前台是否命中的结果；不保存使用历史。蓝牙模块会使用连接设备对象执行切换，但不会导出它。应用没有遥测；OriginOS 自身的蓝牙、游戏场景日志与厂商诊断不由此项目控制。APK 和源码包不分发研究设备日志、固件、HCI 抓包、个人资料、签名私钥或密码。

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

签名安装包在 `build/tws-latency.apk`（目录可由 `OUT_DIR` 指定）。构建在输出前检查 ZIP、DEX、应用组件、权限白名单、对齐及 APK 签名。自行签名的 APK 不能覆盖不同签名的发行包。

## 发布前验证

- 构建验证：主机场景测试（状态及操作方向、空／缺失原值、只读查询、接管与回滚）、LSPosed 自动化规则与超时的主机测试、两后端及磁贴声明静态检查、签名与对齐。主机测试不验证 vivo 私有接口、Android 跨进程通信或实机延迟。
- 原型实验曾在特定固件触发厂商低延迟，但不是此 APK 的实机验收；默认游戏包名亦未验收。实机步骤见 [验收清单](docs/TESTING.md)。

### 发行包校验

从 [GitHub Releases](https://github.com/CHENMWawa/tws-latency/releases) 下载对应版本的 APK（或源码压缩包）与 `SHA256SUMS` 后，可在下载目录执行：

```sh
sha256sum --ignore-missing -c SHA256SUMS
```

官方 `0.3.0` APK 签名证书 SHA-256（`apksigner verify --print-certs`）：

```text
1db061bafe90e70bd7f31a6285b53519ee8cc7ce3d199d86c0733798b9a1ab17
```

更多说明见 [版本记录](CHANGELOG.md) · [开发与构建](CONTRIBUTING.md) · [安全与权限边界](SECURITY.md) · [第三方声明](NOTICE.md)。

源码使用 [Apache-2.0](LICENSE)。保留 [Shizuku API 的 MIT 许可证](licenses/Shizuku-API-MIT.txt) 与 [第三方说明](app/src/main/assets/THIRD_PARTY.txt)。Xposed API 只用于编译，不随 APK 分发。项目与 iQOO、vivo、LSPosed、Shizuku 和 KernelSU 无隶属关系。
