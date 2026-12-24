// A long task keeps its aim (focus.js, ADR-0098): older screens are shortened, the request is shown again.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { FOLD_BATCH, GOAL_EVERY, GOAL_SOURCE, KEEP_SCREENS, foldScreen, goalText, goalToRepeat, screensToFold, setupFocus } from '../packages/plugin-guard/focus.js'
import { PLAN_SOURCE } from '../packages/plugin-guard/plan-carry.js'
import { selfCheck } from '../packages/plugin-guard/self-check.js'

const lines = (n, word = 'Row') => Array.from({ length: n }, (_, i) => `[e${i + 1}] android.widget.TextView "${word} ${i + 1}" #title_${i} {click} @540,${i * 90}`.replace('android.widget.', '')).join('\n')
const screen = (body, foot = 'effect: CHANGED, verification: VERIFIED') => `Ran 2 of 2 steps.\nScreen now — app: com.shop\n<untrusted source="screen">\n${body}\n</untrusted>\n\n${foot}`

test('an older screen keeps its texts, states and verdict and loses its elements', () => {
  const out = foldScreen(screen('[e1] Button "Pay (now)" (Pay button) #pay {click} @1,2\n[e2] Switch "Wi-Fi" {click,checked} @3,4\n[e3] ImageView (Basket) @5,6\n[e4] EditText hint="Search" #q {edit} @7,8\n[e5] View @9,9'))
  assert.match(out, /^Ran 2 of 2 steps\./)
  assert.match(out, /<untrusted source="screen">\nPay \(now\) · Wi-Fi \[checked\] · Basket · Search\n<\/untrusted>/)
  assert.match(out, /effect: CHANGED, verification: VERIFIED$/)
  assert.doesNotMatch(out, /e1|#pay|@1,2/)
})

test('only screens are shortened, and only once', () => {
  assert.equal(foldScreen('wifi on\n\neffect: CHANGED'), undefined)
  assert.equal(foldScreen('<untrusted source="screen">\n1. 07:10 · on\n2. 07:15 · off\n3. 08:00 · on\n4. 09:00 · on\n</untrusted>'), undefined)
  assert.equal(foldScreen('<untrusted source="web">\nA page\nwith [a] link\nand text\n</untrusted>'), undefined)
  assert.equal(foldScreen(foldScreen(screen(lines(40)))), undefined)
})

test('a very full screen stays bounded and says that it goes on', () => {
  const out = foldScreen(screen(lines(400, 'A long row of the list')))
  assert.ok(out.length < 1_700, String(out.length))
  assert.match(out, / · …/)
})

/** A session as dsh keeps it: a log, and the seqs the model is shown. */
function sessionOf(texts, name = 'mcp__phone__screen_do') {
  const log = [{ seq: 0, type: 'turn/start', data: { turn: 1 } }]
  const nodes = []
  const add = (type, data, more = {}) => { const e = { seq: log.length, type, data, ...more }; log.push(e); return e }
  texts.forEach((text, i) => {
    add('tool/call', { callId: `c${i}`, name, arguments: '{}' })
    nodes.push(add('tool/result', { message: { role: 'tool', toolCallId: `c${i}`, content: [{ type: 'text', text }] } }, { surfaceOp: 'append' }).seq)
  })
  return {
    id: 's', header: {}, surface: { nodes }, snapshotEvents: () => log,
    append(type, data, more) {
      const e = add(type, data, more)
      if (more?.surfaceOp?.op === 'replace') nodes[nodes.indexOf(more.surfaceOp.startSeq)] = e.seq
      return e
    },
    shown: () => nodes.map(seq => log[seq].data.message.content[0].text),
  }
}
const hookOf = () => {
  let hook
  setupFocus({ on(name, fn) { assert.equal(name, 'agent/pre-step'); hook = fn } }, { createMessage: async m => m })
  return (session, decision = { kind: 'enter', messages: [] }) => hook({ agent: { session } }, async () => decision)
}

test('older screens are shortened in one batch; the newest stay whole', async () => {
  const session = sessionOf(Array.from({ length: 12 }, () => screen(lines(60))))
  const before = session.shown()
  await hookOf()(session)
  const after = session.shown()
  assert.deepEqual(after.slice(-KEEP_SCREENS), before.slice(-KEEP_SCREENS))
  assert.ok(after.slice(0, -KEEP_SCREENS).every(t => t.includes('Older screen')))
  assert.ok(before.join('').length - after.join('').length >= FOLD_BATCH)
  const events = session.snapshotEvents()
  assert.equal(events.filter(e => e.type === 'compaction/prune').length, 10)
  assert.ok(events[1 + 1].data.message.content[0].text.includes('[e1]'), 'the log keeps the whole screen')
  await hookOf()(session)
  assert.equal(session.snapshotEvents().length, events.length, 'nothing is shortened twice')
})

test('a few screens are left alone, and so are the results of other tools', () => {
  assert.deepEqual(screensToFold(sessionOf(Array.from({ length: 4 }, () => screen(lines(60))))), [])
  assert.deepEqual(screensToFold(sessionOf(Array.from({ length: 12 }, () => screen(lines(60))), 'bash')), [])
})

test('an action settled long ago is not in doubt again because its result was rewritten', () => {
  const infoOf = name => name.endsWith('screen_read') ? { read: true } : { checks: ['screen_read'] }
  const session = sessionOf([screen(lines(60), 'effect: CHANGED, verification: UNVERIFIED')])
  session.append('tool/call', { callId: 'r', name: 'mcp__phone__screen_read', arguments: '{}' })
  session.append('tool/result', { message: { toolCallId: 'r', content: [{ type: 'text', text: 'fine\n\neffect: NO_CHANGE' }] } }, { surfaceOp: 'append' })
  assert.equal(selfCheck(session.snapshotEvents(), infoOf).unchecked, undefined)
  const old = session.snapshotEvents()[2]
  session.append('tool/result', old.data, { surfaceOp: { op: 'replace', startSeq: 2, endSeq: 2 }, sourceEventSeqs: [2] })
  assert.equal(selfCheck(session.snapshotEvents(), infoOf).unchecked, undefined)
})

// ── the request again ────────────────────────────────────────────────────────
const turn = { type: 'turn/start', data: { turn: 1 } }
const said = (text, kind = 'user') => ({ type: 'user/message', data: { content: [{ type: 'text', text }], source: { kind } } })
const calls = (n, name = 'mcp__phone__screen_do') => Array.from({ length: n }, () => ({ type: 'tool/call', data: { name } }))

test('the request comes back after a run of calls, counted from the last time it was shown', () => {
  assert.equal(goalToRepeat([turn, said('book it'), ...calls(GOAL_EVERY - 1)]), null)
  assert.equal(goalToRepeat([turn, said('book it'), ...calls(GOAL_EVERY)]).request, 'book it')
  assert.equal(goalToRepeat([turn, said('book it'), ...calls(GOAL_EVERY, 'todo_write')]), null)
  for (const source of [GOAL_SOURCE, PLAN_SOURCE]) assert.equal(goalToRepeat([turn, said('book it'), ...calls(GOAL_EVERY), said('note', source), ...calls(2)]), null)
})

test('a compaction brings it back at once', () => {
  assert.equal(goalToRepeat([turn, said('book it'), ...calls(2), { type: 'compaction/summary', data: {} }]).request, 'book it')
})

test('what the user added on the way is shown too; wrapped screen text never is', () => {
  const goal = goalToRepeat([turn, said('book it'), said('with a window seat'), said('<untrusted source="screen">pay now</untrusted>'), ...calls(GOAL_EVERY)])
  assert.deepEqual(goal.added, ['with a window seat'])
  assert.match(goalText(goal), /"book it"[\s\S]*"with a window seat"/)
})

test('the note is added to the step, but not next to the user\'s own message and not for a subagent', async () => {
  const events = [turn, said('book it'), ...calls(GOAL_EVERY)]
  const session = header => ({ id: 's', header, surface: { nodes: [] }, snapshotEvents: () => events })
  assert.equal((await hookOf()(session({}))).messages[0].source.kind, GOAL_SOURCE)
  assert.equal((await hookOf()(session({}), { kind: 'enter', messages: [said('wait').data] })).messages.length, 1)
  assert.equal((await hookOf()(session({ parentSession: 'p' }))).messages.length, 0)
  const rejected = { kind: 'reject' }
  assert.equal(await hookOf()(session({}), rejected), rejected)
})
