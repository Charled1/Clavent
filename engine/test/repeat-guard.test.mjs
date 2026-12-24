import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { RepeatGuard, REPEAT_LIMIT, TURN_SAME_LIMIT, READ_SAME_LIMIT, STEP_LIMIT, REFUSAL_LIMIT, SAME_REFUSAL_LIMIT, SAME_TOOL_WINDOW_MS, shapeOf, shapeKeyOf, similarityOf, classifyTool, TOOL_LIMITS, SHAPE_WINDOW_MS, sanitizeGuardLimits, LIMIT_RANGES } from '../packages/plugin-guard/repeat-guard.js'
import { systemPromptSection, apply } from '../packages/plugin-guard/index.js'

test('the third identical action in a row is refused, with a reason', () => {
  const g = new RepeatGuard()
  const args = { x: 10, y: 20 }
  for (let i = 1; i < REPEAT_LIMIT; i++) assert.equal(g.check('s1', 'mcp__phone__screen_tap', args), undefined)
  const why = g.check('s1', 'mcp__phone__screen_tap', { y: 20, x: 10 })
  assert.match(why, /same arguments 3 times/)
  assert.match(why, /screen_tap/)
})

test('a different call in between resets the count; sessions are separate', () => {
  const g = new RepeatGuard()
  g.check('s1', 'bash', { command: 'ls' })
  g.check('s1', 'bash', { command: 'ls' })
  assert.equal(g.check('s1', 'bash', { command: 'pwd' }), undefined)
  assert.equal(g.check('s1', 'bash', { command: 'ls' }), undefined)
  g.check('s2', 'bash', { command: 'ls' })
  assert.equal(g.check('s2', 'bash', { command: 'ls' }), undefined)
})

test('reads and waits may repeat (the screen changes between them); a cleared turn starts over', () => {
  const g = new RepeatGuard()
  for (let i = 0; i < 5; i++) assert.equal(g.check('s1', 'mcp__phone__screen_read', {}), undefined)
  g.check('s1', 'bash', { command: 'ls' })
  g.check('s1', 'bash', { command: 'ls' })
  g.clear('s1')
  assert.equal(g.check('s1', 'bash', { command: 'ls' }), undefined)
})

test('the same action spread out over a turn is refused on its fourth run (report 2026-12-05: subagent loop)', () => {
  const g = new RepeatGuard()
  const spawn = { description: 'Hype kar ile kapandı', prompt: 'check' }
  for (let i = 1; i < TURN_SAME_LIMIT; i++) {
    assert.equal(g.check('s1', 'agent', spawn), undefined)
    assert.equal(g.check('s1', 'bash', { command: `ls /x/${i}` }), undefined)
  }
  assert.match(g.check('s1', 'agent', spawn), /4 times in this turn/)
})

test('even reads stop repeating the identical call after a while', () => {
  const g = new RepeatGuard()
  for (let i = 1; i < READ_SAME_LIMIT; i++) {
    assert.equal(g.check('s1', 'mcp__phone__screen_read', { mode: 'same' }), undefined)
    g.check('s1', 'bash', { command: `echo ${i}` })
  }
  assert.match(g.check('s1', 'mcp__phone__screen_read', { mode: 'same' }), /times in this turn/)
})

test('a turn has a step budget; a new turn starts over', () => {
  const g = new RepeatGuard()
  for (let i = 1; i < STEP_LIMIT; i++) assert.equal(g.check('s1', 'bash', { command: `echo ${i}` }), undefined)
  assert.match(g.check('s1', 'bash', { command: 'echo last' }), /step budget/)
  g.clear('s1')
  assert.equal(g.check('s1', 'bash', { command: 'echo again' }), undefined)
})

// Orion report 2026-12-05 B2: `read` of one file at offset 111, 112, 113 … ~40 times never tripped the guard
// (each call's arguments differed). The target — read's file, bash's command line — is counted per turn
// without offset/limit: a warning on the 3rd call, a refusal on the 5th.
test('reading the same file over and over with moving offsets is warned on the 3rd call and refused on the 5th', () => {
  const g = new RepeatGuard()
  const read = i => g.inspect('s1', 'read', { file_path: '/sdcard/notes.md', offset: 110 + i, limit: 1 })
  assert.deepEqual(read(1), {})
  assert.deepEqual(read(2), {})
  const third = read(3)
  assert.equal(third.deny, undefined)
  assert.match(third.warn, /notes\.md/)
  assert.match(third.warn, /3 times/)
  assert.equal(read(4).deny, undefined)
  assert.match(read(5).deny, /notes\.md.*5 times/s)
  assert.equal(g.inspect('s1', 'read', { file_path: '/sdcard/other.md', offset: 1 }).deny, undefined)
})

test('bash is keyed by its command line: the same command with different follow-up lines counts as one target', () => {
  const g = new RepeatGuard()
  for (let i = 1; i <= 4; i++) assert.equal(g.inspect('s1', 'bash', { command: `grep -n loop ~/bugs/a.md\nsed -n ${i}p ~/bugs/a.md` }).deny, undefined)
  assert.match(g.inspect('s1', 'bash', { command: 'grep -n loop ~/bugs/a.md\nsed -n 5p ~/bugs/a.md' }).deny, /5 times/)
})

test('a leading cd line does not make every script one target', () => {
  const g = new RepeatGuard()
  for (let i = 1; i <= 6; i++) assert.equal(g.inspect('s1', 'bash', { command: `cd ~/proj\nnode step${i}.js` }).deny, undefined)
})

test('the target count starts over with a new turn; check() still returns only refusals', () => {
  const g = new RepeatGuard()
  for (let i = 1; i <= 4; i++) g.check('s1', 'read', { file_path: '/x', offset: i })
  g.clear('s1')
  assert.equal(g.check('s1', 'read', { file_path: '/x', offset: 9 }), undefined)
  assert.equal(g.check('s1', 'read', { file_path: '/x', offset: 10 }), undefined)
  assert.equal(g.check('s1', 'read', { file_path: '/x', offset: 11 }), undefined) // a warning, not a refusal
})

test('after task_abort no further tool runs in that turn; the next turn is free again (Orion B3)', () => {
  const g = new RepeatGuard()
  g.abort('s1')
  assert.match(g.check('s1', 'bash', { command: 'ls' }), /task_abort/)
  g.clear('s1')
  assert.equal(g.check('s1', 'bash', { command: 'ls' }), undefined)
})

// Inline report 2026-12-10 (TEFAS): the model fetched the same kind of page over and over
// (a reader proxy 422, mirrors 404) and reached the browser only at the end. A URL gets two
// fetches; the second warns with the escalation, the third is refused.
test('fetching the same URL warns on the 2nd try and is refused on the 3rd, escalating to the browser', () => {
  const g = new RepeatGuard()
  const url = 'https://www.tefas.gov.tr/FonAnaliz.aspx?FonKod=ABC'
  assert.deepEqual(g.inspect('s1', 'web_fetch', { url }), {})
  const second = g.inspect('s1', 'web_fetch', { url })
  assert.equal(second.deny, undefined)
  assert.match(second.warn, /browser_open/)
  const third = g.inspect('s1', 'web_fetch', { url })
  assert.match(third.deny, /browser_open/)
  assert.match(third.deny, /3 times/)
  // A different URL starts over; web_search queries are not fetches.
  assert.equal(g.inspect('s1', 'web_fetch', { url: 'https://example.com/' }).deny, undefined)
  assert.equal(g.inspect('s1', 'web_search', { query: 'tefas fon' }).deny, undefined)
})

test('the system prompt carries the fetch escalation ladder', () => {
  const text = systemPromptSection('en-US')
  assert.match(text, /will not fetch/)
  assert.match(text, /browser_open/)
})

test('after task_done no further tool runs in that turn (R21)', () => {
  const g = new RepeatGuard()
  g.abort('s1', 'done')
  assert.match(g.check('s1', 'bash', { command: 'ls' }), /closed as done with task_done/)
  g.clear('s1')
  assert.equal(g.check('s1', 'bash', { command: 'ls' }), undefined)
})

