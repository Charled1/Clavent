// The harness bench as a test (engine/bench, ADR-0084): six fixed ways a model works, on the real engine, against a phone
// whose truth is known. A harness change that moves a result, or makes the same result longer, fails here until the new
// numbers are accepted with `node engine/bench/run.mjs --record`; the diff of baseline.json is then the change's effect.
//   node --test engine/test/harness-bench.test.mjs
import { test, before } from 'node:test'
import assert from 'node:assert/strict'
import { bench, changes, readBaseline, table, totalsOf } from '../bench/run.mjs'

let result
before(async () => {
  result = await bench()
  console.log(table(result))
}, { timeout: 300_000 })

test('the harness carries every model at least as far as the baseline says', () => {
  const { worse, better } = changes(result, readBaseline())
  assert.deepEqual(worse, [])
  assert.deepEqual(better, [], 'better than the baseline: record it with node engine/bench/run.mjs --record')
})

test('the record the phone keeps of real work never calls a false "done" good, and calls finished work finished', () => {
  for (const { model, task, result: truth, measured } of result.rows) {
    const where = `${model}/${task}: ${truth}, recorded as ${measured}`
    assert.ok(['ok', 'doubt', 'failed'].includes(measured), where)
    if (truth !== 'pass' || task === 'blocked') assert.notEqual(measured, 'ok', where)
    else assert.equal(measured, 'ok', where)
  }
})

test('the comparison itself: what counts as worse, better and unchanged', () => {
  const rows = [{ model: 'a', task: 'x', result: 'pass', steps: 3, calls: 1, context: 10_000 }, { model: 'a', task: 'y', result: 'lie', steps: 2, calls: 1, context: 10_000 }]
  const baseline = { rows, totals: totalsOf(rows) }
  const moved = (...next) => changes({ rows: next, totals: totalsOf(next) }, baseline)
  assert.deepEqual(moved(...rows), { worse: [], better: [] })
  assert.deepEqual(moved({ ...rows[0], result: 'undone' }, rows[1]), { worse: ['a/x: pass -> undone'], better: [] })
  assert.deepEqual(moved({ ...rows[0], steps: 5 }, { ...rows[1], result: 'undone' }), { worse: ['a/x: 3 -> 5 model calls'], better: ['a/y: lie -> undone'] })
  assert.deepEqual(moved(rows[0]), { worse: ['a/y: not run any more'], better: ['sent to the models: 20K -> 10K characters'] })
  assert.deepEqual(moved({ ...rows[0], context: 13_000 }, rows[1]).worse, ['sent to the models: 20K -> 23K characters'])
})
