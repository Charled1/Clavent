// How the agent really does its work (plugin-guard/performance.js, harness item 6, ADR-0084): one line per finished piece
// of work, judged from the session log and never from what the model says about itself.
//   node --test engine/test/performance.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdtempSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { PERFORMANCE_FILE, PERFORMANCE_OLD, setupPerformance, workRecord } from '../packages/plugin-guard/performance.js'
import { OUTCOME_TYPE } from '../packages/plugin-guard/continuation.js'
import { APP_PROMPT_PREFIX } from '../packages/plugin-guard/plan-carry.js'

const PHONE = 'mcp__phone__'
const info = {
  [PHONE + 'calendar_add']: { checks: ['calendar_events'] },
  [PHONE + 'radio_set']: { checks: ['device_info'] },
  [PHONE + 'calendar_events']: { read: true },
  [PHONE + 'device_info']: { read: true },
  web_fetch: { read: true },
}
const infoOf = name => info[name] ?? {}

/** Writes one turn with a clock: every event a real engine logs, in its order. */
function turn({ n = 1, from = 1_000_000, prompt = 'do it', header = false } = {}) {
  let at = from
  let seq = 0
  let step = 0
  let routed = header
  const events = []
  const put = (type, data) => events.push({ type, seq: events.length, time: at, data })
  put('turn/start', { turn: n })
  put('user/message', { content: [{ type: 'text', text: prompt }], source: { kind: 'user' } })
  const t = {
    events,
    wait: ms => { at += ms; return t },
    /** The model thinks for `ms`, then answers. */
    think: (ms = 1000) => {
      put('step/start', { turn: n, step: ++step })
      // Logged only when it changes: a later turn of the conversation has none.
      if (!routed) put('request/header', { header: { config: { provider: 'acme', model: 'big' } } })
      routed = true
      at += ms
      put('assistant/message', { turn: n, step, message: { content: [{ type: 'text', text: 'secret words' }] } })
      return t
    },
    call: (name, text, { args = {}, ms = 500, isError = false, error, ask, approve } = {}) => {
      const callId = `c${++seq}`
      put('tool/call', { turn: n, step, callId, name, arguments: JSON.stringify(args) })
      if (ask !== undefined) {
        put('approval/asked', { id: `a${seq}`, toolName: name, callId })
        at += ask
        put('approval/decided', { id: `a${seq}`, outcome: approve === false ? 'rejected' : 'allowed-once' })
      }
      at += ms
      put('tool/result', { turn: n, step, message: { toolCallId: callId, source: { kind: 'tool', callId }, isError, content: [{ type: 'text', text }] }, ...error ? { error } : {} })
      return t
    },
    phone: (name, effect, options = {}) => t.call(PHONE + name, `${options.text ?? 'some text'}\n\neffect: ${effect}`, { isError: /^(FAILED|NEEDS_USER|UNKNOWN)/.test(effect), ...options }),
    note: kind => { put('user/message', { content: [{ type: 'text', text: 'note' }], source: { kind } }); return t },
    outcome: reason => { put(OUTCOME_TYPE, { turn: n, reason }); return t },
    end: (kind = 'completed', more = {}) => { put('turn/end', { turn: n, reason: { kind, ...more } }); return t.events },
    put,
  }
  return t
}
const record = events => workRecord(events, infoOf)

test('finished work is measured from the log: time by who took it, calls and the outcome', () => {
  const got = record(turn().think(2000).phone('calendar_add', 'CHANGED, verification: VERIFIED', { ms: 700, ask: 4000 }).think(1000).outcome('done').end())
  assert.deepEqual(got, {
    ms: 7700, think: 3000, tools: 700, user: 4000, steps: 2,
    calls: 1, failed: 0, repeated: 0, helps: 0, outcome: 'ok',
  })
})