// 2026-12-13 device bug: the model called mcp__claude__bridge_tasks with identical arguments 15+ times;
// refusals from the 3rd call on were ignored and nothing escalated, so the chat looped to the step budget.
// Refusals now escalate: the SAME_REFUSAL_LIMIT-th refusal of the same call (or the REFUSAL_LIMIT-th refusal
// of the turn) stops the turn as a loop, and every later call in the turn is refused with that wording.
test('identical calls refused twice stop the turn; any later tool is refused too; clear() resets', () => {
  const g = new RepeatGuard()
  const call = () => g.check('s1', 'mcp__claude__bridge_tasks', { status: 'open' })
  assert.equal(call(), undefined)
  assert.equal(call(), undefined)
  const first = call()
  assert.match(first, /same arguments 3 times/)
  assert.doesNotMatch(first, /kept repeating refused calls/)
  // One refusal alone does not stop the turn: a different call still runs.
  assert.equal(g.check('s1', 'bash', { command: 'pwd' }), undefined)
  const second = call()
  assert.match(second, /kept repeating refused calls/)
  assert.match(second, /stopped/)
  assert.match(second, /final reply/)
  assert.match(second, /what was done, what remains/)
  // The loop wording covers every further tool call in this turn, not just the repeated one.
  const other = g.check('s1', 'bash', { command: 'ls' })
  assert.match(other, /kept repeating refused calls/)
  assert.match(other, /bridge_tasks|bash/)
  g.clear('s1')
  assert.equal(g.check('s1', 'bash', { command: 'ls' }), undefined)
  assert.equal(call(), undefined)
})

test('REFUSAL_LIMIT refusals of different calls in one turn stop the turn', () => {
  const g = new RepeatGuard()
  const refusedAt = url => {
    assert.equal(g.inspect('s1', 'web_fetch', { url }).deny, undefined)
    assert.equal(g.inspect('s1', 'web_fetch', { url }).deny, undefined)
    return g.inspect('s1', 'web_fetch', { url }).deny
  }
  let last
  for (let i = 1; i <= REFUSAL_LIMIT; i++) {
    last = refusedAt(`https://site${i}.example/`)
    if (i < REFUSAL_LIMIT) assert.doesNotMatch(last, /kept repeating refused calls/)
  }
  assert.match(last, /kept repeating refused calls/)
  assert.match(g.check('s1', 'bash', { command: 'ls' }), /kept repeating refused calls/)
})

test('refusing the same target twice stops the turn (read offsets moving)', () => {
  const g = new RepeatGuard()
  const read = i => g.inspect('s1', 'read', { file_path: '/sdcard/notes.md', offset: i }).deny
  for (let i = 1; i <= 4; i++) assert.equal(read(i), undefined)
  const first = read(5)
  assert.match(first, /5 times/)
  assert.doesNotMatch(first, /kept repeating refused calls/)
  assert.match(read(6), /kept repeating refused calls/)
})

test('after a loop stop, one step may still write the final reply; the next step is rejected', () => {
  const g = new RepeatGuard()
  const call = () => g.check('s1', 'mcp__claude__bridge_tasks', {})
  call(); call(); call()
  assert.match(call(), /kept repeating refused calls/) // SAME_REFUSAL_LIMIT-th refusal: the turn stops here
  assert.equal(g.loopRejects('s1'), false) // grace step: the final reply without a tool call
  assert.equal(g.loopRejects('s1'), true) // the agent called a tool instead: end the turn for real
  assert.equal(g.loopRejects('s1'), true)
  assert.equal(g.loopRejects('other'), false)
  g.clear('s1')
  assert.equal(g.loopRejects('s1'), false)
})

test('task_abort / task_done closes do not use the loop step rejection', () => {
  const g = new RepeatGuard()
  g.abort('s1')
  assert.equal(g.loopRejects('s1'), false)
  assert.equal(g.loopRejects('s1'), false)
  g.abort('s2', 'done')
  assert.equal(g.loopRejects('s2'), false)
})

// index.js wiring: a loop-stopped turn gets one grace step at agent/pre-step, then the step is rejected
// (the same { kind: 'reject' } the budget refusal uses), so the turn ends even if the model ignores texts.
test('plugin-guard rejects the step after a loop-stopped agent spends its grace step on a tool call', async () => {
  const handlers = new Map()
  const ctx = {
    on(name, fn) { if (!handlers.has(name)) handlers.set(name, []); handlers.get(name).push(fn) },
    get(name) {
      if (name === 'agents') return { list: () => [] }
      return undefined
    },
    tools: {},
    inject() {},
    effect() {},
    emit() {},
  }
  apply(ctx, { ledgerPath: join(mkdtempSync(join(tmpdir(), 'guard-loop-')), 'budget.json') })
  const pre = handlers.get('tools/pre-execute').at(-1)
  const preStep = handlers.get('agent/pre-step').at(-1)
  const agent = { session: { id: 'chat', header: {} } }
  const call = () => pre({ name: 'mcp__claude__bridge_tasks', arguments: {}, agent }, async () => ({ kind: 'allow' }))
  assert.notEqual((await call()).kind, 'deny')
  assert.notEqual((await call()).kind, 'deny')
  assert.match((await call()).reason, /same arguments 3 times/)
  assert.match((await call()).reason, /kept repeating refused calls/) // SAME_REFUSAL_LIMIT-th refusal closes it
  const next = async () => ({ kind: 'step' })
  assert.deepEqual(await preStep({ agent, turn: 1 }, next), { kind: 'step' }) // grace: write the final reply
  assert.equal((await call()).kind, 'deny') // spent on a tool call instead: refused with the loop wording
  assert.match((await pre({ name: 'bash', arguments: { command: 'ls' }, agent }, async () => ({ kind: 'allow' }))).reason, /kept repeating refused calls/)
  assert.deepEqual(await preStep({ agent, turn: 1 }, next), { kind: 'reject' }) // now the turn ends for real
})

// 2026-12-13 device incident: mcp__claude__bridge_report was called 9 times in 40 seconds with a
// different title/body each time, so the identical-call guard never fired; in Ask mode every call showed
// an approval card and the screen filled with them. The argument-shape counter (dongu-korumasi.md §2.3/2.4)
// counts the call's shape instead of its content: bridge_report is OUTWARD (shape warn 2 / limit 3), so
// reports run with a warning from the second on and the fourth similar one is refused — before any
// approval card, as before. The limit stays above a normal two-or-three-message request (see the
// outward fixtures at the end of this file).
test('2026-12-13 pattern: bridge_report with a different body each time trips on its fourth call', () => {
  let now = 0
  const g = new RepeatGuard(REPEAT_LIMIT, () => now)
  const report = i => g.inspect('s1', 'mcp__claude__bridge_report', { task_id: 't1', title: `ara rapor ${i}`, body: `ilerleme notu ${i}` })
  assert.equal(report(1).deny, undefined)
  now += 5_000
  const second = report(2)
  assert.equal(second.deny, undefined)
  assert.match(second.warn, /Loop warning/)
  now += 5_000
  assert.equal(report(3).deny, undefined)
  now += 5_000
  const why = report(4)
  assert.match(why.deny, /bridge_report/)
  assert.match(why.deny, /same call shape/)
  assert.match(why.deny, /was not run/)
  // A single final report on a fresh turn still runs.
  const fresh = new RepeatGuard(REPEAT_LIMIT, () => 0)
  assert.equal(fresh.check('s1', 'mcp__claude__bridge_report', { task_id: 't1', title: 'son', body: 'bitti', done: true }), undefined)
})

