# 安全与权限边界

TWS Latency 是面向特定 Android 系统接口的本地蓝牙低延迟控制工具。项目尚未经过独立第三方安全审计。

## 权限与隐私模型

应用清单仅声明三项权限，**不申请 `INTERNET` 或蓝牙扫描/连接权限**：

| 权限 | 用途 |
| --- | --- |
| `org.twsaudio.latency.permission.DIRECT` | 应用自定义 `signature` 级权限，保护应用与系统蓝牙进程内 Hook 接收器之间的定向有序广播。 |
| `moe.shizuku.manager.permission.API_V23` | 连接用户已启动并显式授权的 Shizuku 服务，用于免 Root 游戏场景后端。 |
| `android.permission.PACKAGE_USAGE_STATS` | 仅在用户启用 LSPosed「按应用开启」规则并前往系统设置手动授予「使用情况访问」后，在本机判断所选应用是否处于前台。 |

- 应用禁用系统备份（`android:allowBackup="false"`），不在本地持久化或向外导出蓝牙设备名称、MAC 地址、使用历史、音频内容或系统日志。
- 「关于」页的复制诊断仅包含应用版本、后端名称、状态枚举标题与简要状态说明，仅驻留当前进程内存。

## 跨进程信任与调用边界

1. **LSPosed 蓝牙进程接口（`BluetoothHook` ↔ 应用）**
   - 仅在 Android 14+（API 34+）且包名、进程名均为 `com.android.bluetooth` 时注册。
   - 控制广播要求有序广播、签名权限保护、`BroadcastOptions.setShareIdentityEnabled(true)` 发送者身份校验（限定 `org.twsaudio.latency` 且属于主用户 User 0），并校验单调时钟 `elapsedRealtime()` 请求有效期（超过 5 秒拒绝），拒绝过期或非主用户请求。
   - `DirectConfig` ContentProvider（`android:exported="true"`）在 `call()` 入口强制核对 `Binder.getCallingUid()` 必须等于主用户下的 `com.android.bluetooth` UID，且仅返回规则位掩码、暂停状态、互斥忙标志与前台是否命中的布尔值，不向蓝牙进程传输目标应用包名列表，也不实现 `query` / `insert` / `update` / `delete` 数据表导出。

2. **Shizuku 场景服务接口（`SceneClient` ↔ `SceneService`）**
   - `SceneService` 在启动时记录绑定方 UID 并校验其属于主用户应用 UID；`onTransact` 校验接口描述符与调用方 UID，非所属应用调用直接抛出 `SecurityException`（仅允许所属应用、root 或 shell 触发标准销毁事务）。
   - 每次操作通过 `UserManager.isUserForeground()` 确认主用户仍在前台。服务仅封装固定的 `Settings.System`（`is_game_mode`、`current_game_package`）读写/删除及 `Settings.Secure`（`is_game_mode`）、`persist.bluetooth.enablebitpool` 只读查询，不接受任意 Shell 命令或任意设置键名；单次子进程调用设有 4 秒超时，并对包名格式和模式取值（`""` / `"0"` / `"1"`）做白名单校验。

3. **状态恢复与系统限制**
   - 两条后端共享主用户蓝牙与游戏场景状态，因此均拒绝在副用户或工作资料中运行，并通过本地回滚日志（`scene_journal`）与启动计数占用标记（`direct_pending_boot`）保持互斥。
   - Android `Settings.System` 不具备跨进程原子比较交换（CAS）能力：写入前与恢复前虽会复读核对，无法在外部组件并发写入完全相同的值时严格区分所有者。遇到外部游戏接管时应用会放弃覆盖并保留清理提示。

## 异常恢复建议

- 覆盖安装、切换后端、清除应用数据或卸载前，请先在原后端关闭已开启的状态并确认恢复。
- 若 LSPosed 直切异常或蓝牙编码未恢复，可先断开重连耳机；仍异常时在 LSPosed 管理器停用本模块并重启手机。
- 若 Shizuku 场景未恢复，请保留应用数据（勿先卸载或清数据，以免丢失 `scene_journal` 回滚基线），退出游戏后使用同一后端再次点击「关闭」。

## 问题与漏洞报告

如发现权限校验绕过、跨用户越权或状态破坏风险，请优先通过 GitHub 仓库的 **Private Vulnerability Reporting**（Security → Report a vulnerability）私密提交，附上复现步骤、Android/ROM 版本与脱敏后的最小日志，请勿在公开 Issue 中附带包含个人蓝牙 MAC 地址或序列号的原始抓包与系统转储。
