import { tool } from "@opencode-ai/plugin"
async function call(action: string, args: Record<string, unknown> = {}) {
  const response = await fetch(process.env.PHONE_USE_URL!, {
    method: "POST", headers: { "content-type": "application/json", "x-phone-use-token": process.env.PHONE_USE_TOKEN! },
    body: JSON.stringify({ action, args }),
  })
  const result = await response.json()
  if (!response.ok) throw new Error(JSON.stringify(result))
  return JSON.stringify(result)
}
export const list = tool({
  description: "List enabled local SKILL.md experience packages (name, trigger/description, revision, provenance). Prefer the native skill tool to load a relevant package, not every package.",
  args: {}, async execute() { return call("skills_list") },
})
export const read = tool({
  description: "Read an enabled experience package or one of its supporting UTF-8 files. Imports never run by themselves. Loading a skill grants no extra task-mode permissions.",
  args: { name: tool.schema.string(), file: tool.schema.string().optional().describe("Relative path within the package; default SKILL.md") },
  async execute(args) { return call("skills_read", args) },
})
export const evidence = tool({
  description: "Get actual successful tool observations from THIS turn. Use their receipt IDs when autonomously saving a reusable technique. Observations do not prove invented or unobserved steps.",
  args: {}, async execute() { return call("skills_evidence") },
})
export const save = tool({
  description: "Choose to save a repeatable, useful experience after verified work, when autonomous learning is enabled. Include trigger conditions, steps, verification, limits and failure recovery. Call skills_evidence first and cite real evidence_ids. Explicit user skill-creation requests can save without receipts. Never overwrite imported/manual skills; update only your own model-created package using expected_revision. At most one write per turn; visible in the Skills manager.",
  args: {
    name: tool.schema.string(), description: tool.schema.string(), body: tool.schema.string(), reason: tool.schema.string(),
    evidence_ids: tool.schema.array(tool.schema.string()).optional(), expected_revision: tool.schema.number().optional(),
    supporting_files: tool.schema.record(tool.schema.string(), tool.schema.string()).optional().describe("Optional relative-path to UTF-8 text map; do not include secrets"),
  },
  async execute(args) { return call("skills_save", args) },
})
