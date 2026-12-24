// Orion report 2026-12-05 B1: a looping subagent could not be stopped (only by closing the conversation).
// subagent_stop(name | "all") interrupts running subagents, deepest first; stopping the turn stops its subagents too.
//   node --test engine/test/subagent-stop.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { stopPlan, subagentStopDefinition, stopAllUnder, setupSubagentStop, capRefusal } from '../packages/plugin-guard/subagent-stop.js'

// lead ─ a ─ a/x
//      └ b (inactive)
//      └ c ─ c/y ─ c/y/z
const entries = [
  { kind: 'child', id: 'A', parentId: 'ROOT', depth: 1, path: 'a', activity: 'running' },
  { kind: 'child', id: 'AX', parentId: 'A', depth: 2, path: 'a/x', activity: 'running' },
  { kind: 'child', id: 'B', parentId: 'ROOT', depth: 1, path: 'b', activity: 'inactive' },
  { kind: 'child', id: 'C', parentId: 'ROOT', depth: 1, path: 'c', activity: 'running' },
  { kind: 'child', id: 'CY', parentId: 'C', depth: 2, path: 'c/y', activity: 'running' },
  { kind: 'child', id: 'CYZ', parentId: 'CY', depth: 3, path: 'c/y/z', activity: 'running' },
  { kind: 'diagnostic', id: 'D', parentId: 'ROOT', depth: 1, reason: 'corrupt' },
]

test('stopping everything under the root takes only running agents, deepest first', () => {
  const plan = stopPlan(entries, 'ROOT', 'ROOT')
  assert.deepEqual(plan.map(e => e.id), ['CYZ', 'AX', 'CY', 'A', 'C'])
})

test('a subagent stops only its own subtree, and a named target takes its descendants with it', () => {
  assert.deepEqual(stopPlan(entries, 'C', 'ROOT').map(e => e.id), ['CYZ', 'CY'])
  // target C (asked by root): C and everything under it
  assert.deepEqual(stopPlan(entries, 'C', 'ROOT', { includeTarget: true }).map(e => e.id), ['CYZ', 'CY', 'C'])
})

function fakeCtx({ running = new Set(['A', 'AX', 'C', 'CY', 'CYZ']) } = {}) {
  const interrupted = []
  const root = { id: 'ROOT' }
  const child = { id: 'C' }
  const subagents = {
    rootOf: () => root,
    listDescendants: async () => entries.map(e => (e.kind === 'child' ? { ...e, activity: running.has(e.id) ? 'running' : 'inactive' } : e)),
    resolveName: async (_caller, name) => {
      const e = entries.find(x => x.path === name)
      if (e === undefined) throw new Error(`no agent named ${name}`)
      return e.id
    },
    interrupt: (id, authority) => interrupted.push(`${id}:${authority.kind}`),
  }
  return { subagents, interrupted, root, child }
}

test('subagent_stop("all") from the root interrupts every running subagent and names them', async () => {
  const f = fakeCtx()
  const def = subagentStopDefinition(() => f.subagents)
  assert.equal(def.name, 'subagent_stop')
  const out = await def.execute({ agent: 'all' }, { agent: f.root })
  assert.deepEqual(f.interrupted, ['CYZ:ancestor', 'AX:ancestor', 'CY:ancestor', 'A:ancestor', 'C:ancestor'])
  assert.match(out.content[0].text, /c\/y\/z/)
  assert.match(out.content[0].text, /partial/)
})

test('subagent_stop(name) stops that agent and the agents it started', async () => {
  const f = fakeCtx()
  const out = await subagentStopDefinition(() => f.subagents).execute({ agent: 'c' }, { agent: f.root })
  assert.deepEqual(f.interrupted, ['CYZ:ancestor', 'CY:ancestor', 'C:ancestor'])
  assert.match(out.content[0].text, /Stopped 3/)
})

test('nothing running: says so, interrupts nothing', async () => {
  const f = fakeCtx({ running: new Set() })
  const out = await subagentStopDefinition(() => f.subagents).execute({ agent: 'all' }, { agent: f.root })
  assert.deepEqual(f.interrupted, [])
  assert.match(out.content[0].text, /No running subagent/)
})

test('stopAllUnder (the user stopped the conversation) uses the user authority', async () => {
  const f = fakeCtx()
  const n = await stopAllUnder(f.subagents, 'ROOT', { kind: 'user' })
  assert.equal(n, 5)
  assert.ok(f.interrupted.every(s => s.endsWith(':user')))
})

