// The verdict on a phone result reaches the loop guard (ADR-0084): proven changes are steps forward, the rest is counted.
//   node --test engine/test/proven-work-wiring.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { apply } from '../packages/plugin-guard/index.js'

const GROUPS = { calendar_add: 'calendar', screen_type: 'screen', screen_tap: 'screen' }

/** How many of `count` different calls of one phone tool run when each is answered with `verdict`. */
async function runsOf(tool, verdict, { count = 12, body = i => `Added Lesson ${i}` } = {}) {
  const handlers = new Map()
  const ctx = {
    on(name, fn) { if (!handlers.has(name)) handlers.set(name, []); handlers.get(name).push(fn) },
    get(name) {
      if (name === 'androidBridge') return { descriptorOf: n => { const group = GROUPS[n.replace('mcp__phone__', '')]; return group && { group, risk: 'write' } } }
      if (name === 'agents') return { list: () => [] }
      return undefined
    },
    tools: {}, inject() {}, effect() {}, emit() {},
  }
  apply(ctx, { ledgerPath: join(mkdtempSync(join(tmpdir(), 'proven-')), 'budget.json') })
  const [pre, post] = ['tools/pre-execute', 'tools/post-execute'].map(name => handlers.get(name).at(-1))
  // A scheduled run: nobody is asked whether to go on.
  const agent = { session: { id: 'auto-1', header: {} } }
  let ran = 0
  for (let i = 0; i < count; i++) {
    const exec = { name: `mcp__phone__${tool}`, arguments: { text: `Lesson ${i}`, start: `2027-01-${10 + i} 09:00` }, agent }
    if ((await pre(exec, async () => ({ kind: 'allow' }))).kind !== 'allow') break
    ran++
    const result = { content: [{ type: 'text', text: `${body(i)}\n\n${verdict}` }] }
    await post(exec, result, async () => result)
  }
  for (const fn of handlers.get('session/event')) fn(agent.session, { type: 'turn/end', data: {} })
  return ran
}

test('twelve events that were read back all run', async () => {
  assert.equal(await runsOf('calendar_add', 'effect: CHANGED, verification: VERIFIED'), 12)
})

test('a change nothing proved, and one that did not happen, count as before', async () => {
  for (const verdict of ['effect: CHANGED', 'effect: CHANGED, verification: UNVERIFIED', 'effect: NO_CHANGE, verification: VERIFIED', 'effect: FAILED']) {
    assert.equal(await runsOf('calendar_add', verdict), 8, verdict)
  }
})

test('the screen is no proof of progress: the text is in the field, the work may still be stuck', async () => {
  assert.equal(await runsOf('screen_type', 'effect: CHANGED, verification: VERIFIED'), 8)
})

// 2026-12-22: the ninth tap within five minutes was refused in any job, wherever the taps had led.
const showing = name => `Tapped.\n<untrusted source="screen">\n[e1] TextView "The page about ${name}" @1,2\n[e2] Button "Back" @3,4\n[e3] Button "Next" @5,6\n</untrusted>`
const letter = i => String.fromCharCode(65 + i).repeat(3)

test('taps that each bring a new screen all run', async () => {
  for (const verdict of ['effect: CHANGED', 'effect: SWITCHED_APP']) assert.equal(await runsOf('screen_tap', verdict, { body: i => showing(letter(i)) }), 12, verdict)
})

test('going round between two screens, a clock that moves on and a tap without a screen are still a loop', async () => {
  // The two screens are new once each, so they are not counted; every later visit is.
  assert.equal(await runsOf('screen_tap', 'effect: CHANGED', { count: 14, body: i => showing(letter(i % 2)) }), 10)
  assert.equal(await runsOf('screen_tap', 'effect: CHANGED', { count: 14, body: i => showing(`12:${10 + i}`) }), 9)
  assert.equal(await runsOf('screen_tap', 'effect: CHANGED', { count: 14, body: () => 'Tapped.' }), 8)
  assert.equal(await runsOf('screen_tap', 'effect: NO_CHANGE', { count: 14, body: i => showing(letter(i)) }), 8)
})
