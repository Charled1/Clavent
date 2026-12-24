// Orion report 2026-12-05 B1: a subagent in a loop could not be stopped by the model or the user; the only way out
// was closing the conversation. dsh's interrupt_agent stops one agent and leaves the agents it started running.
//   - subagent_stop({ agent: name | "all" }): interrupts the named agent and everything it started, or every running
//     agent under the caller, deepest first (a parent stopped first would leave its children orphaned and working);
//     each interrupted agent's partial work reaches its parent as its final message;
//   - a root turn that ends `aborted` (the user pressed stop) interrupts every running subagent of the conversation;
//   - `android/subagent/stop { sessionId, agent? }` lets the app do the same (agent: one subagent id and what it started);
//   - `android/subagent/list { sessionId }` gives the app one row per subagent for its cards (Gece tasarımı C);
//   - (inline report 2026-12-10, item 6) a subagent repeating the same interim message trips subagent-loop.js once
//     per turn: a notice is injected into its root agent telling it to subagent_stop that agent (never auto-stopped);
//   - (Stitch 33) the list rows also carry the tree shape (parentId), the raw activity and the lifecycle stats this
//     plugin observes on the session-event stream (started/finished, tool calls, current tool, final text), plus
//     per-session tokens/cost when the caller meters them (index.js passes sessionUsage); fields the engine does
//     not report stay absent, never invented;
//   - launching a subagent (subagent / subagent_fork) is refused past the session's tree caps (depth / parallel,
//     Settings › Agent limits via repeat-guard.js subagentCaps; index.js passes capsOf).

import { randomUUID } from 'node:crypto'
import { SubagentLoopGuard, interimTextOf, loopNotice } from './subagent-loop.js'

export const TOOL = 'subagent_stop'
export const ALL = 'all'

/** The model tools that start a subagent; the tree caps gate these (tools/pre-execute below). */
export const LAUNCH_TOOLS = Object.freeze(['subagent', 'subagent_fork'])

/** Tree caps when the session sent none (mirrors repeat-guard.js SUBAGENT_MAX_DEPTH / _PARALLEL). */
export const DEFAULT_CAPS = Object.freeze({ maxDepth: 3, maxParallel: 4 })

/** A launch refusal past the caps, or undefined while the new subagent fits (depth = its depth below the root). */
export function capRefusal({ depth, running, maxDepth, maxParallel }) {
  if (depth > maxDepth) {
    return `"subagent" was not run: it would nest at depth ${depth}, past this session's subagent depth cap ` +
      `(${maxDepth}). Do the work here, or in a shallower subagent.`
  }
  if (running >= maxParallel) {
    return `"subagent" was not run: ${running} subagents are already running (parallel cap ${maxParallel}). ` +
      'Wait for one to finish, or do the work here.'
  }
  return undefined
}

/** Depth of an agent below its root (the root itself is 0), walking parentSession through the agent list. */
export function agentDepth(agent, known) {
  let depth = 0
  let current = agent
  const seen = new Set()
  while (current?.session?.header?.parentSession !== undefined && !seen.has(String(current.session.id))) {
    seen.add(String(current.session.id))
    depth += 1
    const parentId = String(current.session.header.parentSession)
    const parent = (known ?? []).find(a => String(a?.session?.id) === parentId)
    if (parent === undefined) break
    current = parent
  }
  return depth
}

/** The text blocks of an assistant/message event (the shape the app's DshEventMapper reads). */
function messageText(event) {
  const content = event?.data?.message?.content
  if (typeof content === 'string') return content
  if (!Array.isArray(content)) return ''
  return content.filter(c => c?.type === 'text' && typeof c.text === 'string').map(c => c.text).join('\n').trim()
}

const finiteNum = (...values) => values.find(v => typeof v === 'number' && Number.isFinite(v))
const textOf = (...values) => values.find(v => typeof v === 'string' && v !== '')

/**
 * Running descendants of `targetId` (from `listDescendants(rootId)` rows), deepest first; with `includeTarget` the
 * target itself comes last when it runs. `rootId` is the tree root: every row descends from it.
 */
