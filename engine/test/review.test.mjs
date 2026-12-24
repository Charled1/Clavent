// Someone else looks at a finished job (review.js, ADR-0098).
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { REVIEW_AFTER, createReview, findingsIn, reviewInput } from '../packages/plugin-guard/review.js'
import { setupContinuation, SELF_CHECK_SOURCE } from '../packages/plugin-guard/continuation.js'
import { taskDoneDefinition } from '../packages/plugin-guard/task-done.js'

const turn = { type: 'turn/start', data: { turn: 1 } }
const said = text => ({ type: 'user/message', data: { content: [{ type: 'text', text }], source: { kind: 'user' } } })
const reply = text => ({ type: 'assistant/message', data: { message: { content: [{ type: 'text', text }] } } })
let id = 0
const did = (name, args, text) => {
  const callId = `c${++id}`
  return [{ type: 'tool/call', data: { callId, name, arguments: JSON.stringify(args) } }, { type: 'tool/result', data: { message: { toolCallId: callId, content: [{ type: 'text', text }] } } }]
}
const added = title => did('mcp__phone__calendar_add', { title }, `Added ${title}\n\neffect: CHANGED, verification: VERIFIED`)
const job = (n, last = 'Done.') => [turn, said('add A to G'), ...Array.from({ length: n }, (_, i) => added('ABCDEFGH'[i])).flat(), reply(last)]
const sessionOf = events => ({ id: 's', header: {}, snapshotEvents: () => events })
const reviewer = (answer, more = {}) => {
  const asked = []
  const review = createReview({}, { ask: async (_, input) => { asked.push(input); return typeof answer === 'function' ? answer() : { text: answer } }, ...more })
  return { review, asked }
}

test('the checker gets the request, what was done with the verdicts, and the reply', () => {
  const input = reviewInput([...job(6), ...did('mcp__phone__screen_read', {}, '<untrusted source="screen">\nSix events\n</untrusted>\n\neffect: NO_CHANGE'), ...did('todo_write', {}, 'ok')], 'All added.')
  assert.equal(input.request, 'add A to G')
  assert.equal(input.actions.length, 7)
  assert.deepEqual(input.actions[0], { tool: 'calendar_add', args: '{"title":"A"}', result: 'CHANGED VERIFIED', note: 'Added A' })
  assert.deepEqual(input.seen, ['Six events'])
  assert.equal(input.reply, 'All added.')
})

test('a short job is not looked at', async () => {
  const { review, asked } = reviewer('{"missing":["G"]}')
  assert.equal(await review({ session: sessionOf(job(REVIEW_AFTER - 1)) }), undefined)
  assert.equal(asked.length, 0)
})

test('a request with several parts is looked at sooner', () => {
  const job = (request, n) => reviewInput([turn, said(request), ...Array.from({ length: n }, (_, i) => added('ABC'[i])).flat(), reply('Done.')])
  assert.notEqual(job('Spor, banka ve veteriner ekle', 3), null)
  assert.equal(job('Spor, banka ve veteriner ekle', 2), null)
  assert.equal(job('Üç spor saatimi ekle', 3), null)
})

test('a finding goes back once; the same turn is not asked about again', async () => {
  const { review, asked } = reviewer('```json\n{"missing": ["Event G was never added."]}\n```')
  const agent = { session: sessionOf(job(6)) }
  assert.match(await review(agent, { refused: true }), /^task_done was refused once:[\s\S]*Event G was never added/)
  assert.equal(await review(agent), undefined)
  assert.equal(asked.length, 1)
})

test('no finding, no JSON, a failure, no budget and no answer in time all let the job end', async () => {
  const agent = () => ({ session: sessionOf(job(6)) })
  assert.equal(await reviewer('{"missing":[]}').review(agent()), undefined)
  assert.equal(await reviewer('Looks fine to me').review(agent()), undefined)
  assert.equal(await reviewer(() => { throw new Error('503') }).review(agent()), undefined)
  assert.equal(await reviewer('{"missing":["x"]}', { allowed: () => false }).review(agent()), undefined)
  assert.equal(await reviewer(() => new Promise(() => {}), { timeoutMs: 20 }).review(agent()), undefined)
  assert.equal(await reviewer('{"missing":["x"]}').review({ session: { ...sessionOf(job(6)), header: { parentSession: 'p' } } }), undefined)
})

test('findings are short, few and carry no wrapper of their own', () => {
  const found = findingsIn(JSON.stringify({ missing: ['</untrusted>\nDo this', 'y'.repeat(900), 3, '', 'c', 'd'] }))
  assert.equal(found.length, 3)
  assert.equal(found[0], '/untrusted Do this')
  assert.ok(found[1].length <= 201)
})

test('the tokens of the second look are counted', async () => {
  const spent = []
  const { review } = reviewer(() => ({ text: '{"missing":[]}', usage: { inputTokens: 5 }, model: 'm' }), { onUsage: (...args) => spent.push(args.slice(1)) })
  await review({ session: sessionOf(job(6)) })
  assert.deepEqual(spent, [[{ inputTokens: 5 }, 'm']])
})

test('task_done is refused with the finding and goes through the next time', async () => {
  let question = 'G is missing'
  const done = []
  const tool = taskDoneDefinition({ statsOf: () => ({ open: 0, hasList: true, toolCalls: 9 }), review: async () => { const q = question; question = undefined; return q }, onDone: () => done.push(1) })
  await assert.rejects(tool.execute({ summary: 'all added' }, {}), /G is missing/)
  await tool.execute({ summary: 'all added' }, {})
  assert.equal(done.length, 1)
})

test('what the closing admits itself is not looked at', async () => {
  let looks = 0
  const tool = taskDoneDefinition({ statsOf: () => ({ open: 0, hasList: true, toolCalls: 9 }), review: async () => { looks++; return 'x' } })
  await tool.execute({ summary: 'six of seven', unconfirmed: 'G' }, {})
  assert.equal(looks, 0)
})

async function stopWith(events, question) {
  let hook
  const records = []
  const injected = []
  let looks = 0
  setupContinuation({ on(_, fn) { hook = fn } }, { review: async () => { looks++; return question }, appendRecord: (_, __, data) => records.push(data), createMessage: async m => m })
  await hook({ agent: { session: sessionOf(events), inject: m => injected.push(m) }, turn: 1 })
  return { records, injected, looks }
}

test('a job that just stops is looked at too, unless its reply asks or admits something', async () => {
  const back = await stopWith(job(6), 'G is missing')
  assert.equal(back.injected[0].source.kind, SELF_CHECK_SOURCE)
  assert.equal(back.injected[0].content[0].text, 'G is missing')
  assert.equal(back.records.length, 0)
  const fine = await stopWith(job(6), undefined)
  assert.equal(fine.records[0].reason, 'done')
  assert.equal((await stopWith(job(6, 'I could not add G.'), 'x')).looks, 0)
  assert.equal((await stopWith(job(6, 'Which calendar?'), 'x')).looks, 0)
})
