# Pocket Agent 1.0

[简体中文](README.md) | **English**

Pocket Agent is a portrait-oriented Android app for AI conversations and phone tasks. It uses a bundled OpenCode 2.2.6 runtime. Its Android application ID is independent of the earlier OpenCode Phone app, so installing it does not overwrite or automatically import the old app's data.

> **Bring your own DeepSeek API key.** This edition connects its model features to the official DeepSeek API, which is billed according to the provider's terms. Chat, tool loops, titles, vision and context compaction can incur charges. See the [official DeepSeek pricing page](https://api-docs.deepseek.com/quick_start/pricing/) for current prices and billing details.

## Version 1.0 scope

- Application ID: `io.github.iamsbbushi.pocketagent`; version name `1.0`, version code `1`; ARM64 (`arm64-v8a`) only.
- The model picker offers `deepseek/deepseek-flash` and `deepseek/deepseek-v4-pro`. In this app Flash is used for image input; Pro is configured as a text model. Consult DeepSeek's documentation for current model capabilities.
- The chat, OCR and manual compaction entry points check the chosen model and API key. The native OpenCode provider policy denies other model providers, OpenCode's free tier and its hosted web search. The app does not refresh or offer a free-model catalog.
- The previous externally accessible OpenAI-compatible local API/reverse-proxy service and the local DeepSeek key-forwarding bridge have been removed. The embedded engine and phone tools still communicate internally over loopback, protected by per-run passwords or tokens.
- An optional model-specific SOCKS route is a **forward proxy** used for outbound connections, not a reverse-proxy service. When disabled, the system network and VPN rules apply. Search and downloads may access sites other than DeepSeek.
- Work mode, imported skills, shell commands and phone-control tools are general-purpose capabilities. The model allowlist protects the app's ordinary model entry points and native provider selection; it is **not** a network sandbox against arbitrary code, rooted processes, malicious plugins or other apps on the phone.

## Features

- Streaming conversations, local history, message editing and resend, AI-generated titles, context usage and manual compaction.
- Long-term memory and importable skills, with bundled REA / Android reverse-analysis and model security-testing skills. The former bundled model-jailbreak skill is not included in this edition.
- Optional Android phone control through Accessibility, Shizuku or an available root backend, with an optional cross-app overlay while control is active.
- A workspace, local Linux userland tools, Android Java project builds, AAR / JNI packaging and the existing CameraX / TensorFlow Lite dependency packs. Compatibility depends on the device, ABI and project.
- Optional DeepSeek Flash image recognition, web search, file downloading and workspace code search.

## Getting started

1. Install an APK from a source you trust. This app uses a new application ID; old conversations are not automatically migrated.
2. Open **DeepSeek API settings**, enter your own API key and review the provider's pricing before sending a message.
3. Enable and authorize a phone-control backend only if needed. The overlay permission is separate and optional.
4. Enable OCR, network access, memory or skills as required and review the files and actions you provide to the agent.

Following the earlier product choice, the API key is stored in plaintext in app-private SharedPreferences and can be viewed in settings. It is not written into the project model configuration and is excluded from Android cloud backup and device-transfer backup. Rooted devices, debug builds and sufficiently privileged code may still read it; revoke a leaked key with DeepSeek.

## Building

Requirements: Android Studio / Android SDK 36, JDK 17 or later, Python 3 and Node.js. The approximately 242 MiB native engine is not committed to ordinary Git history. Restore the pinned engine before building:

```bash
python tools/fetch-paid-engine.py
```

The script retrieves the pinned official npm package and validates the package integrity and the original and adapted engine SHA-256 hashes. Alternatively, use a previously downloaded official ARM64 musl archive:

```bash
python tools/fetch-paid-engine.py --archive /path/to/cli-linux-arm64-musl-2.2.6.tgz
```

Set `sdk.dir` in your local `local.properties`, then run:

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
node --test tools/test-native-stream.mjs tools/test-v2-stream.mjs tools/test-phone-policy.mjs
```

On Windows, use `gradlew.bat`. If Android's AIDL compiler has trouble with non-ASCII temporary paths, set `TEMP`, `TMP` and the Java temporary directory to an ASCII-only path before building. The debug APK is produced at `app/build/outputs/apk/debug/app-debug.apk`; its debug signature is for testing, not distribution. Third-party notices and licenses are in `app/src/main/assets/OPEN_SOURCE_NOTICES.txt` and `app/src/main/assets/licenses/`.

### Offline model integration test

This test needs a local OpenCode 2.2.6 executable. It uses a loopback mock server and a synthetic key, and makes no real DeepSeek request:

```bash
python tools/test-paid-provider.py --opencode /path/to/opencode-2.2.6
```

It checks both DeepSeek model IDs, the `safety_check.high` request field, streaming and content-filter events, rejection of another provider, and a simulated phone-tool round trip. It does not replace a real ARM64 device or paid-API acceptance test.

## Data, billing and distribution

Requests set DeepSeek's `safety_check` level to `high`. On a filter event the app clears the displayed answer and reasoning and does not reuse that native session for a subsequent turn. Text may already have been displayed before a streaming refusal arrives; the retired native session can remain in the local database until its conversation is deleted. DeepSeek states that this is basic risk control and does not replace the service operator's own obligations: [model content safety](https://api-docs.deepseek.com/guides/safety/).

The project's own license is in [LICENSE](LICENSE). OpenCode and other third-party components have separate licenses and notices. Before public distribution or operation as a public service, review component redistribution rights, DeepSeek's terms and applicable content-review, AI-labeling and regulatory requirements. No technical measure guarantees the absence of all legal risk.

## Test status

The repository contains JVM and Node tests plus an offline mock-provider integration test. Real-device installation, real DeepSeek requests, individual phone-control backends and distribution compliance require their own acceptance checks.