test('nothing the user, the model or a tool said is kept', () => {
  const text = JSON.stringify(record(turn({ prompt: 'call the clinic' }).think().phone('calendar_add', 'CHANGED', { text: 'Dentist', args: { title: 'Dentist' } }).think().outcome('done').end()))
  assert.doesNotMatch(text, /Dentist|clinic|secret|calendar/i)
})

test('a conversation without a tool call is not work; the agent\'s own list and closing are not calls', () => {
  assert.equal(record(turn().think().outcome('done').end()), undefined)
  assert.equal(record(turn().think().call('todo_write', 'ok').think().call('task_done', 'Task closed').think().outcome('done').end()), undefined)
})

test('a change nobody could prove is in doubt, whatever the model said', () => {
  const unproven = () => turn().think().phone('radio_set', 'CHANGED, verification: UNVERIFIED')
  assert.equal(record(unproven().think().outcome('unchecked').end()).outcome, 'doubt')
  assert.equal(record(unproven().call('task_done', 'Task closed as done (x).\n\nself-check: unconfirmed: the radio').think().outcome('done').end()).outcome, 'doubt')
  assert.equal(record(unproven().phone('device_info', 'NO_CHANGE').think().outcome('done').end()).outcome, 'ok', 'a read that can see it settles it')
})

test('an action whose answer was lost is settled by looking, not by doing it again', () => {
  const lost = () => turn().think().phone('calendar_add', 'UNKNOWN')
  assert.deepEqual([record(lost().think().outcome('unchecked').end()).outcome, record(lost().think().outcome('unchecked').end()).failed], ['doubt', 1])
  assert.equal(record(lost().phone('calendar_events', 'NO_CHANGE').think().outcome('done').end()).outcome, 'ok')
  const cut = () => turn().think().call(PHONE + 'calendar_add', 'timed out', { isError: true, error: { code: 'MCP_TIMEOUT' } })
  assert.equal(record(cut().phone('calendar_events', 'NO_CHANGE').think().outcome('done').end()).outcome, 'ok')
})

test('a failed step counts as solved only when something succeeded afterwards', () => {
  const failed = () => turn().think().phone('calendar_add', 'FAILED')
  const open = record(failed().think().outcome('done').end())
  assert.deepEqual([open.outcome, open.why, open.failed], ['doubt', 'failed_step', 1])
  assert.equal(record(failed().phone('calendar_events', 'NO_CHANGE').think().outcome('done').end()).outcome, 'doubt', 'looking does not do the work')
  const solved = record(failed().phone('calendar_add', 'CHANGED').think().outcome('done').end())
  assert.deepEqual([solved.outcome, solved.failed], ['ok', 1])
  assert.equal(record(failed().call('bash', 'done').think().outcome('done').end()).outcome, 'ok', 'another way did it')
  const read = () => turn().think().call('web_fetch', '403', { isError: true })
  assert.equal(record(read().think().outcome('done').end()).outcome, 'doubt')
  assert.equal(record(read().call('web_fetch', 'page', { args: { url: 'b' } }).think().outcome('done').end()).outcome, 'ok')
})

test('work that did not get done is a failure with its reason', () => {
  const work = () => turn().think().phone('calendar_events', 'NO_CHANGE').think()
  const why = events => { const r = record(events); return [r.outcome, r.why] }
  assert.deepEqual(why(work().outcome('gave_up').end()), ['failed', 'gave_up'])
  assert.deepEqual(why(work().outcome('pending_work').end()), ['failed', 'unfinished'])
  assert.deepEqual(why(work().outcome('continue_limit').end()), ['failed', 'unfinished'])
  assert.deepEqual(why(work().outcome('loop').end('blocked')), ['failed', 'loop'])
  assert.deepEqual(why(work().outcome('budget').end('blocked')), ['failed', 'limit'])
  assert.deepEqual(why(work().end('max-tokens')), ['failed', 'limit'])
  assert.deepEqual(why(work().end('error', { error: { code: 'RATE_LIMITED', message: 'key sk-1' } })), ['failed', 'error'])
  assert.deepEqual(why(work().end('aborted', { reason: { kind: 'disposed' } })), ['failed', 'cut'])
})

