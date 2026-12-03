# Pocket Agent 1.0

**简体中文** | [English](README_EN.md)

Pocket Agent 是一个独立的 Android 竖屏 AI 对话与手机任务应用，使用随包提供的 OpenCode 2.2.6 运行时。它与旧版 OpenCode Phone 是不同的 Android 包，不会覆盖旧应用或自动读取旧应用的数据。

> **仅配置 DeepSeek 官方按量计费 API。** 首次使用须自行提供 DeepSeek API Key；聊天、工具循环、标题、图像识别和上下文压缩都可能产生费用。实际计费、余额和价格以 [DeepSeek 官方定价](https://api-docs.deepseek.com/quick_start/pricing/)为准。

## 1.0 的边界

- Android 应用 ID：io.github.iamsbbushi.pocketagent；版本号 1.0，versionCode 为 1；仅 arm64-v8a。
- 主界面可选择 deepseek/deepseek-flash 和 deepseek/deepseek-v4-pro。Flash 支持图像输入；Pro 作为文本模型使用，具体能力以 DeepSeek 当前文档为准。
- 应用发送、OCR 和手动压缩入口均检查模型和 API Key；OpenCode 的 provider policy 禁用其他 provider、OpenCode 免费接入及其网络搜索入口。应用不刷新或提供 OpenCode 免费模型目录。
- 旧的对外 OpenAI 兼容本地 API / 反向代理服务和 DeepSeek 本地密钥转发桥已移除。内置引擎和手机工具仍在 127.0.0.1 上使用带随机令牌或密码的**内部通信**。
- 可选的模型专用 SOCKS 是客户端发起连接时使用的**正向代理**，不是对外提供模型接口的反向代理；关闭时使用系统网络及系统 VPN 规则。联网搜索/下载可能访问非 DeepSeek 网站。
- 系统为开放式助手：Work、导入的 Skill、手机控制及其工具可执行用户授权的操作。上述 provider 限制覆盖应用内模型入口与原生引擎常规 provider 路径，并**不是**隔离恶意插件、任意 shell、Root 或手机上其他应用的网络沙箱；不能声称从整台设备彻底封禁所有第三方模型服务。

## 功能概览

- 流式对话、历史会话、本地保存、编辑和重发、AI 标题、上下文占用与手动压缩。
- 记忆及可导入的 Skill；内置 REA / Android 逆向分析和安全测试经验包。为了本版本的发布范围，不再内置“模型破甲”经验包。
- 手机控制支持无障碍服务、Shizuku 及可用时的 Root 后端；控制时可选系统悬浮窗动画。授权以 Android 实际提示和用户设置为准。
- 工作区、本地 Linux 用户态工具、Android Java 工程编译，以及已有的 AAR / JNI 打包和 CameraX / TensorFlow Lite 依赖包。设备、ABI 和项目的具体兼容性仍需逐项验证。
- 可选 DeepSeek Flash 图像识别、联网搜索、文件下载以及工作区代码搜索。功能开启、网络和权限条件会影响可用性。

## 使用

1. 安装自己信任来源的 APK。新的应用 ID 与旧版并存；旧版会话不会自动迁移。
2. 打开设置 → **DeepSeek 官方 API 设置**，填写自己的 API Key；核对官方定价，再选择付费模型发送消息。
3. 若需要手机控制，选择一个后端并在设备上完成相应授权；不需要控制手机时不必授权。悬浮窗是独立的可选权限。
4. 可按需开启 OCR、网络、记忆和 Skills；执行工具之前请确认提供的文件及操作范围。

按此前的产品选择，API Key 在应用私有 SharedPreferences 内以明文保存并允许在设置中查看；它不被写入项目模型配置，也被排除在 Android 云备份和设备迁移备份之外。已 Root 的设备、调试构建和具有足够权限的代码仍可能读取密钥；密钥泄露时请及时在 DeepSeek 平台撤销。

## 构建

需要 Android Studio / Android SDK 36、JDK 17+、Python 3 和 Node.js。主运行时库约 242 MiB，不提交到普通 Git 仓库；构建前运行：

~~~bash
python tools/fetch-paid-engine.py
~~~

该脚本从 npm 官方源获取固定版本并检查包完整性、原始及适配后的 SHA-256。若已有官方 2.2.6 ARM64 musl .tgz：

~~~bash
python tools/fetch-paid-engine.py --archive /path/to/cli-linux-arm64-musl-2.2.6.tgz
~~~

然后配置本机 local.properties 中的 sdk.dir，运行：

~~~bash
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
node --test tools/test-native-stream.mjs tools/test-v2-stream.mjs tools/test-phone-policy.mjs
~~~

Windows 用户可使用 gradlew.bat；如果 Android AIDL 编译器因中文临时路径报编码错误，请先将 TEMP、TMP 和 Java 临时目录设为纯英文路径。Debug APK 位于 app/build/outputs/apk/debug/app-debug.apk；debug 签名仅用于测试。引擎的其他依赖、工具链和许可证说明在 app/src/main/assets/OPEN_SOURCE_NOTICES.txt 及 app/src/main/assets/licenses/。

### 离线模型链路验证

以下测试需要同版本 OpenCode 2.2.6 的**本机**可执行文件；它仅连接本地模拟服务器、使用虚构密钥，不调用真实 DeepSeek：

~~~bash
python tools/test-paid-provider.py --opencode /path/to/opencode-2.2.6
~~~

测试覆盖 DeepSeek 两个模型 ID、请求中的 safety_check.high、流式内容与拒答信号、非 DeepSeek 模型拒绝，以及模拟手机工具调用和结果回传。模拟测试不能替代 ARM64 真机及真实 DeepSeek Key 的在线验收。

## 数据、费用与发布

DeepSeek 请求配置了官方 safety_check: {"level":"high"}。拒答到达后应用清除当前显示文本和思考内容，并在后续对话中不复用该次原生会话。流式文本在拒答到达之前可能已经显示；旧原生会话可能仍保留在本机数据库中，直到用户删除会话。DeepSeek 官方明确说明此检查只是基础风险控制，不替代服务提供者的内容审核及其他义务：[安全说明](https://api-docs.deepseek.com/guides/safety/)。

本项目使用 OpenCode 及多个第三方依赖。项目自己的授权参见 [LICENSE](LICENSE)，各组件分别遵循各自许可证；它们不因项目采用 MIT 而改变。公开分发或提供面向公众的服务前，应核查第三方组件分发许可、DeepSeek 平台条款、适用的内容审核、AI 标识及其他监管要求；任何技术方案均不能保证“没有任何法律风险”。

## 测试状态

当前仓库可运行 JVM 单测和 Node 测试，并提供本地模拟 DeepSeek 请求的测试脚本。当前版本的真机安装、真实 DeepSeek 在线请求、各手机后端及上架合规性，以实际验收结果为准，不由单元测试推断。
