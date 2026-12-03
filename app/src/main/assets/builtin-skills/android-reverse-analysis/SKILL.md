---
name: android-reverse-analysis
description: "分析自己有权研究的 Android APK、AAR、DEX、JNI so 和本地协议；需要定位实现、复现兼容问题或整理逆向证据时使用。"
---

# Android 逆向分析经验包

## 何时读取

用户提供自己有权研究的 Android 包、原生库或协议，要求解释调用链、排查兼容性、验证 AAR/JNI/模型路由时读取。没有样本文件时先询问路径，不假装已经反编译。

## 工作流程

1. 记录样本来源、版本、SHA-256、ABI 和所需运行环境；保留原始文件，以副本做实验。
2. 静态分析先列 APK/AAR/ZIP 条目、AndroidManifest、classes*.dex、资源、`lib/<abi>/*.so` 和依赖；用当前可用的 `unzip`、`read`、`rg`、`strings` 或其他工具。只有实际存在时才用 jadx/apktool/反汇编器，不臆造输出。
3. 沿入口 Activity/Service、Intent、IPC/MCP、HTTP 客户端、认证状态和 JNI 调用逐层画调用链。每个结论附文件、类/方法、偏移或日志行。
4. 动态实验只改变一个因素：端点、请求头、模型 ID、网络代理或 ABI。分别记录本地请求、服务器响应、客户端异常和设备日志，区分“请求已发出”“服务器已接受”“任务完成”。
5. 对 Android 依赖打包，检查 Manifest/资源合并、DEX 类加载、ABI 匹配、`System.loadLibrary`、JNI 符号和实际方法调用。编译成功不等于运行成功。
6. 输出可复现命令、差异、证据和不确定项。不要把远端账户 ID 推断成能通过清理本地缓存重置。

## 输出格式

样本摘要 → 调用链 → 静态证据 → 动态证据 → 根因/置信度 → 最小修改与回归测试。