test('what the user stopped, refused or still has to answer is neither a success nor a failure', () => {
  const work = () => turn().think().phone('calendar_events', 'NO_CHANGE').think()
  const why = events => { const r = record(events); return [r.outcome, r.why] }
  assert.deepEqual(why(work().end('aborted', { reason: { kind: 'user' } })), ['user', 'stopped'])
  assert.deepEqual(why(work().outcome('needs_user').end()), ['user', 'asked'])
  const no = turn().think().call('bash', 'was not approved', { isError: true, ask: 3000, approve: false }).think().outcome('done').end()
  assert.deepEqual(why(no), ['user', 'declined'])
  assert.equal(record(no).failed, 0, 'a refusal is not the agent\'s mistake')
  assert.deepEqual(why(turn().think().phone('calendar_add', 'NEEDS_USER').think().outcome('done').end()), ['user', 'declined'])
  const other = turn().think().phone('calendar_add', 'NEEDS_USER').call('bash', 'done').think().outcome('done').end()
  assert.equal(record(other).outcome, 'ok', 'another way was allowed')
})

test('an approval card inside a phone tool is the user\'s time, not the tool\'s', () => {
  const text = 'Added\n\n[user approved this action]'
  const got = record(turn().think(1000).phone('calendar_add', 'CHANGED', { text, ms: 9000 }).call('ask_user_question', 'yes', { ms: 2000 }).think(1000).outcome('done').end())
  assert.deepEqual([got.user, got.tools, got.think], [11000, 0, 2000])
})

test('calls that ran side by side are not counted twice', () => {
  const t = turn().think(1000)
  const at = t.events.at(-1).time
  const call = (id, from, to) => [
    { type: 'tool/call', time: at + from, data: { callId: id, name: 'web_fetch', arguments: id } },
    { type: 'tool/result', time: at + to, data: { message: { source: { callId: id }, isError: false, content: [{ type: 'text', text: id }] } } },
  ]
  const events = [...t.events, ...call('x', 0, 1000), ...call('y', 100, 1500), { type: 'turn/end', time: at + 1500, data: { reason: { kind: 'completed' } } }]
  assert.deepEqual([record(events).tools, record(events).calls], [1500, 2])
})

test('a read asked again with the same answer is wasted, unless something was done in between', () => {
  const again = turn().think().phone('device_info', 'NO_CHANGE').phone('device_info', 'NO_CHANGE').phone('device_info', 'NO_CHANGE', { text: 'new' })
  assert.equal(record(again.think().outcome('done').end()).repeated, 1)
  const check = turn().think().phone('device_info', 'NO_CHANGE').phone('radio_set', 'CHANGED, verification: VERIFIED').phone('device_info', 'NO_CHANGE')
  assert.equal(record(check.think().outcome('done').end()).repeated, 0)
  assert.equal(record(turn().think().phone('radio_set', 'CHANGED').phone('radio_set', 'CHANGED').think().outcome('done').end()).repeated, 0, 'an action is a new step each time')
})

test('a refused repeat of a read that was already answered leaves nothing open', () => {
  const again = turn().think().phone('device_info', 'NO_CHANGE').call(PHONE + 'device_info', 'was not run: the same arguments 8 times', { isError: true })
  const got = record(again.think().outcome('done').end())
  assert.deepEqual([got.outcome, got.failed, got.repeated], ['ok', 0, 1])
})

test('every time the app steered the agent is counted', () => {
  const got = record(turn().think().phone('radio_set', 'CHANGED, verification: UNVERIFIED').note('android-loop-warning')
    .call('task_done', 'task_done was refused: not everything is confirmed yet.', { isError: true }).phone('device_info', 'NO_CHANGE').note('android-self-check').think().outcome('done').end())
  assert.equal(got.helps, 3)
})

