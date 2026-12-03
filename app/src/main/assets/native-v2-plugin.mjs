// V2 native plugin contract: Plugin.define is an identity helper; no new runtime dependency.
// The retained V1 package is used only by existing tools for its pinned Zod schema helper.
import { authorize } from './phone-policy.mjs'
import { createV2StreamAdapter } from './native-stream-events.mjs'

export const nativeToolName = name => ({ shell: 'bash', patch: 'apply_patch', todo: 'todowrite' }[name] || name)
const readOnly = new Set(['read','grep','glob'])
const editing = new Set(['shell','bash','edit','write','patch','apply_patch'])

export function guardCompactionTool(env) {
  if (env.PHONE_COMPACTION_ONLY === '1') throw new Error('Tool execution disabled during context compaction')
}

export function toolEnabled(name, options) {
  if (name.startsWith('caller_')) return false // The former local API relay is not part of this app.
  if (name.startsWith('phone_')) return options.phone || options.workspace
  if (name.startsWith('memory_')) return options.memory
  if (name.startsWith('skills_') || name === 'skill') return options.skills
  if (name.startsWith('vision_')) return options.ocr
  if (name.startsWith('android_')) return options.workspace || ['android_status','android_reverse_status','android_inspect_project'].includes(name)
  if (name === 'network_download') return options.workspace && options.search
  if (name === 'websearch' || name === 'webfetch') return options.search
  if (readOnly.has(name) || name === 'todo' || name === 'todowrite') return true
  return editing.has(name) && options.workspace
}

export async function registerLegacyTools(ctx, groups, options, schemas) {
  const { z } = schemas || await import('zod')
  const definitions = []
  for (const [prefix, exports] of groups) {
    for (const [key, spec] of Object.entries(exports)) {
      if (!spec || typeof spec.execute !== 'function' || !spec.args) continue
      const name = `${prefix}_${key}`
      if (!toolEnabled(name, options)) continue
      const schema = z.object(spec.args)
      definitions.push({
        name, description: spec.description, input: z.toJSONSchema(schema, { io: 'input' }),
        options: { codemode: false },
        async execute(input, context) {
          const args = schema.parse(input)
          return { content: await spec.execute(args, { ...context, abort: context.signal }) }
        },
      })
    }
  }
  await ctx.tool.transform(editor => {
    // Do not advertise desktop-only/subagent/codemode tools that our executor cannot authorize.
    for (const item of editor.list()) if (!toolEnabled(item.name, options)) editor.remove(item.id)
    for (const item of definitions) editor.add(item)
  })
  return definitions.map(item => item.name)
}

export default {
  id: 'phone.runtime-v2',
  async setup(ctx) {
    const env = process.env
    const options = {
      phone: env.PHONE_USE_ENABLED === '1',
      workspace: env.PHONE_WORKSPACE_ENABLED === '1', ocr: env.PHONE_OCR_ENABLED === '1',
      search: env.PHONE_SEARCH_ENABLED === '1', memory: env.PHONE_MEMORY_ENABLED === '1',
      skills: env.PHONE_SKILLS_ENABLED === '1', skillNames: JSON.parse(env.PHONE_SKILL_NAMES || '[]'),
      project: env.PHONE_WORKSPACE_DIR,
    }
    const modules = ['phone','memory','skills','vision','android','network']
    const groups = await Promise.all(modules.map(async name => [name, await import(new URL(`./tools/${name}.ts`, import.meta.url))]))
    await registerLegacyTools(ctx, groups, options)
    const skillNames = new Map()
    await ctx.skill.transform(editor => {
      skillNames.clear()
      for (const skill of editor.list()) {
        if (!options.skills || !options.skillNames.includes(skill.name)) editor.remove(skill.id)
        else skillNames.set(skill.id, skill.name)
      }
    })
    await ctx.tool.hook('execute.before', event => {
      // A user-requested context summary must not execute phone, file or shell tools.
      guardCompactionTool(env)
      const args = event.tool === 'skill' ? { ...event.input, name: skillNames.get(event.input?.id) } : event.input
      authorize(nativeToolName(event.tool), args || {}, options)
    })
    const stream = createV2StreamAdapter(env.PHONE_STREAM_TOKEN)
    await ctx.session.hook('prompt', event => stream.session(event.sessionID))
    // Observe status only; never rewrite identity/authentication/headers/body/TLS.
    await ctx.session.hook('http.request', event => {
      if (event.kind === 'primary') stream.request(event.sessionID, 'request_sending')
    })
    await ctx.session.hook('http.response', event => {
      if (event.kind === 'primary') stream.request(event.sessionID,
        event.response.ok ? 'response_headers' : 'request_error', event.response.status)
    })
    const controller = new AbortController()
    // Establish the subscription before setup returns; no lost first delta or polling timer.
    const iterator = ctx.event.subscribe({ signal: controller.signal })[Symbol.asyncIterator]()
    const first = iterator.next()
    void (async () => {
      let item = await first
      while (!item.done && !controller.signal.aborted) { stream.event(item.value); item = await iterator.next() }
    })().catch(error => {
      if (!controller.signal.aborted) stream.error('OpenCode V2 event stream disconnected: ' + String(error))
    })
    return () => { controller.abort(); void iterator.return?.() }
  },
}