// Per-class same-tool limits (dongu-korumasi.md §2.4): WRITE allows 6 calls in the 60 s window and 10 in
// the turn. A new argument key each call keeps shape and similarity counters out of it, so what trips here
// is the same-tool counter itself.
test('a WRITE tool spread past the window is refused on its eleventh call in the turn', () => {
  let now = 0
  const g = new RepeatGuard(REPEAT_LIMIT, () => now)
  const update = i => g.check('s1', 'mcp__notes__update_note', { [`field${i}`]: i })
  for (let i = 1; i <= TOOL_LIMITS.WRITE.toolTurnLimit; i++) {
    assert.equal(update(i), undefined, `call ${i}`)
    now += SAME_TOOL_WINDOW_MS + 1_000
  }
  const why = update(TOOL_LIMITS.WRITE.toolTurnLimit + 1)
  assert.match(why, /update_note/)
  assert.match(why, /11 times in this turn/, why)
  assert.match(why, /was not run/)
})

test('a WRITE tool past its window limit stays refused for the turn; other tools run; clear() resets', () => {
  const g = new RepeatGuard(REPEAT_LIMIT, () => 0)
  const update = i => g.check('s1', 'mcp__notes__update_note', { [`field${i}`]: i })
  for (let i = 1; i <= TOOL_LIMITS.WRITE.toolWindowLimit; i++) assert.equal(update(i), undefined, `call ${i}`)
  const why = update(TOOL_LIMITS.WRITE.toolWindowLimit + 1)
  assert.match(why, /update_note/)
  assert.match(why, /7 times within 60 seconds/, why)
  assert.match(why, /Do not call "update_note" again in this turn/)
  assert.match(why, /stop and summarize/)
  // Distinct tools still run in this turn.
  assert.equal(g.check('s1', 'mcp__claude__bridge_tasks', { status: 'open' }), undefined)
  assert.equal(g.check('s1', 'bash', { command: 'pwd' }), undefined)
  // Further calls to that tool in this turn are refused too, whatever their arguments.
  assert.match(update(99), /was not run/)
  // A new turn (clear() runs at turn end in index.js) starts every counter over.
  g.clear('s1')
  for (let i = 1; i <= TOOL_LIMITS.WRITE.toolWindowLimit; i++) assert.equal(update(i), undefined, `new turn call ${i}`)
  assert.match(update(TOOL_LIMITS.WRITE.toolWindowLimit + 1), /was not run/)
})

// Tools with their own per-target guard keep it instead of the class counters: bash on nine different
// command lines and read of nine different files run (the target guard, not a same-tool cap, applies).
// todo_write is progress bookkeeping the prompt tells the model to keep current after each step, so it
// stays exempt from the class counters. Phone tools are counted now (dongu-korumasi.md §2.4): a polling
// screen_read repeats within the READ limits as the screen changes, and a long screen task taps within
// the PHONE limits; PolicyEngine still gates every phone call on the app side.
test('target tools and todo_write keep their paths; phone tools are counted at phone limits', () => {
  const g = new RepeatGuard(REPEAT_LIMIT, () => 0)
  for (let i = 1; i <= 9; i++) assert.equal(g.check('s1', 'bash', { command: `echo ${i}` }), undefined, `bash ${i}`)
  for (let i = 1; i <= 9; i++) assert.equal(g.check('s1', 'read', { file_path: `/f${i}.md` }), undefined, `read ${i}`)
  for (let i = 1; i <= 9; i++) assert.equal(g.check('s1', 'mcp__phone__screen_read', { mode: `m${i}` }), undefined, `screen_read ${i}`)
  for (let i = 1; i <= 20; i++) assert.equal(g.check('s1', 'mcp__phone__screen_tap', { x: i * 10, y: 20 }), undefined, `screen_tap ${i}`)
  for (let i = 1; i <= 9; i++) assert.equal(g.check('s1', 'todo_write', { todos: [{ text: `step ${i}` }] }), undefined, `todo_write ${i}`)
})

// index.js wiring: tools/pre-execute inspects before decide() asks anyone, so a shape refusal
// is returned without the approval path (next) ever running — no approval card for refused calls.
test('plugin-guard refuses the fourth similar bridge_report call before approval is asked', async () => {
  const handlers = new Map()
  const ctx = {
    on(name, fn) { if (!handlers.has(name)) handlers.set(name, []); handlers.get(name).push(fn) },
    get(name) {
      if (name === 'agents') return { list: () => [] }
      return undefined
    },
    tools: {},
    inject() {},
    effect() {},
    emit() {},
  }
  apply(ctx, { ledgerPath: join(mkdtempSync(join(tmpdir(), 'guard-same-tool-')), 'budget.json') })
  const pre = handlers.get('tools/pre-execute').at(-1)
  const agent = { session: { id: 'chat', header: {} } }
  let asked = 0
  const next = async () => { asked++; return { kind: 'allow' } }
  const call = i => pre({ name: 'mcp__claude__bridge_report', arguments: { body: `b${i}` }, agent }, next)
  for (let i = 1; i <= TOOL_LIMITS.OUTWARD.shapeLimit; i++) assert.notEqual((await call(i)).kind, 'deny', `call ${i}`)
  assert.equal(asked, TOOL_LIMITS.OUTWARD.shapeLimit)
  const fourth = await call(TOOL_LIMITS.OUTWARD.shapeLimit + 1)
  assert.equal(fourth.kind, 'deny')
  assert.match(fourth.reason, /bridge_report/)
  assert.match(fourth.reason, /same call shape/, fourth.reason)
  assert.equal(asked, TOOL_LIMITS.OUTWARD.shapeLimit, 'the refused call never reached approval')
})

// index.js wiring of tool metadata: the definition's readOnly (patch 25) reaches the guard, so a
// read-only remote tool is counted with READ limits even though its name alone would not say so.
test('plugin-guard counts a read-only MCP tool by its definition hint, not by name', async () => {
  const handlers = new Map()
  const ctx = {
    on(name, fn) { if (!handlers.has(name)) handlers.set(name, []); handlers.get(name).push(fn) },
    get(name) {
      if (name === 'agents') return { list: () => [] }
      return undefined
    },
    tools: {
      get(name) { return name === 'mcp__claude__bridge_tasks' ? { readOnly: true } : undefined },
    },
    inject() {},
    effect() {},
    emit() {},
  }
  apply(ctx, { ledgerPath: join(mkdtempSync(join(tmpdir(), 'guard-meta-')), 'budget.json') })
  const pre = handlers.get('tools/pre-execute').at(-1)
  const agent = { session: { id: 'chat', header: {} } }
  let asked = 0
  const next = async () => { asked++; return { kind: 'allow' } }
  const call = i => pre({ name: 'mcp__claude__bridge_tasks', arguments: { status: `s${i}` }, agent }, next)
  for (let i = 1; i <= TOOL_LIMITS.READ.shapeLimit; i++) assert.notEqual((await call(i)).kind, 'deny', `call ${i}`)
  assert.equal(asked, TOOL_LIMITS.READ.shapeLimit)
  const eleventh = await call(TOOL_LIMITS.READ.shapeLimit + 1)
  assert.equal(eleventh.kind, 'deny')
  assert.match(eleventh.reason, /bridge_tasks/)
  assert.equal(asked, TOOL_LIMITS.READ.shapeLimit, 'the refused call never reached approval')
})

// ── Argument shape (dongu-korumasi.md §2.3): content changes, the shape stays. ─────────────────