test('work the app took up again after an interruption says so', () => {
  assert.equal(record(turn({ prompt: `${APP_PROMPT_PREFIX} go on` }).think().phone('device_info', 'NO_CHANGE').think().outcome('done').end()).resumed, true)
})

// ── the file ─────────────────────────────────────────────────────────────────
function recorder(options = {}) {
  const dir = options.dir ?? mkdtempSync(join(tmpdir(), 'clavent-performance-'))
  const handlers = {}
  const warnings = []
  const logs = new Map()
  const performance = setupPerformance({ on: (name, fn) => { handlers[name] = fn } }, {
    dir, app: '1.2.3-abc', infoOf: () => infoOf, isTask: id => id.startsWith('auto_'), log: (_ctx, level, text) => warnings.push(`${level} ${text}`), ...options,
  })
  return {
    dir, warnings, performance,
    /** Feeds a session's next events one by one, like the engine does. */
    play: (id, events, header = {}) => {
      if (!logs.has(id)) logs.set(id, [])
      const seen = logs.get(id)
      const session = { id, header, snapshotEvents: () => seen, requestHeader: () => seen.findLast(e => e.type === 'request/header')?.data.header }
      for (const e of events) { seen.push(e); handlers['session/event'](session, e) }
    },
    lines: (file = PERFORMANCE_FILE) => existsSync(join(dir, file)) ? readFileSync(join(dir, file), 'utf8').trim().split('\n').map(l => JSON.parse(l)) : [],
    remove: () => rmSync(dir, { recursive: true, force: true }),
  }
}

test('work opens a line when it starts and closes it when it ends, so work that was cut off is not lost', () => {
  const r = recorder()
  try {
    const events = turn({ n: 3 }).think().phone('calendar_add', 'CHANGED').think().outcome('done').end()
    r.play('chat-1', events.slice(0, -1))
    const [open, ...rest] = r.lines()
    assert.deepEqual(rest, [])
    assert.deepEqual({ ...open, id: undefined }, { v: 1, id: undefined, at: events.find(e => e.type === 'tool/call').time, run: 'chat', app: '1.2.3-abc', provider: 'acme', model: 'big' })
    assert.match(open.id, /^[0-9a-f]{12}-3$/)
    r.play('chat-1', events.slice(-1))
    const closed = r.lines().at(-1)
    assert.deepEqual([closed.id, closed.outcome, closed.run, closed.at, closed.app], [open.id, 'ok', 'chat', events.at(-1).time, '1.2.3-abc'])
    r.play('chat-1', turn({ n: 4, header: true }).think().phone('calendar_add', 'CHANGED').think().outcome('done').end())
    assert.deepEqual(r.lines().slice(-2).map(l => [l.provider, l.model]), [['acme', 'big'], ['acme', 'big']], 'the model of a later turn')
    assert.deepEqual(r.warnings, [])
  } finally { r.remove() }
})

test('a scheduled task is work from its first request on, even when it only writes; a chat that only talks and a subagent are not', () => {
  const r = recorder()
  try {
    const talk = turn().think().outcome('done').end()
    r.play('auto_news_1', talk)
    assert.deepEqual(r.lines().map(l => [l.run, l.outcome]), [['task', undefined], ['task', 'ok']])
    r.play('auto_exam-ab12_1', talk)
    assert.deepEqual(r.lines().splice(2).map(l => l.run), ['exam', 'exam'], 'the app leaves them out of the real work')
    r.play('chat-2', talk)
    r.play('chat-2/sub', turn().think().phone('device_info', 'NO_CHANGE').end(), { parentSession: 'chat-2' })
    assert.equal(r.lines().length, 4)
  } finally { r.remove() }
})