test('an aborted root turn stops its subagents; a completed turn or a subagent turn does not', async () => {
  const f = fakeCtx()
  const handlers = {}
  const ctx = {
    on: (event, fn) => { handlers[event] = fn },
    tools: { register: () => {} },
  }
  setupSubagentStop(ctx, { subagents: () => f.subagents })
  await handlers['session/event']({ id: 'ROOT', header: {} }, { type: 'turn/end', data: { reason: 'completed' } })
  await handlers['session/event']({ id: 'C', header: { parentSession: 'ROOT' } }, { type: 'turn/end', data: { reason: 'aborted' } })
  assert.deepEqual(f.interrupted, [])
  await handlers['session/event']({ id: 'ROOT', header: {} }, { type: 'turn/end', data: { reason: 'aborted' } })
  assert.equal(f.interrupted.length, 5)
})

// Inline report 2026-12-10 (item 6): a subagent repeating the same interim message is called
// out to its root agent once, so the root can subagent_stop it (partial work reaches the parent).
test('a subagent repeating the same interim message trips one notice to its root agent', async () => {
  const f = fakeCtx()
  const handlers = {}
  const injected = []
  const rootAgent = { session: { id: 'ROOT', header: {} }, inject: m => injected.push(m) }
  const childAgent = { session: { id: 'C', header: { parentSession: 'ROOT' } }, name: 'c' }
  const ctx = {
    on: (event, fn) => { handlers[event] = fn },
    tools: { register: () => {} },
    get: () => ({ list: () => [rootAgent, childAgent] }),
  }
  setupSubagentStop(ctx, { subagents: () => f.subagents, createMessage: text => ({ content: [{ type: 'text', text }] }) })
  const childSession = { id: 'C', header: { parentSession: 'ROOT' } }
  const say = text => ({ type: 'assistant/message', data: { message: { content: [{ type: 'text', text }] } } })
  await handlers['session/event'](childSession, say('devam ediyorum'))
  await handlers['session/event'](childSession, say('devam ediyorum'))
  assert.equal(injected.length, 0)
  await handlers['session/event'](childSession, say('devam ediyorum'))
  assert.equal(injected.length, 1)
  assert.match(injected[0].content[0].text, /subagent_stop/)
  assert.match(injected[0].content[0].text, /3 times/)
  await handlers['session/event'](childSession, say('devam ediyorum'))
  assert.equal(injected.length, 1) // throttled: one notice per turn
  // The child's next turn starts the count over.
  await handlers['session/event'](childSession, { type: 'turn/end', data: { reason: 'completed' } })
  for (let i = 0; i < 3; i++) await handlers['session/event'](childSession, say('devam ediyorum'))
  assert.equal(injected.length, 2)
  assert.deepEqual(f.interrupted, []) // the guard suggests; it never stops anyone itself
})

test('the app can stop them too: android/subagent/stop', async () => {
  const f = fakeCtx()
  const handlers = {}
  setupSubagentStop({ on: (event, fn) => { handlers[event] = fn }, tools: { register: () => {} } }, { subagents: () => f.subagents })
  const method = handlers['sdk-extensions/resolve']('android/subagent/stop')
  assert.equal(typeof method, 'function')
  assert.deepEqual(await method({ sessionId: 'ROOT' }), { stopped: 5 })
  assert.equal(handlers['sdk-extensions/resolve']('android/other'), undefined)
})

// Gece tasarımı C: the chat shows a card per subagent and stops one of them (with what it started).
test('the app stops one subagent and its descendants: android/subagent/stop with agent', async () => {
  const f = fakeCtx()
  const handlers = {}
  setupSubagentStop({ on: (event, fn) => { handlers[event] = fn }, tools: { register: () => {} } }, { subagents: () => f.subagents })
  const stop = handlers['sdk-extensions/resolve']('android/subagent/stop')
  assert.deepEqual(await stop({ sessionId: 'ROOT', agent: 'C' }), { stopped: 3 })
  assert.deepEqual(f.interrupted, ['CYZ:user', 'CY:user', 'C:user'])
})

test('the app lists the subagents of a conversation: android/subagent/list', async () => {
  const f = fakeCtx()
  const handlers = {}
  setupSubagentStop({ on: (event, fn) => { handlers[event] = fn }, tools: { register: () => {} } }, { subagents: () => f.subagents })
  const list = handlers['sdk-extensions/resolve']('android/subagent/list')
  const { agents } = await list({ sessionId: 'ROOT' })
  assert.deepEqual(agents.map(a => [a.id, a.name, a.running, a.depth]), [
    ['A', 'a', true, 1], ['AX', 'a/x', true, 2], ['B', 'b', false, 1], ['C', 'c', true, 1], ['CY', 'c/y', true, 2], ['CYZ', 'c/y/z', true, 3],
  ])
  assert.deepEqual(agents.map(a => a.id).includes('D'), false)
})

