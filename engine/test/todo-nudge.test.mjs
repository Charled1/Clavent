import assert from 'node:assert/strict'
import { test } from 'node:test'
import { TodoNudge, TODO_NUDGE_EVERY, TODO_REQUIRED_AFTER, todoNudgeText, missingTodoText } from '../packages/plugin-guard/todo-nudge.js'

// User report 2026-12-05: the task card stayed at 1/12 while the agent worked on; the model stopped updating its list.

test('reminds after every N tool steps without todo_write while the list has open items', () => {
  const nudge = new TodoNudge()
  const seen = []
  for (let i = 0; i < TODO_NUDGE_EVERY * 2; i++) seen.push(nudge.step('root', 'mcp__phone__screen_tap', 11))
  assert.deepEqual(seen.map((s, i) => s ? i + 1 : 0).filter(Boolean), [TODO_NUDGE_EVERY, TODO_NUDGE_EVERY * 2])
})

test('todo_write resets the count', () => {
  const nudge = new TodoNudge()
  for (let i = 0; i < TODO_NUDGE_EVERY - 1; i++) nudge.step('root', 'x', 3)
  assert.equal(nudge.step('root', 'todo_write', 3), false)
  for (let i = 0; i < TODO_NUDGE_EVERY - 1; i++) assert.equal(nudge.step('root', 'x', 3), false)
  assert.equal(nudge.step('root', 'x', 3), 'open')
})

test('a list that was written and completed never triggers the missing-list reminder', () => {
  const nudge = new TodoNudge()
  assert.equal(nudge.step('root', 'todo_write', 3), false)
  for (let i = 0; i < TODO_NUDGE_EVERY * 3; i++) assert.equal(nudge.step('root', 'x', 0), false)
})

// Inline report 2026-12-10 (item 9): multi-step turns never wrote a todo list at all, so the
// open-list reminder never fired. Without any todo_write, remind at the threshold and repeat.
test('a turn that never writes a list is reminded at the threshold and every N steps after', () => {
  const nudge = new TodoNudge()
  const seen = []
  for (let i = 0; i < TODO_REQUIRED_AFTER + TODO_NUDGE_EVERY * 2; i++) seen.push(nudge.step('root', 'x', 0))
  assert.deepEqual(seen.map((s, i) => s ? i + 1 : 0).filter(Boolean), [TODO_REQUIRED_AFTER, TODO_REQUIRED_AFTER + TODO_NUDGE_EVERY, TODO_REQUIRED_AFTER + TODO_NUDGE_EVERY * 2])
  assert.equal(seen[TODO_REQUIRED_AFTER - 1], 'missing')
  // Writing the list stops the missing reminder.
  assert.equal(nudge.step('root', 'todo_write', 2), false)
  for (let i = 0; i < TODO_NUDGE_EVERY * 2; i++) assert.notEqual(nudge.step('root', 'x', 0), 'missing')
})

test('the missing-list reminder names the tool and the task_done gate', () => {
  assert.match(missingTodoText(), /todo_write/)
  assert.match(missingTodoText(), /task_done/)
})

test('roots are counted apart and can be forgotten', () => {
  const nudge = new TodoNudge()
  for (let i = 0; i < TODO_NUDGE_EVERY - 1; i++) nudge.step('a', 'x', 2)
  assert.equal(nudge.step('b', 'x', 2), false)
  assert.equal(nudge.step('a', 'x', 2), 'open')
  nudge.forget('a')
  assert.equal(nudge.step('a', 'x', 2), false)
})

test('the reminder names the open count and the tool', () => {
  const text = todoNudgeText(11)
  assert.match(text, /11/)
  assert.match(text, /todo_write/)
})
