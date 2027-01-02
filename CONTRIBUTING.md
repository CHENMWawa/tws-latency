# 开发与构建

项目使用纯 Bash 与固定 SHA-256 校验依赖构建，不依赖 Gradle Wrapper 或私有 OEM SDK。

## 环境要求

- Linux、Bash、Python 3.11+、JDK 17+（推荐 OpenJDK 21）、`curl`
- Android 打包与校验工具：`aapt`（aapt v1）、`zipalign`、`apksigner`

在 Ubuntu 24.04 上可直接安装：

```sh
sudo apt update
sudo apt install -y aapt zipalign apksigner openjdk-21-jdk-headless python3 curl
```

也可通过环境变量 `JAVA`、`AAPT`、`ZIPALIGN`、`APKSIGNER`、`DEPS_DIR`、`OUT_DIR` 指定本机工具与输出路径。

## 测试与构建流程

```sh
# 1. 下载并按 SHA-256 校验编译依赖，运行主机单元测试，构建未签名 APK 并执行静态检查
FETCH=1 bash build.sh

# 2. 检查工作区补丁格式与空白字符
git diff --check
```

`build.sh` 会依次执行：

1. `tools/prepare_deps.py`：校验所有固定版本依赖（Android 35/34 平台库、ECJ 3.38.0、R8 8.7.18、Xposed API 82、AndroidX Annotation 1.3.0、Shizuku 13.1.5）的 SHA-256。
2. 主机单元测试：`SceneControllerTest`（游戏场景读写、空/缺失原值回滚、外部接管与异常中断）与 `DirectPolicyTest`（LSPosed 按需轮询、自动化规则组合、前台有效期、手动暂停与切换超时边界）。
3. 资源编译、ECJ 编译、D8 字节码转换、`zipalign` 对齐，以及 `tools/check_apk.py` 静态结构检查（ZIP 条目白名单、DEX 类完整性、Xposed 仅编译期依赖不打包、权限白名单与双磁贴声明）。

本地构建与 CI 共用 `tools/sign_apk.sh`，直接签名已对齐的 APK。CI 每次只编译一次，普通分支和 PR 使用临时证书，官方版本标签使用正式证书。

如需生成可安装的签名 APK，请使用自行生成并妥善保管的签名证书，具体命令见 [README.md](README.md#从源码构建)。

## 贡献与提交准则

- 保持两条后端相互独立：LSPosed 直切与 Shizuku 场景模式各有明确前置条件与失败状态，不得加入静默跨后端回退。
- 界面与磁贴只消费 `BackendState.Snapshot` 的类型化状态与动作方向，不通过展示文案反推状态。
- **严禁提交**任何厂商固件二进制、提取的 DEX/APK、反编译产物、蓝牙 HCI/btsnoop 抓包、设备 MAC 地址、序列号、签名密钥（`.p12` / `.jks` / `.keystore`）或个人设备日志。
- 修改权限、跨进程接口或第三方依赖时，同步更新 `tools/check_apk.py`、[安全与权限边界](SECURITY.md) 与 [第三方声明](NOTICE.md)。
- 实机回归请按 [实机验收清单](docs/TESTING.md) 记录机型、系统版本、耳机型号与观察结果，区分「接口调用成功」「系统标志变化」与「实测音频延迟」。