test('shapeOf normalises ids, numbers and pages but keeps target values', () => {
  const same = (a, b) => assert.equal(shapeKeyOf(a), shapeKeyOf(b), `${JSON.stringify(a)} vs ${JSON.stringify(b)}`)
  const differs = (a, b) => assert.notEqual(shapeKeyOf(a), shapeKeyOf(b), `${JSON.stringify(a)} vs ${JSON.stringify(b)}`)
  // Changing body/title text (same length bucket) is the same shape; key order never matters.
  same({ task_id: 't1', title: 'a', body: 'b1' }, { body: 'b2', title: 'a', task_id: 't1' })
  // Booleans bucket together, so done:true and done:false reports share a shape.
  same({ done: true, body: 'x' }, { done: false, body: 'y' })
  // Page numbers and ids are normalised away.
  same({ page: 1, id: 'x9' }, { page: 2, id: 'zz' })
  // A different task_id is a different target, hence a different shape.
  differs({ task_id: 't1', body: 'b' }, { task_id: 't2', body: 'b' })
  // Moving offsets over one file share a shape; a different file does not.
  same({ file_path: '/a/../a/notes.md', offset: 111 }, { file_path: 'a/notes.md', offset: 112 })
  same({ file_path: './notes.md', offset: 1 }, { file_path: 'notes.md', offset: 9_999 })
  differs({ file_path: '/f1.md' }, { file_path: '/f2.md' })
  // URLs: scheme/host/path kept, query sorted, tracking parameters dropped.
  same({ url: 'https://EXAMPLE.com/a?utm_source=x&b=2&fbclid=zz&a=1' }, { url: 'https://example.com/a?a=1&b=2' })
  differs({ url: 'https://example.com/a' }, { url: 'https://example.com/b' })
  // Commands: setup lines fall away, the worked-on line stays.
  same({ command: 'cd ~/p\nnode a.js' }, { command: 'node a.js' })
  differs({ command: 'node a.js' }, { command: 'node b.js' })
  // Tap coordinates are targets: another spot is another shape.
  differs({ x: 10, y: 20 }, { x: 30, y: 20 })
  // String length buckets and array shapes.
  differs({ body: 'short' }, { body: 'x'.repeat(100) })
  same({ todos: [{ text: 'a' }] }, { todos: [{ text: 'bb' }] })
  differs({ todos: [{ text: 'a' }] }, { todos: [{ text: 'a' }, { text: 'b' }] })
  assert.equal(typeof shapeOf({ a: 1 }), 'object')
})

test('similarityOf scores near-identical arguments high and different ones low', () => {
  assert.equal(similarityOf({ body: 'hello world' }, { body: 'hello world' }), 1)
  assert.ok(similarityOf({ body: 'hello world' }, { body: 'hello worle' }) >= 0.6)
  assert.ok(similarityOf({ body: 'hello world' }, { body: 'totally different text' }) < 0.6)
  // A different key set is not similar, however alike the shared values are.
  assert.ok(similarityOf({ a: 1 }, { a: 1, b: 2 }) < 0.6)
  // Coordinates are targets: a tap elsewhere is not a similar call.
  assert.ok(similarityOf({ x: 100, y: 200 }, { x: 101, y: 200 }) < 0.6)
})

test('classifyTool derives the class from metadata first, then the name, conservatively', () => {
  // Explicit metadata (definition readOnly / hints, phone _meta risk).
  assert.equal(classifyTool('mcp__claude__bridge_tasks', { readOnly: true }), 'READ')
  assert.equal(classifyTool('mcp__phone__screen_read', { risk: 'read' }), 'READ')
  assert.equal(classifyTool('mcp__phone__screen_tap', { risk: 'write' }), 'PHONE')
  assert.equal(classifyTool('mcp__phone__send_sms', { risk: 'sensitive' }), 'OUTWARD')
  assert.equal(classifyTool('mcp__x__delete_note', { risk: 'dangerous' }), 'OUTWARD')
  assert.equal(classifyTool('mcp__x__update_tasks', { readOnly: true }), 'READ')
  // Name heuristics when no metadata arrives.
  assert.equal(classifyTool('mcp__claude__bridge_tasks', undefined), 'READ')
  assert.equal(classifyTool('mcp__claude__bridge_report', undefined), 'OUTWARD')
  assert.equal(classifyTool('mcp__phone__screen_read', undefined), 'READ')
  assert.equal(classifyTool('mcp__phone__screen_tap', undefined), 'PHONE')
  assert.equal(classifyTool('mcp__x__update_tasks', undefined), 'WRITE')
  assert.equal(classifyTool('web_search', undefined), 'READ')
  assert.equal(classifyTool('terminal_send', undefined), 'OUTWARD')
  // Unknown tools default to WRITE (never READ): remote connectors often carry no readOnly hint,
  // so OUTWARD is reserved for destructive metadata and outward-sounding names.
  assert.equal(classifyTool('mcp__x__frobnicate', undefined), 'WRITE')
  assert.equal(classifyTool('frobnicate', undefined), 'WRITE')
  assert.equal(classifyTool('mcp__x__post_message', undefined), 'OUTWARD')
  assert.equal(classifyTool('mcp__x__search_docs', undefined), 'READ')
  // Local (Termux) MCP tools classify exactly like remote ones: unknown defaults WRITE, never READ.
  assert.equal(classifyTool('mcp__termux__frobnicate', undefined), 'WRITE')
  assert.equal(classifyTool('mcp__termux__run_python', undefined), 'WRITE')
  assert.equal(classifyTool('mcp__termux__list_notes', { annotations: { readOnlyHint: true } }), 'READ')
  // The limit table itself: strictest for outward, most lenient for reads.
  assert.equal(TOOL_LIMITS.OUTWARD.shapeWarnAt, 2)
  assert.equal(TOOL_LIMITS.OUTWARD.shapeLimit, 3)
  assert.equal(TOOL_LIMITS.OUTWARD.similarLimit, 3)
  assert.equal(TOOL_LIMITS.OUTWARD.outwardTurnLimit, 6)
  assert.equal(TOOL_LIMITS.WRITE.shapeLimit, 4)
  assert.equal(TOOL_LIMITS.READ.shapeLimit, 10)
  assert.equal(TOOL_LIMITS.PHONE.toolTurnLimit, 40)
  assert.equal(TOOL_LIMITS.OUTWARD.outwardWindowLimit, 4)
  assert.equal(SHAPE_WINDOW_MS, 300_000)
})

test('two servers with the same short tool name are counted separately (full name keys)', () => {
  let now = 0
  const g = new RepeatGuard(REPEAT_LIMIT, () => now)
  const a = i => { const r = g.check('s1', 'mcp__a__report', { body: `x${i}` }); now += 30_000; return r }
  const b = i => { const r = g.check('s1', 'mcp__b__report', { body: `y${i}` }); now += 30_000; return r }
  for (let i = 1; i <= TOOL_LIMITS.OUTWARD.shapeLimit; i++) {
    assert.equal(a(i), undefined, `a call ${i}`)
    assert.equal(b(i), undefined, `b call ${i}: the other server's calls are its own, not repeats`)
  }
  assert.match(a(TOOL_LIMITS.OUTWARD.shapeLimit + 1), /same call shape/)
  assert.match(b(TOOL_LIMITS.OUTWARD.shapeLimit + 1), /same call shape/)
})

test('a read-only MCP tool is not exempt from the shape counter', () => {
  const g = new RepeatGuard(REPEAT_LIMIT, () => 0)
  const tasks = i => g.inspect('s1', 'mcp__claude__bridge_tasks', { status: `s${i}` }, { readOnly: true })
  for (let i = 1; i <= TOOL_LIMITS.READ.shapeLimit; i++) {
    const verdict = tasks(i)
    assert.equal(verdict.deny, undefined, `call ${i}`)
    if (i === TOOL_LIMITS.READ.shapeWarnAt) assert.match(verdict.warn, /Loop warning/)
  }
  const why = tasks(TOOL_LIMITS.READ.shapeLimit + 1)
  assert.match(why.deny, /bridge_tasks/)
  assert.match(why.deny, /same call shape/)
})

// ── Time windows (dongu-korumasi.md §2.3): 60 s and 5 min. ─────────────────────────────────────

