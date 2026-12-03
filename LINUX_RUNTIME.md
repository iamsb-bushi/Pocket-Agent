# 内置 Linux 用户态 2.3.1

Android 本身运行 Linux 内核；本版在普通 App UID 下提供真实 Linux musl 用户态和 OpenCode ELF，不是完整发行版、chroot、虚拟机或 Termux。执行入口均来自 APK 安装到 nativeLibraryDir 的只读可执行 ELF，不下载二进制到 filesDir 再 chmod 运行。应用私有 bin 是指向 APK launcher 的 symlink，覆盖安装后自动刷新安装路径。

## 启动链

`原生 OpenCode bash / App 命令控制台 → linux/bin/sh → liblinux_exec.so (NDK bionic PIE) → libopencode_loader.so → libbusybox.so ash`

`grep/glob → PATH rg → launcher → bundled musl loader → libripgrep.so`

App 内部会以 loader 显式启动 libopencode.so；1.0 不再把 opencode 命令作为普通 shell 的快捷入口。

本地控制台通过 launcher `--session` 建立独立进程组，原生 leader 在 exec 前回传带随机 nonce 的 PID；捕获器移除协议行，超时 / 停止杀同一组，避免 Android 没有公开 Process.pid 时只杀 shell 却留下后台子进程。Shizuku 的系统 shell 后端保持独立。

BusyBox 使用 musl `--argv0 busybox`，因为 `.so` 文件名不是 BusyBox applet 名。其余 applets 同一 launcher 按调用名分派。shell 是真实 BusyBox ash，不把它伪装成 GNU Bash；原生 OpenCode 为兼容保留 `bash` 工具 ID，支持通过 SHELL 选择 sh。HOME / XDG / TMP / PATH 均指向本 App；不改变系统 shell、系统 PATH 或其他代理。

## 固定组件 / 可重现处理

ripgrep / PCRE2 来自 Alpine v3.22 官方 aarch64 固定包，只适配 DT_NEEDED 较短库名。BusyBox 使用 1.37.0 + 同一 r20 的 41 个 Alpine 补丁重新编译，关闭 FEATURE_SUID、FEATURE_UTMP、FEATURE_WTMP、FEATURE_UPTIME_UTMP_SUPPORT；下表中 BusyBox 原始 ELF 仅为来源记录，不再部署该 SUID-enabled 原版：

| 包 | 包 SHA-256 | 原始 ELF SHA-256 |
|---|---|---|
| busybox 1.37.0-r20 | 9d25af67564c92a4a4c603462efdbcd23019e90b8785f1ebcad640cbb1551c93 | da988cc7d4ab9d83f1798f6e92cf4aa0ba5b0b8fd2bae5f1c7bd3f882a569c81 |
| ripgrep 14.1.1-r0 | f9c145aca9868a3a90d57d4eb89a4c1c92bc4f06870311d230856f68cf6e58bd | a28c48d4c208658b44cd5573b9a8f9792cebd055a862ae14482c5327314d1af1 |
| pcre2 10.46-r0 | 62fdc4a3d6b48ca211cf6480c5da55664b489ec2b192ca8942e5b1d60ebe9496 | 96f12ce474c569cb775e322d40b3ff63c6879a35eed7b65e49c3b864ddfaccd0 |

包下载路径为 `https://dl-cdn.alpinelinux.org/alpine/v3.22/main/aarch64/`（busybox / pcre2）及 `community/aarch64/`（ripgrep）。执行包装后的哈希：

- libbusybox.so: 6bc14261cc458c083125527a38c8846d712cd8a0d366619739a1b4cf50d384cf
- libripgrep.so: cf99b6584624df21b0620a358ba11b2771292163527df5e8be3f7ba5b65afc82
- libpcre2.so: 7c58f40adf3990de07be601f24ff65347de9e123c35064f589d2c0ab9512dad3
- liblinux_exec.so: 3c951c80effddb99952d182685ba1d563d2a80d47a8f6623ad072bf45f9fae11

BusyBox 未改 UID 或系统限制。原版 libbb/appletlib.c 即使 UID/GID 不变也调用 setgid/setuid；这些调用在 Android zygote App seccomp 黑名单中，造成真实 App 中的 SIGSYS / 159，单纯 adb run-as 执行不能复现同样过滤条件。参考 [AOSP app seccomp 黑名单](https://android.googlesource.com/platform/bionic/+/refs/tags/android-platform-15.0.0_r9/libc/SECCOMP_BLOCKLIST_APP.TXT)。

复现：从固定 APK 取 `usr/bin/rg`、`usr/lib/libpcre2-8.so.0.14.0`，保存为 ripgrep.elf / pcre2.elf。BusyBox 对应源码归档包含 phone-android.config、phone-patch-order.txt、phone-build-busybox.sh；在固定 ARM64 Alpine image `alpine@sha256:5291449c3df73caf6ed85e649dec1b9e818b39a5d8c871e97afc13e9cd5e8fa8` 里运行该脚本（源码目录、输出目录两个参数）。GCC14.2.0-r6、musl-dev1.2.5-r12、linux-headers6.14.2-r0、源码时间固定 2026-10-06 16:12:42 UTC。未包装 busybox-android.elf SHA-256：75bf26f5b6360595539294c4cf6365512d21ceb97f3f8cc9652a1c9460d79ded；输出放在 inputs/busybox-android/busybox-android.elf。

完整跨容器逐字节重建另测；本次实际源码构建与对应输入 / 配置已保存，不将可复现构建说明冒称另一次重建验收。

```powershell
python tools/pack-linux-userland.py --inputs <ASCII component directory> --output app/src/main/jniLibs/arm64-v8a
./tools/build-linux-launcher.ps1 -Ndk D:\Android\Sdk\ndk\26.1.10909125
./tools/build-windows.ps1
node --test tools/test-phone-policy.mjs
```

launcher 源码 `app/src/main/cpp/linux_exec.c`，NDK 26.1.10909125 / API26 / PIE / 16 KB 段对齐。第三方 ELF 原版段对齐不另改，本轮仍需要真机验证 Android 实际加载，不能从编译成功推断所有 ROM / 16 KB 页设备兼容。

BusyBox GPLv2 全文及完整上游 1.37.0 源码 tar + Alpine 对应构建 / 配置 / 补丁及本版 Android 构建配置（83 个文件）随 APK / 源码包位于 assets/licenses/busybox-1.37.0-r20-source.zip，SHA-256 23ae591c0c76a1ca04bf1cc3d623d8b6f6cb824f0760020d0ccf9505bcb7b450。Alpine 构建提交 2e97d754a30d558f15524b8e422303c8a96832df；包含库名改名脚本，本版 BusyBox 确实从该对应源码编译；OpenCode / Bun ELF 不变。ripgrep MIT / Unlicense、PCRE2 许可证一并打包。

对应第三方源码：

- https://busybox.net/downloads/busybox-1.37.0.tar.bz2
- https://github.com/alpinelinux/aports/tree/2e97d754a30d558f15524b8e422303c8a96832df/main/busybox
- https://github.com/BurntSushi/ripgrep/tree/14.1.1
- https://github.com/PCRE2Project/pcre2/tree/pcre2-10.46

## 验收

`LinuxUserlandDeviceTest` 包含真实版本 / UID 检查、实际 rg 搜索和 timeout。2026-10-07 已重新连接，逐项真实 zygote App UID 验收记录见 TEST_REPORT.md；包括非 run-as 的真实 loader / command、PID 组终止及竖屏检查。不得把 JVM 存储测试或桌面同版本测试当作 Android Linux 命令成功的证据。
