// E13: the app's job card (plugin-guard/jobs-ext.js): list, output tail and kill — only this conversation's jobs, and
// reading output never moves the model's own read cursor.  node --test engine/test/job-ext.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { jobMethods, MAX_OUTPUT } from '../packages/plugin-guard/jobs-ext.js'

function fakeRegistry() {
  const jobs = [
    { id: 'j1', owner: 's1', kind: 'bash', label: 'npm test', status: 'running', startedAt: 1, output: { total: 20000, earliest: 0 } },
    { id: 'j2', owner: 's2', kind: 'bash', label: 'other', status: 'running', startedAt: 2, output: { total: 0, earliest: 0 } },
    { id: 'j3', kind: 'bash', label: 'ownerless', status: 'running', startedAt: 3, output: { total: 0, earliest: 0 } },
  ]
  const calls = []
  const expect = (id, caller) => {
    const j = jobs.find(x => x.id === id)
    if (j === undefined || (j.owner !== undefined && j.owner !== caller)) throw new Error(`unknown job ${id}`)
    return j
  }
  return {
    calls,
    list: caller => jobs.filter(j => j.owner === undefined || j.owner === caller),
    get: (id, caller) => expect(id, caller),
    read: () => { calls.push('read'); return { chunks: [] } },
    readAt: (id, from, caller) => { expect(id, caller); calls.push(`readAt:${from}`); return { chunks: [{ at: 0, text: 'a'.repeat(12000) }, { at: 12000, text: 'b'.repeat(8000) + 'END' }], next: 20003, lossy: false } },
    kill: (id, caller, reason) => { expect(id, caller); calls.push(`kill:${reason}`); return 'requested' },
  }
}

const call = (reg, m, p) => jobMethods(() => reg).get(`android/job/${m}`)(p)

test('list shows only this conversation\'s own jobs', () => {
  const reg = fakeRegistry()
  assert.deepEqual(call(reg, 'list', { sessionId: 's1' }).jobs.map(j => j.id), ['j1'])
})

test('output returns the tail, bounded, without the model cursor read', () => {
  const reg = fakeRegistry()
  const out = call(reg, 'output', { sessionId: 's1', jobId: 'j1' })
  assert.equal(out.text.length, MAX_OUTPUT)
  assert.ok(out.text.endsWith('END'))
  assert.equal(out.truncated, true)
  assert.deepEqual(reg.calls, ['readAt:0'])
})

test('kill stops this conversation\'s job as the user, and refuses others and ownerless jobs', () => {
  const reg = fakeRegistry()
  assert.deepEqual(call(reg, 'kill', { sessionId: 's1', jobId: 'j1' }), { outcome: 'requested' })
  assert.deepEqual(reg.calls, ['kill:cancelled by the user'])
  assert.throws(() => call(reg, 'kill', { sessionId: 's1', jobId: 'j2' }))
  assert.throws(() => call(reg, 'kill', { sessionId: 's1', jobId: 'j3' }))
  assert.throws(() => call(reg, 'output', { sessionId: 's1', jobId: 'j3' }))
})

test('bad parameters and a missing job service are errors', () => {
  const reg = fakeRegistry()
  assert.throws(() => call(reg, 'list', {}))
  assert.throws(() => call(reg, 'kill', { sessionId: 's1' }))
  assert.throws(() => jobMethods(() => undefined).get('android/job/list')({ sessionId: 's1' }))
})
