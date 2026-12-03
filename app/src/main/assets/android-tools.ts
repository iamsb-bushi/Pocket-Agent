import { tool } from "@opencode-ai/plugin"
const endpoint = process.env.PHONE_USE_URL!
const token = process.env.PHONE_USE_TOKEN!
async function call(action: string, args: unknown) {
  const response = await fetch(endpoint, {
    method: "POST", headers: { "content-type": "application/json", "x-phone-use-token": token },
    body: JSON.stringify({ action, args }), signal: AbortSignal.timeout((action === "android_build" || ["android_jadx","android_baksmali","android_smali","android_apktool_decode","android_apktool_build"].includes(action)) ? 195000 : 30000),
  })
  const result = await response.json()
  if (!response.ok || result.ok === false) throw new Error(JSON.stringify(result))
  return JSON.stringify(result)
}
export const status = tool({ description: "Inspect the bundled offline Android native Java APK build tools and their actual limitations. No Termux or PC.", args: {}, async execute(args) { return call("android_status", args) } })
export const create_project = tool({
  description: "Create a native Android Java 8 / framework View project in the local workspace without overwriting an existing directory. Work mode only.",
  args: { project: tool.schema.string().max(240), package_name: tool.schema.string().max(160), app_name: tool.schema.string().max(80) },
  async execute(args) { return call("android_create_project", args) },
})
export const inspect_project = tool({ description: "Read a local OpenCode Android Java project's SDK, source count and build compatibility.", args: { project: tool.schema.string().max(240) }, async execute(args) { return call("android_inspect_project", args) } })
export const build = tool({
  description: "Actually compile Java and Android XML plus local app/libs/*.aar and *.jar, merge library manifests/resources, package JNI .so from AAR jni/<ABI> or app/src/main/jniLibs/<ABI>, align and sign a native APK on this phone. Reports selected ABI, real dependency/native SHA256 and timings. Work only. No Gradle execution, Kotlin source, Compose or C/C++ compilation. Use install_dependencies for offline CameraX/TFLite transitive libraries.",
  args: { project: tool.schema.string().max(240) }, async execute(args) { return call("android_build", args) },
})
export const install_dependencies = tool({
  description: "Install pinned OFFLINE transitive AAR/JAR inputs for CameraX 1.3.4 (core/camera2/lifecycle/view/video) or TensorFlow Lite 2.16.1 CPU Interpreter. No network or Gradle. Reuses identical files, fails on conflicts. Work only. Third-party AARs still require their own full dependency closure.",
  args: { project: tool.schema.string().max(240), preset: tool.schema.enum(["camerax", "tensorflow-lite"]) },
  async execute(args) { return call("android_install_dependencies", args) },
})

export const reverse_status = tool({ description: "List the real bundled local JADX, smali/baksmali and Apktool engines, versions and limits. No Termux, PC or REA MCP required.", args: {}, async execute(args) { return call("android_reverse_status",args) } })
const reversePaths = { input: tool.schema.string().min(1).max(240), output: tool.schema.string().min(1).max(240) }
export const jadx = tool({ description: "Run embedded JADX on a workspace APK or DEX, emit Java-like sources in a NEW output directory. Resources use apktool_decode. Reports decompilation_errors and partial output honestly; output is not guaranteed recompilable. Work only; 128 MiB input, 180s, no overwrite.", args: reversePaths, async execute(args) { return call("android_jadx",args) } })
export const baksmali = tool({ description: "Disassemble all DEX entries from a local workspace APK/DEX into smali directories. Work only; new output directory required; no overwrite.", args: reversePaths, async execute(args) { return call("android_baksmali",args) } })
export const smali = tool({ description: "Assemble a workspace directory of .smali files into a NEW .dex file, with the real embedded smali engine. Work only; no overwrite.", args: reversePaths, async execute(args) { return call("android_smali",args) } })
export const apktool_decode = tool({ description: "Actually run embedded Apktool to decode a workspace APK into editable manifest/resources/smali in a NEW directory. Local offline engine, no Termux. Work only; no overwrite. OEM/framework-specific APKs may need custom frameworks not included.", args: reversePaths, async execute(args) { return call("android_apktool_decode",args) } })
export const apktool_build = tool({ description: "Rebuild an Apktool-decoded workspace directory into a NEW UNSIGNED APK using embedded ARM64 aapt2, publicized Android SDK34 framework and smali. Apps requiring newer/OEM framework IDs may fail; custom frameworks are not yet exposed. Works on a private copy so original decoded input stays unchanged. Work only; no automatic installation/signing; no overwrite.", args: reversePaths, async execute(args) { return call("android_apktool_build",args) } })
