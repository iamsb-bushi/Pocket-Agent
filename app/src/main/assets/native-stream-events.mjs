// Native plugin Bus events, not a timer/typing animation or a replacement provider.
// Observe real HTTP response headers only; never read/copy bodies, headers or keys.
export function observeModelFetch(fetchImpl, emit, session) {
  return Object.assign(async function(input, init) {
    let modelRequest = false
    try {
      const u = new URL(typeof input === 'string' || input instanceof URL ? input : input.url)
      modelRequest = u.protocol === 'https:' && u.hostname === 'api.deepseek.com'
        && (u.port === '' || u.port === '443')
        && /^\/(v1\/)?(chat\/completions|responses)$/.test(u.pathname)
    } catch {}
    const id = session()
    const notify = (phase, status) => { try { emit(id, phase, status) } catch {} }
    if (modelRequest && id) notify('request_sending')
    try {
      const response = await fetchImpl(input, init)
      if (modelRequest && id) notify(response.ok ? 'response_headers' : 'request_error', response.status)
      return response
    } catch (error) {
      if (modelRequest && id) notify('request_error')
      throw error
    }
  }, fetchImpl)
}
export function createStreamHooks() {
  const token = process.env.PHONE_STREAM_TOKEN
  let sessionID = ""
  if (token && !globalThis.__phoneFetchObserved) {
    globalThis.__phoneFetchObserved = true
    globalThis.fetch = observeModelFetch(globalThis.fetch, (id, phase, status) => {
      process.stdout.write(JSON.stringify({ type: "phone_stream_event", token, sessionID: id,
        event: { type: "phone.request", properties: { sessionID: id, phase, status } } }) + "\n")
    }, () => sessionID)
  }
  return {
    "chat.message": async (input) => { sessionID = input.sessionID || "" },
    event: async ({ event }) => {
      if (!token || !sessionID) return
      const p = event.properties || {}
      const id = p.sessionID || p.part?.sessionID || p.info?.sessionID || (event.type === "session.updated" ? p.info?.id : undefined)
      if (id !== sessionID) return
      if (!["message.updated", "message.part.updated", "message.part.delta", "session.error", "session.updated", "session.status"].includes(event.type)) return
      process.stdout.write(JSON.stringify({ type: "phone_stream_event", token, sessionID, event }) + "\n")
    },
  }
}
export const NativeStreamPlugin = async () => createStreamHooks()

// Normalize the fixed V2 public event contract to the already-tested Android stream parser.
export function createV2StreamAdapter(token, write = line => process.stdout.write(line)) {
  let sessionID = ''
  const parts = new Map(), tools = new Map()
  const emit = (type, properties) => {
    if (token && sessionID) write(JSON.stringify({ type: 'phone_stream_event', token, sessionID,
      event: { type, properties } }) + '\n')
  }
  const role = id => emit('message.updated', { info: { id, role: 'assistant' } })
  return {
    session(id) { sessionID = id || ''; parts.clear(); tools.clear() },
    request(id, phase, status) { if (id === sessionID) emit('phone.request', { sessionID, phase, status }) },
    error(message) { emit('session.error', { sessionID, error: { message } }) },
    event(event) {
      const d = event.data || {}, type = event.type || ''
      if (!sessionID || d.sessionID !== sessionID) return
      if (type === 'session.renamed') emit('session.updated', { info: { id: sessionID, title: d.title } })
      if (type === 'session.retry.scheduled') emit('session.status', { status: { type: 'retry', attempt: d.attempt } })
      if (type === 'session.step.failed') emit('session.error', { error: d.error })
      const match = /^session\.(text|reasoning)\.(started|delta|ended)$/.exec(type)
      if (match) {
        const [,kind,phase] = match, messageID = d.assistantMessageID
        if (!messageID) return
        role(messageID)
        const key = `${messageID}:${kind}:${d.ordinal}`, known = parts.get(key)
        const id = known || `prt_${String(event.id || '').replace(/^evt_/, '')}`
        if (phase === 'started' || !known) {
          parts.set(key, id)
          emit('message.part.updated', { part: { id, type: kind, sessionID, messageID, text: '' } })
        }
        if (phase === 'delta') emit('message.part.delta', { sessionID, messageID, partID: id, field: 'text', delta: d.delta })
        if (phase === 'ended') emit('message.part.updated', { part: { id, type: kind, sessionID, messageID, text: d.text, time: { end: event.created || 1 } } })
        return
      }
      if (!type.startsWith('session.tool.')) return
      const messageID = d.assistantMessageID
      if (!messageID || !d.id) return
      role(messageID)
      const key = `${messageID}:${d.id}`, old = tools.get(key)
      const part = old || { id: d.id, sessionID, messageID, type: 'tool', tool: d.name || 'tool', state: { status: 'pending', input: {} } }
      if (d.name) part.tool = d.name
      if (type === 'session.tool.called') part.state = { status: 'running', input: d.input || {} }
      else if (type === 'session.tool.success' || type === 'session.tool.failed') {
        part.state = { status: type.endsWith('success') ? 'completed' : 'error', input: part.state.input,
          output: (d.content || []).filter(c => c.type === 'text').map(c => c.text).join('\n'), error: d.error?.message || '' }
      } else if (type !== 'session.tool.input.started') return
      tools.set(key, part)
      emit('message.part.updated', { part })
    },
  }
}
