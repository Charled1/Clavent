// R24 (Mika report 2026-12-04, loop guard): a phone read that failed only because the connection to the app dropped
// (the app's phone-mcp restarting, a reset socket) is tried again after a short, growing wait. Writes never are: their
// result is unknown and only the app's repeat card may run them again (ADR-0040).
//   node --test engine/test/read-retry.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { isTransportFailure, withReadRetry, RETRY_DELAYS_MS } from '../packages/plugin-guard/read-retry.js'

const ok = { content: [{ type: 'text', text: 'screen' }] }
const dropped = message => ({ isError: true, content: [{ type: 'text', text: `Error: ${message}` }], error: { message, info: { name: 'TypeError' } } })
const toolFailed = { isError: true, content: [{ type: 'text', text: 'Tool failed: no window\n\neffect: FAILED' }] }

test('connection failures are transport failures; a tool that answered with a failure is not', () => {
  assert.equal(isTransportFailure(dropped('fetch failed')), true)
  assert.equal(isTransportFailure(dropped('connect ECONNREFUSED 127.0.0.1:8765')), true)
  assert.equal(isTransportFailure(dropped('socket hang up')), true)
  assert.equal(isTransportFailure(toolFailed), false)
  assert.equal(isTransportFailure({ ...dropped('network error'), _meta: { effect: 'FAILED' } }), false)
  assert.equal(isTransportFailure(ok), false)
})

test('a read is tried again after growing waits until it goes through', async () => {
  const waits = []
  const answers = [dropped('fetch failed'), dropped('fetch failed'), ok]
  let calls = 0
  const r = await withReadRetry(async () => answers[calls++], { read: true, sleep: async ms => { waits.push(ms); return true } })
  assert.equal(r, ok)
  assert.equal(calls, 3)
  assert.deepEqual(waits, RETRY_DELAYS_MS.slice(0, 2))
})

test('after the last wait the failure is returned, saying it was tried again', async () => {
  let calls = 0
  const r = await withReadRetry(async () => { calls++; return dropped('fetch failed') }, { read: true, sleep: async () => true })
  assert.equal(calls, RETRY_DELAYS_MS.length + 1)
  assert.equal(r.isError, true)
  assert.match(r.content.at(-1).text, /tried again 3 times/)
})

test('writes, tool failures and a stopped turn are never tried again', async () => {
  let calls = 0
  const once = result => async () => { calls++; return result }
  await withReadRetry(once(dropped('fetch failed')), { read: false, sleep: async () => true })
  await withReadRetry(once(toolFailed), { read: true, sleep: async () => true })
  await withReadRetry(once(dropped('fetch failed')), { read: true, sleep: async () => false })
  assert.equal(calls, 3)
})