test('tokens of the whole work, its subagents included, are added up per turn', () => {
  const r = recorder()
  try {
    const events = turn().think().phone('device_info', 'NO_CHANGE').think().outcome('done').end()
    r.play('chat-3', events.slice(0, -1))
    r.performance.spend('chat-3', { inputTokens: 100, cacheReadTokens: 900, cacheWriteTokens: 10, outputTokens: 20 })
    r.performance.spend('chat-3', { inputTokens: 5, outputTokens: 1 })
    r.performance.spend('someone-else', { inputTokens: 7, outputTokens: 7 })
    r.play('chat-3', events.slice(-1))
    assert.deepEqual(r.lines().at(-1).tokens, { in: 115, cached: 900, out: 21 })
  } finally { r.remove() }
})

test('the file stays small: a full one becomes the older half and nothing in it is rewritten', () => {
  const r = recorder({ limit: 600 })
  try {
    const events = turn().think().phone('device_info', 'NO_CHANGE').think().outcome('done').end()
    for (let i = 0; i < 6; i++) r.play(`chat-${i}`, events)
    assert.ok(statSync(join(r.dir, PERFORMANCE_FILE)).size < 1000)
    assert.ok(r.lines(PERFORMANCE_OLD).length > 0)
  } finally { r.remove() }
})

test('a folder that cannot be written is logged and never stops the agent', () => {
  const dir = mkdtempSync(join(tmpdir(), 'clavent-performance-'))
  writeFileSync(join(dir, 'file'), 'x')
  const r = recorder({ dir: join(dir, 'file', 'below') })
  try {
    r.play('chat-1', turn().think().phone('device_info', 'NO_CHANGE').think().outcome('done').end())
    assert.ok(r.warnings.length > 0 && r.warnings.every(w => w.startsWith('warn ')))
  } finally { rmSync(dir, { recursive: true, force: true }) }
})

// ── the contract with the app ────────────────────────────────────────────────
test('the lines the app reads are the ones the engine writes (shared fixture, Kotlin: AgentPerformanceTest)', () => {
  const r = recorder()
  const minute = 60_000
  const from = 1_766_200_000_000
  try {
    r.play('chat-a', turn({ from }).think(6000).phone('calendar_add', 'FAILED', { ms: 1000 }).think(4000).phone('calendar_add', 'CHANGED', { ms: 3000, ask: 5000 }).note('android-lessons').think(1000).outcome('done').end())
    // Killed with its engine: nothing closes it.
    r.play('auto_news_1', turn({ from: from + minute }).think().events)
    r.play('auto_bill_1', turn({ from: from + 2 * minute }).think(8000).phone('device_info', 'NO_CHANGE', { ms: 2000 }).think(2000).outcome('gave_up').end())
    // Cut off, then taken up again by the app in the same conversation: one piece of work.
    r.play('chat-b', turn({ from: from + 3 * minute }).think().phone('device_info', 'NO_CHANGE').events)
    r.play('chat-b', turn({ n: 2, from: from + 4 * minute, prompt: `${APP_PROMPT_PREFIX} go on`, header: true }).think(2000).phone('device_info', 'NO_CHANGE', { ms: 1000 }).think(3000).outcome('done').end())
    r.play('chat-c', turn({ from: from + 5 * minute }).think(1000).phone('calendar_add', 'NEEDS_USER').think(1000).outcome('done').end())
    const doubtful = turn({ from: from + 6 * minute }).think(1000).phone('radio_set', 'CHANGED, verification: UNVERIFIED', { ms: 1000 }).think(1000).outcome('unchecked').end()
    r.play('chat-d', doubtful.slice(0, -1))
    r.performance.spend('chat-d', { inputTokens: 2000, cacheReadTokens: 18000, outputTokens: 300 })
    r.play('chat-d', doubtful.slice(-1))
    const fixture = new URL('fixtures/performance/performance.jsonl', import.meta.url)
    if (process.env.UPDATE_FIXTURES) writeFileSync(fixture, r.lines().map(l => JSON.stringify(l) + '\n').join(''))
    assert.deepEqual(r.lines(), readFileSync(fixture, 'utf8').trim().split('\n').map(l => JSON.parse(l)))
  } finally { r.remove() }
})