test('the same shape spread past the 60 s window still trips inside the 5 minute window', () => {
  let now = 0
  const g = new RepeatGuard(REPEAT_LIMIT, () => now)
  const update = i => g.check('s1', 'mcp__notes__update_note', { text: `kisa not ${i}` })
  for (let i = 1; i <= TOOL_LIMITS.WRITE.shapeLimit; i++) {
    assert.equal(update(i), undefined, `call ${i}`)
    now += SAME_TOOL_WINDOW_MS + 10_000 // 70 s apart: the 60 s window never holds two of them
  }
  const why = update(TOOL_LIMITS.WRITE.shapeLimit + 1)
  assert.match(why, /same call shape/, why)
})

test('the same shape spread past the 5 minute window starts over', () => {
  let now = 0
  const g = new RepeatGuard(REPEAT_LIMIT, () => now)
  const texts = ['alphaaaa111', 'zzqqwwxx22', 'mmmmmmmm33', 'pppppppp44', 'kkkkkkkk55']
  for (const text of texts) {
    assert.equal(g.check('s1', 'mcp__notes__update_note', { text }), undefined, text)
    now += SHAPE_WINDOW_MS + 1_000
  }
})

test('near-identical arguments trip the similar counter even when the shape flips length buckets', () => {
  const g = new RepeatGuard(REPEAT_LIMIT, () => 0)
  const short = 'm'.repeat(31) + 'x' // 32 chars: the short bucket
  const long = 'm'.repeat(31) + 'xy' // 33 chars: the next bucket, a near-identical text
  const update = i => g.check('s1', 'mcp__notes__update_note', { text: i % 2 ? short : long })
  for (let i = 1; i <= TOOL_LIMITS.WRITE.similarLimit; i++) assert.equal(update(i), undefined, `call ${i}`)
  const why = update(TOOL_LIMITS.WRITE.similarLimit + 1)
  assert.match(why, /update_note/)
  assert.match(why, /near-identical/, why)
  assert.match(why, /was not run/)
})

// ── Rotation: outward calls share one budget across tools (dongu-korumasi.md §2.3). ────────────

test('rotating outward tools trips the shared outward window budget, not each tool limit', () => {
  const g = new RepeatGuard(REPEAT_LIMIT, () => 0)
  const tools = ['mcp__x__send_alpha', 'mcp__x__send_beta', 'mcp__x__send_gamma']
  let why
  for (let i = 1; i <= TOOL_LIMITS.OUTWARD.outwardWindowLimit + 1; i++) {
    why = g.check('s1', tools[(i - 1) % tools.length], { [`seq${i}`]: i })
    if (i <= TOOL_LIMITS.OUTWARD.outwardWindowLimit) assert.equal(why, undefined, `call ${i}`)
  }
  assert.match(why, /outward/, why)
  assert.match(why, /was not run/)
})

test('outward calls trip the turn budget even when spread past the minute window', () => {
  let now = 0
  const g = new RepeatGuard(REPEAT_LIMIT, () => now)
  const tools = ['mcp__x__send_alpha', 'mcp__x__send_beta']
  let why
  for (let i = 1; i <= TOOL_LIMITS.OUTWARD.outwardTurnLimit + 1; i++) {
    why = g.check('s1', tools[(i - 1) % tools.length], { [`seq${i}`]: i })
    if (i <= TOOL_LIMITS.OUTWARD.outwardTurnLimit) assert.equal(why, undefined, `call ${i}`)
    now += SAME_TOOL_WINDOW_MS + 1_000
  }
  assert.match(why, /outward/, why)
  assert.match(why, /in this turn/, why)
})

test('phone screen taps are capped at forty in a turn instead of uncapped', () => {
  let now = 0
  const g = new RepeatGuard(REPEAT_LIMIT, () => now)
  const tap = i => g.check('s1', 'mcp__phone__screen_tap', { x: i * 10, y: 200 })
  for (let i = 1; i <= TOOL_LIMITS.PHONE.toolTurnLimit; i++) {
    assert.equal(tap(i), undefined, `tap ${i}`)
    now += 4_000 // a working pace: at most fifteen taps inside any minute
  }
  const why = tap(TOOL_LIMITS.PHONE.toolTurnLimit + 1)
  assert.match(why, /screen_tap/)
  assert.match(why, /41 times in this turn/, why)
  assert.match(why, /was not run/)
})

test('turn end clears shape, similar and outward counters together', () => {
  const g = new RepeatGuard(REPEAT_LIMIT, () => 0)
  const tools = ['mcp__x__send_alpha', 'mcp__x__send_beta', 'mcp__x__send_gamma']
  const cycle = label => {
    for (let i = 1; i <= TOOL_LIMITS.OUTWARD.outwardWindowLimit; i++) {
      assert.equal(g.check('s1', tools[(i - 1) % tools.length], { [`seq${i}`]: i }), undefined, `${label} call ${i}`)
    }
  }
  cycle('first turn')
  g.clear('s1')
  cycle('new turn')
})

// ── False-positive fixture: ordinary browsing/reading work must not trip anything. ─────────────

test('a normal browsing and reading sequence does not trip any counter', () => {
  let now = 0
  const g = new RepeatGuard(REPEAT_LIMIT, () => now)
  const sequence = [
    ['browser_open', { url: 'https://example.com/a' }],
    ['browser_read', {}],
    ['web_search', { query: 'tefas fon analizi' }],
    ['browser_open', { url: 'https://example.com/b' }],
    ['browser_read', {}],
    ['web_search', { query: 'altin gram fiyati bugun' }],
    ['web_fetch', { url: 'https://example.com/c' }],
    ['read', { file_path: '/sdcard/notes.md', offset: 1, limit: 40 }],
    ['bash', { command: 'ls /sdcard' }],
    ['mcp__phone__screen_read', {}],
    ['mcp__phone__screen_tap', { x: 120, y: 340 }],
    ['mcp__phone__screen_read', {}],
    ['agent', { description: 'pc tarama', prompt: 'dosyalari listele' }],
    ['agent', { description: 'cok daha uzun bir web tarama gorevi tanimi burada', prompt: 'sayfalari tek tek oku ve ozetle cikar ver bana lutfen' }],
  ]
  for (const [name, args] of sequence) {
    assert.equal(g.check('s1', name, args), undefined, `${name} ${JSON.stringify(args)}`)
    now += 2_000
  }
})

// ── Review fixtures: ordinary outward requests and hint-less remote connectors. ────────────────

test('sending the same message to two different people does not trip the outward limits', () => {
  const g = new RepeatGuard(REPEAT_LIMIT, () => 0)
  const send = (number, text) => g.check('s1', 'mcp__phone__send_sms', { number, text })
  assert.equal(send('+905320000001', 'Toplantı yarın onda, bekleriz.'), undefined)
  assert.equal(send('+905320000002', 'Toplantı yarın onda, bekleriz.'), undefined)
})

test('sending three invites does not trip the outward limits; a fourth similar one does', () => {
  const g = new RepeatGuard(REPEAT_LIMIT, () => 0)
  const send = (to, i) => g.check('s1', 'mcp__x__send_invite', { to, text: `davet no ${i}` })
  assert.equal(send('ayse@example.com', 1), undefined)
  assert.equal(send('ali@example.com', 2), undefined)
  assert.equal(send('veli@example.com', 3), undefined)
  assert.match(send('zeynep@example.com', 4), /same call shape/)
})

test('a hint-less remote read connector runs past the outward limits', () => {
  const g = new RepeatGuard(REPEAT_LIMIT, () => 0)
  const queries = ['tefas fon', 'altin fiyati', 'dolar kuru', 'hava durumu', 'sinema seans', 'tiyatro bilet', 'ucak bileti', 'otobus saatleri']
  for (const [i, query] of queries.entries()) {
    assert.equal(g.check('s1', 'mcp__x__search_docs', { query }), undefined, `search ${i + 1}`)
  }
})