test('the list carries parent, activity and the tracked lifecycle stats of each subagent', async () => {
  const f = fakeCtx()
  const handlers = {}
  setupSubagentStop(
    { on: (event, fn) => { handlers[event] = fn }, tools: { register: () => {} } },
    { subagents: () => f.subagents, sessionUsage: id => (id === 'C' ? { tokens: 8300, costCny: 0.12 } : undefined) },
  )
  const sessionEvent = handlers['session/event']
  const c = { id: 'C', header: { parentSession: 'ROOT' } }
  await sessionEvent(c, { type: 'turn/start', data: { turn: 1 } })
  await sessionEvent(c, { type: 'tool/call', data: { callId: '1', name: 'mcp__phone__budget_list' } })
  await sessionEvent(c, { type: 'tool/call', data: { callId: '2', name: 'read' } })
  const list = handlers['sdk-extensions/resolve']('android/subagent/list')
  let agents = (await list({ sessionId: 'ROOT' })).agents
  const running = agents.find(a => a.id === 'C')
  assert.equal(running.parentId, 'ROOT')
  assert.equal(running.activity, 'running')
  assert.equal(running.toolCount, 2)
  assert.equal(running.currentTool, 'read')
  assert.deepEqual([running.tokens, running.costCny], [8300, 0.12])
  assert.equal(typeof running.startedAt, 'number')
  assert.equal(running.result, undefined)
  await sessionEvent(c, { type: 'tool/result', data: { message: { toolCallId: '2', content: [] } } })
  await sessionEvent(c, { type: 'assistant/message', data: { message: { content: [{ type: 'text', text: 'yağmurlu' }] } } })
  await sessionEvent(c, { type: 'turn/end', data: { reason: 'completed' } })
  agents = (await list({ sessionId: 'ROOT' })).agents
  const done = agents.find(a => a.id === 'C')
  assert.equal(done.result, 'yağmurlu')
  assert.equal(done.currentTool, undefined)
  assert.equal(typeof done.finishedAt, 'number')
  // An agent the engine never metered carries no token fields at all.
  assert.equal(agents.find(a => a.id === 'A').tokens, undefined)
})

test('capRefusal refuses only past the depth or parallel cap', () => {
  assert.equal(capRefusal({ depth: 3, running: 3, maxDepth: 3, maxParallel: 4 }), undefined)
  assert.match(capRefusal({ depth: 4, running: 0, maxDepth: 3, maxParallel: 4 }), /depth/i)
  assert.match(capRefusal({ depth: 1, running: 4, maxDepth: 3, maxParallel: 4 }), /parallel/i)
})

test('launching a subagent is refused at the parallel cap, other tools pass', async () => {
  const f = fakeCtx() // five running subagents
  const handlers = {}
  setupSubagentStop(
    { on: (event, fn) => { handlers[event] = fn }, tools: { register: () => {} } },
    { subagents: () => f.subagents, capsOf: () => ({ maxDepth: 3, maxParallel: 4 }) },
  )
  const pre = handlers['tools/pre-execute']
  assert.equal(typeof pre, 'function')
  let nextCalls = 0
  const next = async () => { nextCalls += 1; return { kind: 'allow' } }
  const rootAgent = { session: { id: 'ROOT', header: {} } }
  const denied = await pre({ name: 'subagent', agent: rootAgent }, next)
  assert.equal(denied.kind, 'deny')
  assert.match(denied.reason, /parallel/i)
  assert.equal(nextCalls, 0)
  const other = await pre({ name: 'read', agent: rootAgent }, next)
  assert.equal(other.kind, 'allow')
  assert.equal(nextCalls, 1)
})

test('launching from the deepest allowed agent is refused by the depth cap', async () => {
  const f = fakeCtx()
  const handlers = {}
  const agentOf = (id, parentSession) => ({ session: { id, header: parentSession === undefined ? {} : { parentSession } } })
  const known = [agentOf('ROOT'), agentOf('C', 'ROOT'), agentOf('CY', 'C'), agentOf('CYZ', 'CY')]
  setupSubagentStop(
    { on: (event, fn) => { handlers[event] = fn }, tools: { register: () => {} }, get: () => ({ list: () => known }) },
    { subagents: () => f.subagents, capsOf: () => ({ maxDepth: 3, maxParallel: 99 }) },
  )
  const pre = handlers['tools/pre-execute']
  let nextCalls = 0
  const next = async () => { nextCalls += 1; return { kind: 'allow' } }
  const denied = await pre({ name: 'subagent_fork', agent: known[3] }, next)
  assert.equal(denied.kind, 'deny')
  assert.match(denied.reason, /depth/i)
  assert.equal(nextCalls, 0)
  const allowed = await pre({ name: 'subagent', agent: known[2] }, next)
  assert.equal(allowed.kind, 'allow')
})