export function stopPlan(entries, targetId, rootId, { includeTarget = false } = {}) {
  const rows = (entries ?? []).filter(e => e?.kind === 'child')
  const parent = new Map(rows.map(e => [e.id, e.parentId]))
  const under = id => {
    if (targetId === rootId) return true
    const seen = new Set()
    for (let p = parent.get(id); p !== undefined && !seen.has(p); p = parent.get(p)) {
      if (p === targetId) return true
      seen.add(p)
    }
    return false
  }
  const picked = rows.filter(e => e.activity === 'running' && (under(e.id) || (includeTarget && e.id === targetId)))
  return picked
    .map((e, order) => ({ e, order }))
    .sort((x, y) => (y.e.depth ?? 0) - (x.e.depth ?? 0) || x.order - y.order)
    .map(x => x.e)
}

const nameOf = e => e.path ?? e.id

function interruptAll(subagents, plan, authority) {
  const stopped = []
  for (const e of plan) {
    try {
      subagents.interrupt(e.id, authority)
      stopped.push(nameOf(e))
    } catch {
      // already gone or not ours: nothing to stop
    }
  }
  return stopped
}

/** Interrupts every running subagent of the tree rooted at `rootId`; returns how many were asked to stop. */
export async function stopAllUnder(subagents, rootId, authority, signal) {
  const entries = await subagents.listDescendants(rootId, signal)
  return interruptAll(subagents, stopPlan(entries, rootId, rootId), authority).length
}

/** The model-facing tool, over `subagents()` (dsh `subagents` service). */
export function subagentStopDefinition(subagents) {
  return {
    name: TOOL,
    description: 'Stop a running subagent and every subagent it started, or pass "all" to stop every running subagent ' +
      'you started. Use it when a subagent loops, repeats itself or is no longer needed. Each stopped agent\'s ' +
      'partial work reaches you as its final message; a stopped local agent can be continued later with send_message.',
    parameters: {
      type: 'object',
      properties: {
        agent: { type: 'string', description: 'The agent\'s name (as list_agents shows it), or "all".' },
      },
      required: ['agent'],
      additionalProperties: false,
    },
    output: {
      schema: {},
      render: (_args, value) => Array.isArray(value?.content) ? value.content : [{ type: 'text', text: String(value ?? '') }],
    },
    async execute(args, exec) {
      const s = subagents()
      const caller = exec?.agent
      if (s === undefined || caller === undefined) return { content: [{ type: 'text', text: 'Subagents are not available here.' }] }
      const wanted = String(args?.agent ?? '').trim()
      const root = s.rootOf(caller)
      const entries = await s.listDescendants(root.id, exec.signal)
      const plan = wanted === '' || wanted.toLowerCase() === ALL
        ? stopPlan(entries, caller.id, root.id)
        : stopPlan(entries, await s.resolveName(caller, wanted, exec.signal), root.id, { includeTarget: true })
      const stopped = interruptAll(s, plan, { kind: 'ancestor', agent: caller })
      const text = stopped.length === 0
        ? 'No running subagent to stop.'
        : `Stopped ${stopped.length}: ${stopped.join(', ')}. Their partial work reaches you as their final messages; ` +
          'do not start them again for the same work unless something changed.'
      return { content: [{ type: 'text', text }] }
    },
  }
}

/** The agent of a session id, from the agent list (undefined outside a full engine, e.g. in tests). */
function agentBySessionId(listAgents, id) {
  try {
    return listAgents().find(a => String(a.session?.id) === String(id))
  } catch {
    return undefined
  }
}

/** The root agent above [session] (walking parentSession through the agent list); undefined if unreachable. */
function rootAgentOf(listAgents, session) {
  let current = session
  const seen = new Set()
  while (current?.header?.parentSession !== undefined && !seen.has(String(current.id))) {
    seen.add(String(current.id))
    const parent = agentBySessionId(listAgents, current.header.parentSession)
    if (parent === undefined) return undefined
    if (parent.session?.header?.parentSession === undefined) return parent
    current = parent.session
  }
  return agentBySessionId(listAgents, current?.id)
}

let defaultCreateMessage
async function defaultNoticeMessage(text) {
  defaultCreateMessage ??= import('@deepseek-ai/dsh-llm').then(m => m.createUserMessage).catch(() => null)
  const create = await defaultCreateMessage
  const input = { content: [{ type: 'text', text }], source: { kind: 'android-subagent-loop', form: 'notice', summary: 'subagent loop' } }
  return typeof create === 'function' ? create(input) : Object.freeze({ ...input, role: 'user', id: randomUUID() })
}

