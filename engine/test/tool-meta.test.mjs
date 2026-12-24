// ADR-0050: the app sends each tool's metadata in tools/list `_meta` (patch 26 keeps it as `meta`). On the phone there is
// no androidBridge, so the screen lease, the catalog groups and the entry tools read it from there.
//   node --test engine/test/tool-meta.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { metaDescriptor, SerialQueue } from '../packages/plugin-guard/tool-meta.js'
import { isScreenTool } from '../packages/plugin-guard/screen-lease.js'
import { catalogGroups, deferredGroup } from '../packages/plugin-mode/deferred.js'

const registry = {
  mcp__phone__screen_tap: { meta: { group: 'screen', risk: 'write', entry: false, batchable: false } },
  mcp__phone__screen_read: { meta: { group: 'screen', risk: 'read', entry: true, batchable: false } },
  mcp__phone__file_stats: { meta: { group: 'files', risk: 'read', entry: false, batchable: true } },
  mcp__phone__file_move: { meta: { group: 'files', risk: 'write', entry: false, batchable: false } },
  mcp__other__thing: { meta: { group: 'screen' } },
}
const ctx = { tools: { get: name => registry[name] } }

test('without a bridge a phone tool is described by its meta, by full or bare name', () => {
  const describe = metaDescriptor(ctx, () => undefined)
  assert.equal(describe('mcp__phone__screen_tap').group, 'screen')
  assert.equal(describe('screen_tap').group, 'screen')
  assert.equal(describe('mcp__other__thing'), undefined)
  assert.equal(describe('nope'), undefined)
})

test('a bridge descriptor wins over meta', () => {
  const describe = metaDescriptor(ctx, () => ({ descriptorOf: () => ({ group: 'apps' }) }))
  assert.equal(describe('screen_tap').group, 'apps')
})

test('on the phone a screen tool is found through meta (the screen lease was blind there)', () => {
  const describe = metaDescriptor(ctx, () => undefined)
  assert.equal(isScreenTool('mcp__phone__screen_tap', describe), true)
  assert.equal(isScreenTool('mcp__phone__file_stats', describe), false)
})

test('phone tools group by their meta group and an entry tool stays loaded', () => {
  const describe = metaDescriptor(ctx, () => undefined)
  assert.equal(deferredGroup('mcp__phone__screen_read', describe), undefined)
  const groups = catalogGroups(['mcp__phone__screen_tap', 'mcp__phone__screen_read', 'mcp__phone__file_stats', 'mcp__phone__file_move'], describe)
  assert.deepEqual(groups.map(g => [g.id, g.tools]), [
    ['files', ['mcp__phone__file_move', 'mcp__phone__file_stats']],
    ['screen', ['mcp__phone__screen_tap']],
  ])
})

test('calls that are not batchable run one after another in a root; batchable ones do not wait', async () => {
  const q = new SerialQueue()
  const order = []
  let release
  const first = q.run('root', false, () => new Promise(r => { release = r }).then(() => order.push('tap')))
  const second = q.run('root', false, async () => order.push('type'))
  const read = q.run('root', true, async () => order.push('read'))
  const other = q.run('other', false, async () => order.push('other-root'))
  await read
  await other
  assert.deepEqual(order, ['read', 'other-root'])
  release()
  await Promise.all([first, second])
  assert.deepEqual(order, ['read', 'other-root', 'tap', 'type'])
})

test('a failed call does not block the next one', async () => {
  const q = new SerialQueue()
  await assert.rejects(q.run('root', false, async () => { throw new Error('boom') }))
  assert.equal(await q.run('root', false, async () => 'next'), 'next')
})