test('an unknown remote tool is not held to outward limits; a posting one is', () => {
  const unknown = new RepeatGuard(REPEAT_LIMIT, () => 0)
  for (let i = 1; i <= TOOL_LIMITS.WRITE.toolWindowLimit; i++) {
    assert.equal(unknown.check('s1', 'mcp__x__frobnicate', { [`field${i}`]: i }), undefined, `frobnicate ${i}`)
  }
  const poster = new RepeatGuard(REPEAT_LIMIT, () => 0)
  const post = i => poster.check('s1', 'mcp__x__post_message', { text: `mesaj ${i}` })
  for (let i = 1; i <= TOOL_LIMITS.OUTWARD.shapeLimit; i++) assert.equal(post(i), undefined, `post ${i}`)
  assert.match(post(TOOL_LIMITS.OUTWARD.shapeLimit + 1), /post_message/)
  assert.match(post(TOOL_LIMITS.OUTWARD.shapeLimit + 2), /was not run/)
})

// ── Slice 4: on the first trip of a chain the user is asked (attended, ask mode) ───────────────
// The question goes through the existing ask_user_question channel (user-questions/request);
// "Bir kez devam" lets that one call run, a second trip of the same counter key hard-stops.
// Unattended runs and full approval never ask: they keep the refusal + loop-stop escalation.

function loopGuardHarness({ label = 'Bir kez devam', mode = 'answer', timeoutMs = 30, useService = false } = {}) {
  const handlers = new Map()
  const requests = []
  const state = { mode, label }
  const ctx = {
    on(name, fn) { if (!handlers.has(name)) handlers.set(name, []); handlers.get(name).push(fn) },
    get(name) {
      if (name === 'agents') return { list: () => [] }
      return undefined
    },
    tools: {},
    inject() {},
    effect() {},
    emit() {},
    waterfall: async (event, request) => {
      requests.push({ event, request })
      if (state.mode === 'never') return new Promise(() => {})
      const id = request.questions[0].id
      return { answers: [{ id, selected: state.mode === 'skip' ? [] : [state.label] }] }
    },
  }
  if (useService) {
    ctx.userQuestions = {
      ask: async request => {
        requests.push({ event: 'userQuestions.ask', request })
        const id = request.questions[0].id
        return { answers: [{ id, selected: [state.label] }] }
      },
    }
  }
  apply(ctx, { ledgerPath: join(mkdtempSync(join(tmpdir(), 'guard-loop-ask-')), 'budget.json'), loopGuardAskTimeoutMs: timeoutMs })
  const pre = handlers.get('tools/pre-execute').at(-1)
  // Several setups answer sdk-extensions/resolve; the guard's is the one that resolves this method.
  const permission = (handlers.get('sdk-extensions/resolve') ?? [])
    .map(h => { try { return h('android/session/permission') } catch { return undefined } })
    .find(f => typeof f === 'function')
  const agentFor = id => ({ session: { id, header: {} } })
  let nextCalls = 0
  const next = async () => { nextCalls++; return { kind: 'allow' } }
  const report = (id, i) => pre(
    { name: 'mcp__claude__bridge_report', arguments: { task_id: 't1', title: `rapor ${i}`, body: `GIZLI-METIN-${i}` }, agent: agentFor(id) },
    next,
  )
  const runReports = async (id, n = TOOL_LIMITS.OUTWARD.shapeLimit + 1) => {
    const out = []
    for (let i = 1; i <= n; i++) out.push(await report(id, i))
    return out
  }
  const fireTurnEnd = async id => {
    for (const h of handlers.get('session/event') ?? []) {
      try { await h({ id, header: {} }, { type: 'turn/end' }) } catch {}
    }
  }
  return { handlers, requests, state, pre, permission, report, runReports, fireTurnEnd, nextCalls: () => nextCalls }
}

test('guard trip carries tool, class, kind and count (never arguments)', () => {
  const g = new RepeatGuard(REPEAT_LIMIT, () => 0)
  const report = i => g.inspect('s1', 'mcp__claude__bridge_report', { task_id: 't1', title: `rapor ${i}`, body: `GIZLI-METIN-${i}` })
  for (let i = 1; i <= TOOL_LIMITS.OUTWARD.shapeLimit; i++) assert.equal(report(i).deny, undefined, `call ${i}`)
  const trip = report(TOOL_LIMITS.OUTWARD.shapeLimit + 1)
  assert.match(trip.deny, /same call shape/)
  assert.equal(trip.trip.tool, 'bridge_report')
  assert.equal(trip.trip.cls, 'OUTWARD')
  assert.equal(trip.trip.kind, 'shape')
  assert.equal(trip.trip.count, TOOL_LIMITS.OUTWARD.shapeLimit + 1)
  assert.doesNotMatch(JSON.stringify(trip.trip), /GIZLI-METIN/)
})

test('the first trip asks the loop question; "Bir kez devam" lets that one call run', async () => {
  const h = loopGuardHarness()
  const out = await h.runReports('chat')
  for (let i = 0; i < TOOL_LIMITS.OUTWARD.shapeLimit; i++) assert.notEqual(out[i].kind, 'deny', `call ${i + 1}`)
  assert.notEqual(out.at(-1).kind, 'deny', 'the continued call runs (reaches the approval path)')
  assert.equal(h.nextCalls(), TOOL_LIMITS.OUTWARD.shapeLimit + 1)
  assert.equal(h.requests.length, 1)
  const q = h.requests[0].request.questions[0]
  assert.match(q.question, /Clavent aynı işi tekrar ediyor/)
  assert.deepEqual(q.options.map(o => o.label), ['Durdur', 'Bir kez devam'], 'Durdur is the first (default) option')
  const shown = JSON.stringify(h.requests[0].request)
  assert.doesNotMatch(shown, /GIZLI-METIN/, 'the question never carries argument values')
})

test('continue via the userQuestions service lets the tripping call run', async () => {
  const h = loopGuardHarness({ useService: true })
  const out = await h.runReports('chat')
  assert.notEqual(out.at(-1).kind, 'deny', 'the continued call runs')
  assert.equal(h.requests.length, 1)
  assert.equal(h.requests[0].event, 'userQuestions.ask')
})

test('after one continue, a second trip of the same key hard-stops without asking again', async () => {
  const h = loopGuardHarness()
  await h.runReports('chat') // 1-3 run, 4th tripped and was continued
  const fifth = await h.report('chat', TOOL_LIMITS.OUTWARD.shapeLimit + 2)
  assert.equal(fifth.kind, 'deny')
  assert.match(fifth.reason, /kept repeating refused calls|stopped/)
  assert.equal(h.requests.length, 1, 'no second question')
  // The turn is loop-stopped: any other tool is refused with the loop wording too.
  const agent = { session: { id: 'chat', header: {} } }
  const other = await h.pre({ name: 'bash', arguments: { command: 'ls' }, agent }, async () => ({ kind: 'allow' }))
  assert.equal(other.kind, 'deny')
  assert.match(other.reason, /kept repeating refused calls/)
})

test('"Durdur" stops the tripping call and says why, without a second ask', async () => {
  const h = loopGuardHarness({ label: 'Durdur' })
  const out = await h.runReports('chat')
  const denied = out.at(-1)
  assert.equal(denied.kind, 'deny')
  assert.match(denied.reason, /same call shape/)
  assert.match(denied.reason, /Neden durdu/)
  assert.equal(h.nextCalls(), TOOL_LIMITS.OUTWARD.shapeLimit, 'the denied call never reached approval/execution')
  const fifth = await h.report('chat', TOOL_LIMITS.OUTWARD.shapeLimit + 2)
  assert.equal(fifth.kind, 'deny')
  assert.equal(h.requests.length, 1, 'a second trip is not asked again')
})

test('a skipped or unanswered loop question stops (default is Durdur)', async () => {
  const skipped = loopGuardHarness({ mode: 'skip' })
  const out = await skipped.runReports('chat')
  assert.equal(out.at(-1).kind, 'deny')
  assert.match(out.at(-1).reason, /Neden durdu/)

  const silent = loopGuardHarness({ mode: 'never' })
  const out2 = await silent.runReports('chat')
  assert.equal(out2.at(-1).kind, 'deny', 'no answer within the timeout stops the call')
  assert.equal(silent.requests.length, 1)
})

