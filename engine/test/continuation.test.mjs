// Automatic continuation (plugin-guard/continuation.js). Orion report 2026-12-05:
//   B4: a blocked task got 8 "continue" nudges in a row; each nudge was "answered" with a call that only failed or
//       was refused. Only a call that succeeded counts as progress.
//   B3: the model can close the task as not done (task_abort); nothing pushes it on after that.
//   node --test engine/test/continuation.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { assessStop, CONTINUE_SOURCE, turnStatsOf } from '../packages/plugin-guard/continuation.js'
import { taskAbortDefinition, TASK_ABORT } from '../packages/plugin-guard/task-abort.js'
import { taskDoneDefinition, TASK_DONE } from '../packages/plugin-guard/task-done.js'

const todos = [{ content: 'a', status: 'completed' }, { content: 'b', status: 'pending' }]
const say = text => ({ type: 'assistant/message', data: { message: { content: [{ type: 'text', text }] } } })
const call = (name = 'bash') => ({ type: 'tool/call', data: { name, callId: 'c' } })
const result = (isError = false) => ({ type: 'tool/result', data: { message: { isError, content: [] } } })
const nudge = { type: 'user/message', data: { source: { kind: CONTINUE_SOURCE }, content: [] } }
const start = [{ type: 'turn/start', data: { turn: 1 } }, { type: 'todo/write', data: { todos } }]

test('open todos and no nudge yet: continue', () => {
  assert.equal(assessStop([...start, say('ok')]).continue, true)
})

test('after a nudge, a call that succeeded is progress: continue again', () => {
  assert.equal(assessStop([...start, say('ok'), nudge, call(), result(false), say('ok')]).continue, true)
})

test('after a nudge, calls that only failed or were refused are not progress: stop (pending_work)', () => {
  const v = assessStop([...start, say('ok'), nudge, call(), result(true), call(), result(true), say('ok')])
  assert.equal(v.continue, false)
  assert.equal(v.reason, 'pending_work')
})

test('task_abort in the turn ends it with gave_up, even with open todos', () => {
  const v = assessStop([...start, call(TASK_ABORT), result(false), say('Could not do b: the app blocks it.')])
  assert.equal(v.continue, false)
  assert.equal(v.reason, 'gave_up')
})

test('task_abort tells the model to give the final reply and to stop calling tools; records the reason', async () => {
  const marked = []
  const def = taskAbortDefinition({ onAbort: (exec, args) => marked.push(args.reason) })
  assert.equal(def.name, TASK_ABORT)
  const out = await def.execute({ reason: 'login wall', remaining: 'b' }, { agent: {} })
  assert.deepEqual(marked, ['login wall'])
  assert.match(out.content[0].text, /final reply/)
  assert.match(out.content[0].text, /login wall/)
})

// R21: the model says the task is finished (task_done); a refused task_done (open todos) is not a finish.
test('task_done that went through ends the turn as done, without a nudge', () => {
  const done = [{ type: 'turn/start', data: { turn: 1 } }, { type: 'todo/write', data: { todos: [{ content: 'a', status: 'completed' }] } }]
  const v = assessStop([...done, call(TASK_DONE), result(false), say('All done; I will keep going later.')])
  assert.equal(v.continue, false)
  assert.equal(v.reason, 'done')
})

test('a refused task_done does not end the turn: open todos still get the nudge', () => {
  assert.equal(assessStop([...start, call(TASK_DONE), result(true), say('ok')]).continue, true)
})

test('turnStatsOf counts open items, list presence and tool calls of the open turn', () => {
  const withList = { snapshotEvents: () => [...start, call(), call()] }
  assert.deepEqual(turnStatsOf(withList), { open: 1, hasList: true, toolCalls: 2 })
  const noList = { snapshotEvents: () => [{ type: 'turn/start', data: { turn: 1 } }, call(), call(), call()] }
  assert.deepEqual(turnStatsOf(noList), { open: 0, hasList: false, toolCalls: 3 })
  assert.deepEqual(turnStatsOf(undefined), { open: 0, hasList: false, toolCalls: 0 })
})

// Inline report 2026-12-10 (item 7): task_done was declared while research was still running.
// The open-todo check alone is vacuous when no list was ever written, so a multi-step turn
// without a list cannot close as done, and an empty summary never closes either.
test('task_done is refused on a multi-step turn that never wrote a todo list', async () => {
  const marked = []
  const def = taskDoneDefinition({
    statsOf: () => ({ open: 0, hasList: false, toolCalls: 9 }),
    onDone: (exec, args) => marked.push(args.summary),
  })
  // Thrown, not returned: dsh records a returned value as a success whatever it contains (engine log 2026-12-20).
  await assert.rejects(def.execute({ summary: 'researched the funds' }, {}), /never wrote a todo list/)
  assert.deepEqual(marked, [])
})

test('task_done still closes a short turn without a list, and a listed turn with an empty summary is refused', async () => {
  const marked = []
  let stats = { open: 0, hasList: false, toolCalls: 2 }
  const def = taskDoneDefinition({ statsOf: () => stats, onDone: (exec, args) => marked.push(args.summary) })
  const short = await def.execute({ summary: 'checked the balance' }, {})
  assert.notEqual(short.isError, true)
  stats = { open: 0, hasList: true, toolCalls: 9 }
  await assert.rejects(def.execute({ summary: '  ' }, {}), /summary/)
  assert.deepEqual(marked, ['checked the balance'])
})

test('task_done is refused while todo items are open, else it closes the task with its summary', async () => {
  const marked = []
  let open = 2
  const def = taskDoneDefinition({ openTodos: () => open, onDone: (exec, args) => marked.push(args.summary) })
  assert.equal(def.name, TASK_DONE)
  await assert.rejects(def.execute({ summary: 'sent' }, { agent: {} }), /2 todo item/)
  assert.deepEqual(marked, [])
  open = 0
  const out = await def.execute({ summary: 'sent the report' }, { agent: {} })
  assert.notEqual(out.isError, true)
  assert.deepEqual(marked, ['sent the report'])
  assert.match(out.content[0].text, /final reply/)
})
