// E5 screen lease (plugin-guard/screen-lease.js): one root session drives the phone screen at a time.
// Pure; needs no built stage:  node --test engine/test/screen-lease.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { ScreenLease, isScreenTool, SCREEN_BUSY } from '../packages/plugin-guard/screen-lease.js'

function clock() {
  let t = 0
  let seq = 0
  const timers = new Map()
  return {
    now: () => t,
    setTimer: (fn, ms) => { const id = ++seq; timers.set(id, { at: t + ms, fn }); return id },
    clearTimer: id => { timers.delete(id) },
    async advance(ms) {
      const end = t + ms
      for (;;) {
        const due = [...timers.entries()].filter(([, v]) => v.at <= end).sort((a, b) => a[1].at - b[1].at)[0]
        if (due === undefined) break
        timers.delete(due[0])
        t = due[1].at
        due[1].fn()
        await new Promise(r => setImmediate(r))
      }
      t = end
      await new Promise(r => setImmediate(r))
    },
  }
}

const lease = c => new ScreenLease({ now: c.now, setTimer: c.setTimer, clearTimer: c.clearTimer })
const settled = async p => { let v = 'pending'; p.then(x => { v = x }); await new Promise(r => setImmediate(r)); return v }

test('a free screen is taken at once, and again by its owner', async () => {
  const l = lease(clock())
  assert.equal(await l.acquire('a'), 'ok')
  assert.equal(await l.acquire('a'), 'ok')
  assert.equal(l.owner, 'a')
})

test('another session waits until the owner releases', async () => {
  const l = lease(clock())
  await l.acquire('a')
  let waited = 0
  const b = l.acquire('b', { onWait: n => { waited = n } })
  assert.equal(await settled(b), 'pending')
  assert.equal(waited, 1)
  l.release('a')
  assert.equal(await b, 'ok')
  assert.equal(l.owner, 'b')
})

test('90 s without a screen call frees the screen; a touch extends it', async () => {
  const c = clock()
  const l = lease(c)
  await l.acquire('a')
  const b = l.acquire('b')
  await c.advance(60_000)
  l.touch('a')
  await c.advance(60_000)
  assert.equal(await settled(b), 'pending')
  await c.advance(30_000)
  assert.equal(await b, 'ok')
})

test('waiters get the screen in arrival order', async () => {
  const l = lease(clock())
  await l.acquire('a')
  const order = []
  const b = l.acquire('b').then(() => order.push('b'))
  const d = l.acquire('d').then(() => order.push('d'))
  l.release('a')
  await b
  assert.equal(l.owner, 'b')
  l.release('b')
  await d
  assert.deepEqual(order, ['b', 'd'])
})

test('a wait over 10 min is refused and leaves the queue', async () => {
  const c = clock()
  const l = new ScreenLease({ now: c.now, setTimer: c.setTimer, clearTimer: c.clearTimer, idleMs: 3_600_000 })
  await l.acquire('a')
  const b = l.acquire('b')
  const d = l.acquire('d')
  await c.advance(5 * 60_000)
  const d2 = d
  await c.advance(5 * 60_000)
  assert.equal(await b, 'timeout')
  assert.equal(await d2, 'timeout')
  l.release('a')
  assert.equal(await l.acquire('e'), 'ok')
  assert.match(SCREEN_BUSY, /busy/)
})

test('an aborted wait leaves the queue', async () => {
  const l = lease(clock())
  await l.acquire('a')
  const ac = new AbortController()
  const b = l.acquire('b', { signal: ac.signal })
  const d = l.acquire('d')
  ac.abort()
  assert.equal(await b, 'aborted')
  l.release('a')
  assert.equal(await d, 'ok')
})

test('releasing a session that is only waiting drops its waits', async () => {
  const l = lease(clock())
  await l.acquire('a')
  const b = l.acquire('b')
  l.release('b')
  assert.equal(await b, 'aborted')
  assert.equal(l.owner, 'a')
})

test('screen tools: the screen group and app openers, nothing else', () => {
  const groups = { screen_tap: 'screen', screen_read: 'screen', image_ocr: 'screen', app_open: 'apps', app_list: 'apps', notif_list: 'notify' }
  const d = n => groups[n] === undefined ? undefined : { group: groups[n] }
  assert.ok(isScreenTool('screen_tap', d))
  assert.ok(isScreenTool('screen_read', d))
  assert.ok(isScreenTool('mcp__phone__screen_tap', d))
  assert.ok(isScreenTool('app_open', d))
  assert.ok(!isScreenTool('image_ocr', d))
  assert.ok(!isScreenTool('app_list', d))
  assert.ok(!isScreenTool('notif_list', d))
  assert.ok(!isScreenTool('bash', d))
  assert.ok(!isScreenTool('mcp__github__screen_tap', d))
})