test('an unattended run stops without asking', async () => {
  const h = loopGuardHarness()
  const out = await h.runReports('auto_gorev1')
  assert.equal(out.at(-1).kind, 'deny')
  assert.match(out.at(-1).reason, /same call shape/)
  assert.match(out.at(-1).reason, /Neden durdu/)
  assert.equal(h.requests.length, 0, 'nobody is asked in an unattended run')
})

test('full approval never asks: the refusal stands silently, as today', async () => {
  const h = loopGuardHarness()
  h.permission({ sessionId: 'chat', preset: 'workspace-write', fullApproval: true })
  const out = await h.runReports('chat')
  assert.equal(out.at(-1).kind, 'deny')
  assert.match(out.at(-1).reason, /same call shape/)
  assert.match(out.at(-1).reason, /Neden durdu/)
  assert.equal(h.requests.length, 0, 'the loop question is not an approval card and full approval does not answer it')
})

// ── Slice 5: observability and per-turn cleanup ───────────────────────────────────────────────

test('a loop trip writes one engine log line with tool, class, kind and count — never arguments', async () => {
  const h = loopGuardHarness({ label: 'Durdur' })
  const lines = []
  const original = process.stderr.write.bind(process.stderr)
  process.stderr.write = (chunk, ...rest) => {
    lines.push(String(chunk))
    const cb = rest.at(-1)
    if (typeof cb === 'function') cb()
    return true
  }
  try {
    await h.runReports('chat')
  } finally {
    process.stderr.write = original
  }
  const tripLines = lines.filter(l => l.includes('loop trip:'))
  assert.equal(tripLines.length, 1, tripLines.join('\n'))
  assert.match(tripLines[0], /tool=bridge_report/)
  assert.match(tripLines[0], /class=OUTWARD/)
  assert.match(tripLines[0], /kind=shape/)
  assert.match(tripLines[0], /count=4/)
  assert.ok(lines.every(l => !l.includes('GIZLI-METIN')), 'no argument values in any log line')
})

test('asked state is per counter key and clears with the turn', () => {
  const g = new RepeatGuard(REPEAT_LIMIT, () => 0)
  const report = i => g.inspect('s1', 'mcp__claude__bridge_report', { task_id: 't1', body: `b${i}` })
  for (let i = 1; i <= TOOL_LIMITS.OUTWARD.shapeLimit; i++) assert.equal(report(i).deny, undefined, `call ${i}`)
  const { trip } = report(TOOL_LIMITS.OUTWARD.shapeLimit + 1)
  assert.ok(trip, 'the trip is structured')
  assert.equal(g.hasAsked('s1', trip.askKey), false)
  g.markAsked('s1', trip.askKey)
  assert.equal(g.hasAsked('s1', trip.askKey), true)
  assert.equal(g.grantContinue('s1', trip), true)
  // Second trip of the asked key: hard stop, the turn closes as a loop.
  assert.match(report(TOOL_LIMITS.OUTWARD.shapeLimit + 2).deny, /kept repeating refused calls/)
  g.clear('s1')
  assert.equal(g.hasAsked('s1', trip.askKey), false, 'a new turn starts over')
  assert.equal(report(1).deny, undefined)
})

test('counters and the asked state reset at turn end, so the next turn asks again', async () => {
  const h = loopGuardHarness({ label: 'Durdur' })
  const first = await h.runReports('chat')
  assert.equal(first.at(-1).kind, 'deny')
  assert.equal(h.requests.length, 1)
  await h.fireTurnEnd('chat')
  h.state.label = 'Bir kez devam'
  const second = await h.runReports('chat')
  assert.notEqual(second.at(-1).kind, 'deny', 'the new turn\'s first trip is asked and continued')
  assert.equal(h.requests.length, 2)
})

// ── Parametric agent limits (Settings › Agent limits): sanitize, clamp, per-session honouring ───

test('sanitizeGuardLimits returns today\'s defaults when limits are absent or not an object', () => {
  for (const raw of [undefined, null, 'limits', 42, []]) {
    const out = sanitizeGuardLimits(raw)
    assert.deepEqual({ READ: out.READ, WRITE: out.WRITE, OUTWARD: out.OUTWARD, PHONE: out.PHONE },
      { READ: TOOL_LIMITS.READ, WRITE: TOOL_LIMITS.WRITE, OUTWARD: TOOL_LIMITS.OUTWARD, PHONE: TOOL_LIMITS.PHONE }, `raw=${String(raw)}`)
    assert.equal(out.stepLimit, STEP_LIMIT)
    assert.equal(out.loopContinueTimeoutSec, 60)
  }
})

test('sanitizeGuardLimits clamps every knob to its hard range and floors fractions', () => {
  const out = sanitizeGuardLimits({
    phone: { toolTurnLimit: 9999, shapeLimit: 0, similarLimit: 12.9, toolWindowLimit: -3 },
    outward: { shapeLimit: 99, similarLimit: 99, toolWindowLimit: 99, toolTurnLimit: 99, outwardWindowLimit: 99, outwardTurnLimit: 99 },
    read: { toolTurnLimit: 9999 },
    stepLimit: 99999,
    loopContinueTimeoutSec: 99999,
  })
  assert.equal(out.PHONE.toolTurnLimit, LIMIT_RANGES.PHONE.toolTurnLimit[1])
  assert.equal(out.PHONE.shapeLimit, LIMIT_RANGES.PHONE.shapeLimit[0])
  assert.equal(out.PHONE.similarLimit, 12)
  assert.equal(out.PHONE.toolWindowLimit, LIMIT_RANGES.PHONE.toolWindowLimit[0])
  // OUTWARD can never be loosened past about twice today's value.
  assert.equal(out.OUTWARD.shapeLimit, LIMIT_RANGES.OUTWARD.shapeLimit[1])
  assert.equal(out.OUTWARD.similarLimit, LIMIT_RANGES.OUTWARD.similarLimit[1])
  assert.equal(out.OUTWARD.toolWindowLimit, LIMIT_RANGES.OUTWARD.toolWindowLimit[1])
  assert.equal(out.OUTWARD.toolTurnLimit, LIMIT_RANGES.OUTWARD.toolTurnLimit[1])
  assert.equal(out.OUTWARD.outwardWindowLimit, LIMIT_RANGES.OUTWARD.outwardWindowLimit[1])
  assert.equal(out.OUTWARD.outwardTurnLimit, LIMIT_RANGES.OUTWARD.outwardTurnLimit[1])
  assert.equal(out.READ.toolTurnLimit, LIMIT_RANGES.READ.toolTurnLimit[1])
  assert.equal(out.stepLimit, LIMIT_RANGES.stepLimit[1])
  assert.equal(out.loopContinueTimeoutSec, LIMIT_RANGES.loopContinueTimeoutSec[1])
})

test('sanitizeGuardLimits ignores unknown keys and unusable values', () => {
  const out = sanitizeGuardLimits({
    phone: { toolTurnLimit: 'many', bogusKnob: 5 },
    hardline: { shapeLimit: 999 },
    whatever: 1,
  })
  assert.equal(out.PHONE.toolTurnLimit, TOOL_LIMITS.PHONE.toolTurnLimit, 'a non-number falls back to the default')
  assert.equal('bogusKnob' in out.PHONE, false)
  assert.equal('hardline' in out, false)
  assert.equal('whatever' in out, false)
  // The shape warning tracks a lowered shape limit: it warns on the last allowed call, never past it.
  assert.ok(sanitizeGuardLimits({ write: { shapeLimit: 1 } }).WRITE.shapeWarnAt <= 1)
  assert.equal(sanitizeGuardLimits({ phone: { shapeLimit: 2 } }).PHONE.shapeWarnAt, null, 'phone tools stay warning-free')
})

