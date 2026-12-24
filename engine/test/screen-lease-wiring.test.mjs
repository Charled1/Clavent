// E5: plugin-guard takes the screen lease after an allow, waits a second session, frees it at turn end.
//   node --test engine/test/screen-lease-wiring.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { apply } from '../packages/plugin-guard/index.js'

function fakeCtx() {
  const handlers = new Map()
  const groups = { screen_tap: 'screen', notif_list: 'notify' }
  const ctx = {
    on(name, fn) { if (!handlers.has(name)) handlers.set(name, []); handlers.get(name).push(fn) },
    get(name) {
      if (name === 'androidBridge') return { descriptorOf: n => groups[n] === undefined ? undefined : { group: groups[n], risk: 'low' } }
      if (name === 'agents') return { list: () => [] }
      return undefined
    },
    tools: {},
    inject() {},
    effect() {},
    emit() {},
  }
  return { ctx, handlers }
}

const agent = id => ({ session: { id, header: {} } })
const settled = async p => { let v = 'pending'; p.then(x => { v = x }); for (let i = 0; i < 5; i++) await new Promise(r => setImmediate(r)); return v }

test('a second session waits for the screen until the first one\'s turn ends; other tools do not wait', async t => {
  const { ctx, handlers } = fakeCtx()
  apply(ctx, { ledgerPath: join(mkdtempSync(join(tmpdir(), 'lease-')), 'budget.json') })
  t.after(() => {
    for (const fn of handlers.get('session/event')) fn({ id: 'auto-1', header: {} }, { type: 'turn/end', data: {} })
  })
  const pre = handlers.get('tools/pre-execute').at(-1)
  const allow = async () => ({ kind: 'allow' })
  const call = (name, id) => pre({ name, arguments: {}, agent: agent(id) }, allow)

  assert.deepEqual(await call('screen_tap', 'chat'), { kind: 'allow' })
  const task = call('screen_tap', 'auto-1')
  assert.equal(await settled(task), 'pending')
  assert.deepEqual(await call('notif_list', 'auto-1'), { kind: 'allow' })

  for (const fn of handlers.get('session/event')) fn({ id: 'chat', header: {} }, { type: 'turn/end', data: {} })
  assert.deepEqual(await task, { kind: 'allow' })
})

test('a refused screen call never takes the screen', async t => {
  const { ctx, handlers } = fakeCtx()
  apply(ctx, { ledgerPath: join(mkdtempSync(join(tmpdir(), 'lease-')), 'budget.json') })
  t.after(() => {
    for (const fn of handlers.get('session/event')) fn({ id: 'auto-1', header: {} }, { type: 'turn/end', data: {} })
  })
  const pre = handlers.get('tools/pre-execute').at(-1)
  const deny = async () => ({ kind: 'deny', reason: 'no' })
  assert.equal((await pre({ name: 'screen_tap', arguments: {}, agent: agent('chat') }, deny)).kind, 'deny')
  assert.deepEqual(await pre({ name: 'screen_tap', arguments: {}, agent: agent('auto-1') }, async () => ({ kind: 'allow' })), { kind: 'allow' })
})
