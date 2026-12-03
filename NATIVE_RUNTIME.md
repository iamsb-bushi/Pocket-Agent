## 2.3.0 增补

新打包 musl Linux 用户态工具链和 NDK launcher；固定来源 / 完整 BusyBox 源码 / 可重现哈希见 LINUX_RUNTIME.md。原有 OpenCode/Bun 五个 ELF 和引擎版本不变，Shizuku OEM 修复不变；没有替换成其他模型或改动鉴权。

# 内置原生运行时与可重现适配

## Pocket Agent 1.0：OpenCode V2 2.2.6

当前 APK 的推理 / Agent 引擎是官方 npm 包 `@opencode/cli-linux-arm64-musl@2.2.6`。原始 ARM64 可执行文件 SHA-256 为 `6c89b7a12b10812703215910df45bba5304998f744c96b6a9f19ddee0946d9ef`；按既有 Android 动态库名方案仅改 23 字节后为 `6b6ba0efc603146a9f735d03f0715584a28d3185209deb241bd0827f41a83d36`。下载与校验可使用 `tools/fetch-paid-engine.py`。

V2 不再由 `run` 自动派生错误的 loader 自我启动。APK 先启动 `serve --stdio --port 0`，验证 `/api/info` 和手机插件 active，再启动 CLI 并显式连接该 loopback 服务。服务密码每次随机生成，只存在本次子进程环境中。

本变体不下载免费模型目录；应用发送入口和 OpenCode provider policy 只允许 DeepSeek 官方 API。可选的 SOCKS 是本机正向网络路由，不是对外的模型反向代理服务。

## 保留的 1.18.34 离线依赖与历史复现

以下内容记录 1.18.34 时代的二进制适配与离线 bootstrap。当前 APK **不再运行 1.18.34 引擎**；`opencode-bootstrap-1.18.34.zip` 仅保留为旧工具定义的 Zod/schema 依赖，不执行旧插件 API。

1.18.34 曾作为 Linux ARM64 musl 原生发行版，在 Android 应用安装后的只读 nativeLibraryDir 中执行。不是脚本模拟推理，也不依赖 Termux。旧版本的对外本地 API 已移除。

## 原始组件