test('a custom PHONE turn limit is honoured for that session only', () => {
  const g = new RepeatGuard(REPEAT_LIMIT, () => 0)
  g.setSessionLimits('s1', { phone: { toolTurnLimit: 10 } })
  const tap = (session, i) => g.inspect(session, 'mcp__phone__screen_tap', { x: i * 10, y: 20 })
  for (let i = 1; i <= 10; i++) assert.equal(tap('s1', i).deny, undefined, `tap ${i}`)
  assert.match(tap('s1', 11).deny, /called 11 times in this turn/)
  // Another session without limits keeps the default PHONE budget (40 per turn).
  for (let i = 1; i <= 11; i++) assert.equal(tap('s2', i).deny, undefined, `default-session tap ${i}`)
  // Clearing the turn drops the custom limits with the counters.
  g.clear('s1')
  for (let i = 1; i <= 11; i++) assert.equal(tap('s1', i).deny, undefined, `after-clear tap ${i}`)
})

test('a custom step limit is honoured', () => {
  const g = new RepeatGuard(REPEAT_LIMIT, () => 0)
  g.setSessionLimits('s1', { stepLimit: 30 })
  for (let i = 1; i <= 29; i++) assert.equal(g.check('s1', 'bash', { command: `echo ${i}` }), undefined, `step ${i}`)
  assert.match(g.check('s1', 'bash', { command: 'echo son' }), /step budget \(30 tool calls\)/)
})

test('the loop-continue timeout rides the session limits; unset falls back to config/default', () => {
  const g = new RepeatGuard(REPEAT_LIMIT, () => 0)
  assert.equal(g.loopContinueTimeoutMs('s1'), undefined)
  g.setSessionLimits('s1', { loopContinueTimeoutSec: 42 })
  assert.equal(g.loopContinueTimeoutMs('s1'), 42_000)
  g.setSessionLimits('s1', undefined)
  assert.equal(g.loopContinueTimeoutMs('s1'), undefined, 'absent limits restore the fallbacks')
})

test('sanitizeGuardLimits carries the subagent caps: defaults 3/4, hard-clamped, fractions floored', () => {
  const dflt = sanitizeGuardLimits(undefined)
  assert.equal(dflt.subagentMaxDepth, 3)
  assert.equal(dflt.subagentMaxParallel, 4)
  const clamped = sanitizeGuardLimits({ subagentMaxDepth: 99, subagentMaxParallel: 0 })
  assert.equal(clamped.subagentMaxDepth, LIMIT_RANGES.subagentMaxDepth[1])
  assert.equal(clamped.subagentMaxParallel, LIMIT_RANGES.subagentMaxParallel[0])
  assert.equal(sanitizeGuardLimits({ subagentMaxDepth: 2.9, subagentMaxParallel: 'x' }).subagentMaxDepth, 2)
  assert.equal(sanitizeGuardLimits({ subagentMaxParallel: 'x' }).subagentMaxParallel, 4)
})

test('RepeatGuard exposes one session subagent caps, defaults when unset', () => {
  const g = new RepeatGuard()
  assert.deepEqual(g.subagentCaps('s'), { maxDepth: 3, maxParallel: 4 })
  g.setSessionLimits('s', { subagentMaxDepth: 2, subagentMaxParallel: 6 })
  assert.deepEqual(g.subagentCaps('s'), { maxDepth: 2, maxParallel: 6 })
  g.setSessionLimits('s', undefined)
  assert.deepEqual(g.subagentCaps('s'), { maxDepth: 3, maxParallel: 4 })
})

test('limits sent with android/session/permission trip at the custom outward shape limit', async () => {
  const h = loopGuardHarness({ label: 'Durdur' })
  h.permission({ sessionId: 'chat', preset: 'workspace-write', limits: { outward: { shapeLimit: 2 } } })
  const out = []
  for (let i = 1; i <= 3; i++) out.push(await h.report('chat', i))
  assert.notEqual(out[0].kind, 'deny')
  assert.notEqual(out[1].kind, 'deny')
  assert.equal(out[2].kind, 'deny', 'the third same-shape outward call is refused at the custom limit')
  assert.match(out[2].reason, /same call shape/)
})

// ── Proven work is not a loop (ADR-0084) ────────────────────────────────────────────────────────
const ADD = 'mcp__phone__calendar_add'
const lesson = i => ({ title: `Lesson ${i}`, start: `2027-01-${String(i).padStart(2, '0')} 09:00` })

test('changes the phone proved, each another one, are progress: only the tool budgets end them', () => {
  let now = 0
  const g = new RepeatGuard(REPEAT_LIMIT, () => now)
  for (let i = 1; i <= TOOL_LIMITS.PHONE.toolTurnLimit; i++) {
    now += 5_000
    assert.equal(g.check('s1', ADD, lesson(i)), undefined, `event ${i}`)
    g.proven('s1', ADD, lesson(i))
  }
  assert.equal(g.inspect('s1', ADD, lesson(41)).trip.kind, 'tool', 'the budget of the turn stays')

  const fast = new RepeatGuard(REPEAT_LIMIT, () => 0)
  for (let i = 1; i <= TOOL_LIMITS.PHONE.toolWindowLimit; i++) {
    assert.equal(fast.check('s1', ADD, lesson(i)), undefined, `event ${i}`)
    fast.proven('s1', ADD, lesson(i))
  }
  assert.equal(fast.inspect('s1', ADD, lesson(21)).trip.kind, 'tool', 'and so does the budget of a minute')
})

test('what nothing proved still counts as the same try again', () => {
  const g = new RepeatGuard()
  for (let i = 1; i <= TOOL_LIMITS.PHONE.shapeLimit; i++) {
    assert.equal(g.check('s1', ADD, lesson(i)), undefined)
    if (i <= 3) g.proven('s1', ADD, lesson(i))
  }
  for (let i = 9; i <= 11; i++) assert.equal(g.check('s1', ADD, lesson(i)), undefined, 'the three proven ones do not count')
  assert.equal(g.inspect('s1', ADD, lesson(12)).trip.kind, 'shape')
})

test('proof does not make the same call a new one, and loosens nothing that leaves the phone', () => {
  const g = new RepeatGuard()
  for (let i = 1; i < REPEAT_LIMIT; i++) { assert.equal(g.check('s1', ADD, lesson(1)), undefined); g.proven('s1', ADD, lesson(1)) }
  assert.equal(g.inspect('s1', ADD, lesson(1)).trip.kind, 'identical')

  const sms = i => ['s2', 'mcp__phone__send_sms', { number: '1', text: `hello number ${i}` }]
  for (let i = 1; i <= TOOL_LIMITS.OUTWARD.shapeLimit; i++) { assert.equal(g.check(...sms(i)), undefined); g.proven(...sms(i)) }
  assert.match(g.check(...sms(4)), /was not run/)
  g.proven('unknown session', ADD, lesson(1))
})

test('scrolling on with the same arguments is not a loop until the read limit', () => {
  const scrolls = [
    ['mcp__phone__screen_do', { steps: [{ action: 'scroll', direction: 'down' }, { action: 'scroll', direction: 'down' }] }],
    ['mcp__phone__screen_scroll', { direction: 'down' }],
  ]
  for (const [name, args] of scrolls) {
    const g = new RepeatGuard()
    for (let i = 1; i < READ_SAME_LIMIT; i++) assert.equal(g.check('s1', name, args), undefined)
    assert.match(g.check('s1', name, args), /times in this turn/)
  }
})

test('a series that does more than scroll keeps the action limit', () => {
  const g = new RepeatGuard()
  const args = { steps: [{ action: 'scroll', direction: 'down' }, { action: 'tap', target: 'Pil' }] }
  for (let i = 1; i < REPEAT_LIMIT; i++) assert.equal(g.check('s1', 'mcp__phone__screen_do', args), undefined)
  assert.match(g.check('s1', 'mcp__phone__screen_do', args), /same arguments 3 times/)
  assert.match(g.check('s2', 'mcp__phone__screen_do', { steps: [] }) ?? 'ok', /ok/)
})
