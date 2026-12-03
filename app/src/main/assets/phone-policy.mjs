import path from "node:path"
import fs from "node:fs"

function checkedPath(root, candidate) {
  const base = fs.realpathSync(root)
  const full = path.resolve(base, candidate || ".")
  if (full !== base && !full.startsWith(base + path.sep)) throw new Error("Path is outside the local workspace")
  const relative = path.relative(base, full)
  if (relative.split(path.sep).includes(".opencode") || ["AGENTS.md", "opencode.jsonc"].includes(relative))
    throw new Error("App-owned runtime configuration is read-only to tools")
  // Check the nearest existing ancestor, including symlinks to absent targets.
  for (let current = full; current !== base; current = path.dirname(current)) {
    if (fs.existsSync(current) || fs.lstatSync(current, { throwIfNoEntry: false })) {
      const real = fs.realpathSync(current)
      if (real !== base && !real.startsWith(base + path.sep)) throw new Error("Workspace symlink escapes the project")
    }
  }
}

export function authorize(tool, args, options) {
  if (tool === "network_download") {
    if (!options.workspace) throw new Error("File downloads require Work mode")
    if (!options.search) throw new Error("Online search/download is disabled")
    if (!args.filePath) throw new Error("A relative workspace filePath is required")
    if (path.isAbsolute(args.filePath) || args.filePath.split(/[\\/]/).includes(".git")) throw new Error("Download path must stay in workspace data")
    checkedPath(options.project, args.filePath)
    return
  }
  if (tool.startsWith("android_")) {
    if (tool === "android_reverse_status") return
    if (["android_jadx","android_baksmali","android_smali","android_apktool_decode","android_apktool_build"].includes(tool)) {
      if (!options.workspace) throw new Error("Local reverse engineering requires Work mode")
      for (const key of ["input","output"]) {
        if (!args[key] || path.isAbsolute(args[key])) throw new Error("Relative workspace input and output paths required")
        checkedPath(options.project,args[key])
      }
      return
    }
    if (!["android_status", "android_create_project", "android_inspect_project", "android_build", "android_install_dependencies"].includes(tool)) throw new Error("Unknown Android development tool")
    if (["android_create_project", "android_build", "android_install_dependencies"].includes(tool) && !options.workspace) throw new Error("Android project mutation requires Work mode")
    if (tool !== "android_status") { if (!args.project) throw new Error("A workspace project path is required"); checkedPath(options.project,args.project) }
    return
  }
  if (tool.startsWith("phone_")) {
    if (tool === "phone_ocr_screen" && !options.ocr) throw new Error("Vision OCR is disabled")
    if (!options.phone && !options.workspace) throw new Error("Phone tools require Phone Use or Work mode")
    return
  }
  if (tool === "vision_ocr_image") {
    if (!options.ocr) throw new Error("Vision OCR is disabled")
    if (!args.filePath) throw new Error("A local workspace image filePath is required")
    checkedPath(options.project,args.filePath)
    return
  }
  if (tool.startsWith("memory_")) {
    if (!options.memory) throw new Error("Long-term memory is disabled")
    return
  }
  if (tool.startsWith("skills_") || tool === "skill") {
    if (!options.skills) throw new Error("Skills are disabled for this turn")
    if (tool === "skill" && !(options.skillNames || []).includes(args.name)) throw new Error("Skill is not enabled in the local catalog")
    return
  }
  if (["websearch", "webfetch"].includes(tool)) {
    if (!options.search) throw new Error("Online search is disabled")
    if (tool === "webfetch" && !/^https?:\/\//i.test(args.url || "")) throw new Error("Webfetch requires an HTTP(S) URL")
    return
  }
  if (["read", "grep", "glob"].includes(tool)) {
    checkedPath(options.project, args.filePath || args.path || ".")
    return
  }
  if (tool === "todowrite") return
  if (["edit", "write", "apply_patch", "bash"].includes(tool)) {
    if (!options.workspace) throw new Error("Switch to Work (all-in-one) mode to modify files or run Linux commands")
    if (tool === "bash") { checkedPath(options.project, args.workdir || "."); return }
    if (tool === "apply_patch") {
      const matches = [...String(args.patchText || "").matchAll(/^\*\*\* (?:Add File|Update File|Delete File|Move to): (.+)$/gm)]
      if (!matches.length) throw new Error("Patch has no recognized file paths")
      for (const match of matches) checkedPath(options.project, match[1])
      return
    }
    if (!args.filePath) throw new Error("A workspace filePath is required")
    checkedPath(options.project, args.filePath)
    return
  }
  throw new Error("Tool is not enabled in OpenCode Phone: " + tool)
}

export const PhoneGuard = async () => ({
  "tool.execute.before": async (input, output) => authorize(input.tool, output.args || {}, {
    phone: process.env.PHONE_USE_ENABLED === "1",
    ocr: process.env.PHONE_OCR_ENABLED === "1",
    workspace: process.env.PHONE_WORKSPACE_ENABLED === "1",
    search: process.env.PHONE_SEARCH_ENABLED === "1",
    memory: process.env.PHONE_MEMORY_ENABLED === "1",
    skills: process.env.PHONE_SKILLS_ENABLED === "1",
    skillNames: JSON.parse(process.env.PHONE_SKILL_NAMES || "[]"),
    project: process.env.PHONE_WORKSPACE_DIR,
  }),
})