| 输入 | 版本 / 来源 | SHA-256 |
|---|---|---|
| opencode-linux-arm64-musl.tar.gz | [OpenCode v1.18.34 官方发行版](https://github.com/anomalyco/opencode/releases/tag/v1.18.34) | EAF0692E4B60DCA382A126CA607D617BE7B6EAF82D318A828F2B6EB1EACEA99A |
| 解包的 opencode | 同上，194621304 bytes | 0FC925D7F8F9562C90CD9D684AC96BAADEDB360E75602F074942A484BCECFA75 |
| ld-musl-aarch64.so.1 | Alpine musl 1.2.5-r12 / aarch64 | B5AFEB0DCC9E22E92F1088566B0D1C1562EF567A4ABEBAF4B0FD14000800B8ED |
| libgcc_s.so.1 | Alpine libgcc 14.2.0-r6 / aarch64 | 2D945D6CE360769B41FBFFC652C2440014BBD69416F13FE206FBAC19D32C9431 |
| libstdc++.so.6.0.33 | Alpine libstdc++ 14.2.0-r6 / aarch64 | 85F2CD6DB79578AB58BE4D12B7DF7482EBC003A37496C7544956D9157F8A2B3F |

Alpine .PKGINFO 中记录的构建源码提交：

- musl：`1546f29a1fd233db15464ce000b6247ed71b31e7`，[APKBUILD 与发行补丁](https://gitlab.alpinelinux.org/alpine/aports/-/tree/1546f29a1fd233db15464ce000b6247ed71b31e7/main/musl)。
- gcc：`fbf60319be3bbaf6dd32ef55cc6fb7189e05c266`，[APKBUILD 与发行补丁](https://gitlab.alpinelinux.org/alpine/aports/-/tree/fbf60319be3bbaf6dd32ef55cc6fb7189e05c266/main/gcc)。
- 上游 [musl v1.2.5 源码包](https://musl.libc.org/releases/musl-1.2.5.tar.gz)、[GCC 14.2.0 源码](https://gcc.gnu.org/git/?p=gcc.git;a=tree;hb=releases/gcc-14.2.0)、[OpenCode v1.18.34 源码](https://github.com/anomalyco/opencode/tree/v1.18.34)。

完整项目源码包包含下表的适配后运行时二进制，以便直接构建 APK；第三方原生运行时的独立源码来自上述固定版本，不声称由本项目自行编译了整个 OpenCode/Bun/GCC。

## 唯一二进制适配

`tools/pack-native-runtime.py` 先核对原始 SHA-256，只修改 ELF 的 DT_NEEDED 字符串，不做全文件盲目替换：

```text
libgcc_s.so.1          -> libgcc.so
libstdc++.so.6         -> libstdcpp.so
libc.musl-aarch64.so.1 -> libmusl.so
```

新名称在原空间中用 NUL 填充，ELF 布局不变。musl loader 在无 resolv.conf 的 Android 应用环境下将不可用的默认 `127.0.0.1` DNS 改成 `1.1.1.1`。模型连接始终通过本应用的局部 CONNECT 桥；直连由 Java 系统 DNS 解析，SOCKS 使用远端 DNS。此改动不修改 Android 系统 DNS 或其他应用代理。

OpenCode 原生二进制共改变 29 个字节；libgcc 19 个，libstdc++ 25 个，musl loader 6 个。未改模型鉴权、客户端身份、TLS 校验或上游工具执行代码。

| APK 文件 | SHA-256 |
|---|---|
| libopencode.so | 9A2FAD1521AC5B0F3269CC13A63905F14449144609D4CE8E7DC739B061CAFB6C |
| libopencode_loader.so / libmusl.so | 3ECC23031AEF311E47EA83FA9EF2C57C01D208F50B232617322D870DD47F4318 |
| libgcc.so | 72E28F2B3088C2A80F7C53A4EE612296BCC39BF1900F62BB5EF10B52DE63794A |
| libstdcpp.so | 6D700A766CFE26F5FFE31F2EE2B5B0B8387D309C4381110FEA8AAA4BED2B9997 |

脚本已使用上述原始文件实测，输出与 APK 中五个 .so 逐一哈希相同。

```powershell
python tools/pack-native-runtime.py --opencode <original-opencode> --loader <original-musl-loader> --gcc <original-libgcc> --stdcpp <original-libstdcpp> --output app/src/main/jniLibs/arm64-v8a
```

## 离线插件依赖

- 资产：`opencode-bootstrap-1.18.34.zip`，3648 个文件、解包 54862903 bytes。
- SHA-256：`656A44E3417D57528A59BE4D563990609C75AFD345686E799BD74109A8C8389C`。
- 根 package.json 固定 `@opencode-ai/plugin=1.18.34`，package-lock.json 保留传递依赖版本和完整性。
- `tools/pack-bootstrap.py` 从插件依赖 tar 生成确定性 zip，保留上游许可证文件，排除 node_modules/.bin。
- `licenses/bootstrap-packages.json` 列出实际打包的 JS 包、版本和 license 字段。

App 首次启动离线展开依赖；global、phone-project、chat-project 通过应用私有 symlink 共用依赖树。首次冷启动已在手机实测。

## Shizuku 执行后端

2.2.1 增加本应用的 AppComponentFactory 兼容初始化：在 Xiaomi/MediaTek 的 UserService 进程中，补齐缺失的 ActivityThread 进程名和 ApplicationInfo，避免 OEM LoadedApk 资源预加载空指针。只在当前进程 UID 为 shell/root 且没有绑定进程名时启用；不改变 UID、授权、系统框架、Shizuku APK 或 OpenCode 二进制。具体真机证据与验收见 TEST_REPORT.md。

使用官方 Maven API/Provider `dev.rikka.shizuku:*:13.1.5`；不使用已弃用的 newProcess，也不需要 rish、手机 adb 二进制或 Termux。

`ShellUserService` 实现 AIDL Binder，由用户已启动并授权的 Shizuku 服务运行。当前手机 Shizuku 服务为 UID 2000，即 ADB shell；root 启动时应如实报告 UID 0。App 仍以自己的普通 UID 运行，模型进程不会被整体提权。

命令有超时、输出上限、exit_code、真实 UID 和取消状态。每次命令前核对 Shizuku 授权；命令输出非零不会被当成成功。普通子命令在独立 setsid 进程组执行，停止/超时会清理该组。UserService 非 daemon，App 断开后不保持永久后台 shell。

Shizuku 管理器及其启动授权属于手机现有系统服务前提，不是 APK 内无条件获得 shell 权限。Android 11+ 可使用 Shizuku 的无线调试启动方式，无需电脑；重启后需按其要求重新启动服务。参考 [官方设置](https://shizuku.rikka.app/guide/setup/) 和 [UserService API](https://github.com/RikkaApps/Shizuku-API)。

## Windows 构建路径

AIDL 在中文工作目录/中文 TEMP 下会生成 CP936 路径注释，导致 UTF-8 编译失败。`tools/build-windows.ps1` 使用 D:/CodexBuild 的 ASCII staging 和 ASCII TEMP/JVM tmpdir，只复制项目文件，不删除原工程，不改全局环境；构建后把 APK 复制回原工作区。

```powershell
./tools/build-windows.ps1
```

许可证全文随 APK 位于 assets/licenses/；参见 assets/OPEN_SOURCE_NOTICES.txt。