/**
 * Registers the tool, the stop-on-abort hook and the app method. `subagents()` returns dsh's `subagents` service
 * (undefined when the engine runs without subagents). `createMessage(text)` builds the root notice on a loop trip
 * (tests inject a fake; the default uses dsh-llm like continuation.js).
 */
export function setupSubagentStop(ctx, { subagents, tools = ctx.tools, log = () => {}, createMessage = defaultNoticeMessage, agents, capsOf, sessionUsage } = {}) {
  tools.register(subagentStopDefinition(subagents))
  const loops = new SubagentLoopGuard()
  // Per-child-session lifecycle stats observed on the event stream (Stitch 33 list rows): session id →
  // { startedAt, finishedAt, toolCount, currentTool, lastText }. Bounded; the oldest entry is forgotten past the cap.
  const activity = new Map()
  const observe = (session, event) => {
    const id = String(session.id)
    let stats = activity.get(id)
    if (stats === undefined) {
      stats = { startedAt: Date.now(), toolCount: 0 }
      activity.set(id, stats)
      if (activity.size > 256) activity.delete(activity.keys().next().value)
    }
    if (event?.type === 'tool/call') {
      stats.toolCount += 1
      if (typeof event.data?.name === 'string') stats.currentTool = event.data.name
    } else if (event?.type === 'tool/result') {
      stats.currentTool = undefined
    } else if (event?.type === 'assistant/message') {
      const text = messageText(event)
      if (text !== '') stats.lastText = text.slice(0, 500)
    } else if (event?.type === 'turn/end') {
      stats.finishedAt = Date.now()
      stats.currentTool = undefined
    }
  }
  const trackedOf = (entry, known) => {
    const agent = known.find(a =>
      String(a?.session?.id) === String(entry.id) || String(a?.id ?? '') === String(entry.id) ||
      (entry.path !== undefined && a?.path === entry.path))
    const keys = [entry.sessionId, entry.id, agent?.session?.id]
    for (const key of keys) {
      const stats = key === undefined ? undefined : activity.get(String(key))
      if (stats !== undefined) return { key: String(key), stats }
    }
    return { key: agent?.session?.id === undefined ? undefined : String(agent.session.id), stats: undefined }
  }
  const listAgents = () => {
    try {
      return (agents?.() ?? ctx.get?.('agents'))?.list?.() ?? []
    } catch {
      return []
    }
  }
  ctx.on('session/event', async (session, event) => {
    const isChild = session?.header?.parentSession !== undefined
    if (isChild) observe(session, event)
    if (event?.type === 'turn/end') {
      if (isChild) loops.forget(String(session.id))
      if (event.data?.reason !== 'aborted' || isChild) return
      const s = subagents()
      if (s === undefined) return
      try {
        const n = await stopAllUnder(s, String(session.id), { kind: 'user' })
        if (n > 0) log('info', `turn stopped by the user: interrupted ${n} subagent(s) of ${session.id}`)
      } catch (error) {
        log('warn', `cannot stop the subagents of ${session.id}: ${error?.message ?? error}`)
      }
      return
    }
    // Item 6: a child repeating the same interim message trips once per turn; the root agent is told to stop it.
    if (!isChild || event?.type !== 'assistant/message') return
    const trip = loops.observe(String(session.id), interimTextOf(event))
    if (trip === undefined) return
    const child = agentBySessionId(listAgents, session.id)
    const name = child?.name ?? child?.path ?? String(session.id)
    log('warn', `subagent ${name} repeated the same interim message ${trip.count} times; asking its root agent to stop it`)
    const root = rootAgentOf(listAgents, session)
    if (root?.inject === undefined) return
    try {
      root.inject(await createMessage(loopNotice({ agentName: name, count: trip.count })))
    } catch (error) {
      log('warn', `cannot inject the subagent-loop notice into ${String(root.session?.id)}: ${error?.message ?? error}`)
    }
  })
  ctx.on('sdk-extensions/resolve', method => {
    if (method === 'android/subagent/list') {
      // Gece tasarımı C: one card per subagent in the chat. Stitch 33: each row also carries the tree
      // shape and whatever lifecycle facts are real (entry fields, the stats observed above, the
      // caller's per-session metering); a fact nobody reported stays absent.
      return async (p, signal) => {
        const sessionId = p?.sessionId
        if (typeof sessionId !== 'string' || sessionId === '') throw new Error('android/subagent/list: sessionId is required')
        const s = subagents()
        if (s === undefined) return { agents: [] }
        const entries = await s.listDescendants(sessionId, signal)
        const known = listAgents()
        return {
          agents: (entries ?? []).filter(e => e?.kind === 'child').map(e => {
            const { key, stats } = trackedOf(e, known)
            const usage = sessionUsage?.(key) ?? sessionUsage?.(e.sessionId) ?? sessionUsage?.(e.id)
            const row = { id: e.id, name: nameOf(e), running: e.activity === 'running', depth: e.depth ?? 1 }
            if (e.parentId !== undefined) row.parentId = e.parentId
            if (e.activity !== undefined) row.activity = e.activity
            const startedAt = stats?.startedAt ?? finiteNum(e.startedAt)
            if (startedAt !== undefined) row.startedAt = startedAt
            const finishedAt = stats?.finishedAt ?? finiteNum(e.finishedAt)
            if (finishedAt !== undefined) row.finishedAt = finishedAt
            const toolCount = stats?.toolCount ?? finiteNum(e.toolCount, e.toolCalls)
            if (toolCount !== undefined) row.toolCount = toolCount
            const currentTool = stats?.currentTool ?? textOf(e.currentTool, e.lastTool)
            if (currentTool !== undefined) row.currentTool = currentTool
            const result = textOf(e.result, e.finalMessage) ?? (stats?.finishedAt === undefined ? undefined : stats.lastText)
            if (result !== undefined) row.result = result
            const tokens = usage?.tokens ?? finiteNum(e.tokens, e.totalTokens)
            if (tokens !== undefined) row.tokens = tokens
            const costCny = usage?.costCny ?? finiteNum(e.costCny, e.cost)
            if (costCny !== undefined) row.costCny = costCny
            return row
          }),
        }
      }
    }
    if (method !== 'android/subagent/stop') return undefined
    return async (p, signal) => {
      const sessionId = p?.sessionId
      if (typeof sessionId !== 'string' || sessionId === '') throw new Error('android/subagent/stop: sessionId is required')
      const s = subagents()
      if (s === undefined) return { stopped: 0 }
      const agent = typeof p?.agent === 'string' && p.agent !== '' ? p.agent : undefined
      if (agent === undefined) return { stopped: await stopAllUnder(s, sessionId, { kind: 'user' }, signal) }
      // One card's Stop: that agent and everything it started, deepest first.
      const entries = await s.listDescendants(sessionId, signal)
      return { stopped: interruptAll(s, stopPlan(entries, agent, sessionId, { includeTarget: true }), { kind: 'user' }).length }
    }
  })
  // Tree caps (Stitch 33, Settings › Agent limits): a launch past the session's depth or parallel
  // cap is refused before it runs. Any failure to read the tree lets the launch through — the caps
  // are guard rails, not a hardline; hardline refusals stay fail-closed elsewhere.
  ctx.on('tools/pre-execute', async (exec, next) => {
    if (!LAUNCH_TOOLS.includes(exec?.name)) return next()
    const s = subagents()
    if (s === undefined) return next()
    let rootId
    try {
      rootId = String(s.rootOf(exec.agent).id)
    } catch {
      return next()
    }
    let entries
    try {
      entries = (await s.listDescendants(rootId, exec.signal)) ?? []
    } catch {
      return next()
    }
    const caps = capsOf?.(rootId) ?? DEFAULT_CAPS
    const running = entries.filter(e => e?.kind === 'child' && e.activity === 'running').length
    const refusal = capRefusal({
      depth: agentDepth(exec.agent, listAgents()) + 1,
      running,
      maxDepth: caps.maxDepth,
      maxParallel: caps.maxParallel,
    })
    return refusal === undefined ? next() : { kind: 'deny', reason: refusal }
  })
}
