// A task sees the tools its rule approved: the others that would only be refused are hidden, and a short list is
// loaded from the start, so that no turn goes into a refusal or into load_tools.
//   node --test engine/test/task-tools.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { apply, excludes, modeSection, normalizeMode, refusalText } from '../packages/plugin-mode/index.js'

const task = normalizeMode({ id: 'task', name: 'task', prompt: 'Approved: file_read.', hide: ['read', 'bash'], load: ['file_read', 'nope'] })

test('exactly the named tools are hidden', () => {
  for (const n of ['read', 'bash']) assert.equal(excludes(task, n), true, n)
  for (const n of ['glob', 'job_list', 'web_fetch', 'skill', 'mcp__phone__file_read', 'mcp__x__y']) assert.equal(excludes(task, n), false, n)
})

test('the task is not sent to a new conversation nobody can start', () => {
  assert.match(modeSection(task), /Approved: file_read/)
  assert.doesNotMatch(modeSection(task) + refusalText('read', task), /new conversation/)
})

test('a list that is not one is refused', () => {
  for (const bad of [{ hide: 'read' }, { load: [1] }]) assert.throws(() => normalizeMode({ id: 'x', ...bad }), TypeError)
})

test('approved tools are there from the start, hidden ones are not', () => {
  const names = ['bash', 'read', 'web_fetch', 'load_tools', ...['file_read', 'file_list', 'radio_set', 'sms_send', 'screen_tap'].map(n => 'mcp__phone__' + n)]
  let denied, resolve
  const listeners = {}
  const ctx = {
    get: n => n === 'agents' ? { list: () => [] } : undefined,
    on: (n, f) => { listeners[n] = f },
    tools: { get: () => undefined, restrictableNames: () => names, register: () => {}, guard: () => {} },
  }
  apply(ctx, { appendRecord: () => {} })
  resolve = listeners['sdk-extensions/resolve']('android/session/mode')
  resolve({ sessionId: 's', mode: { id: 'task', hide: ['read', 'bash'], load: ['file_read', 'nope'] } })
  const agent = {
    session: { id: 's', seq: 0 },
    ctx: { tools: { restrict: ({ deny }) => { denied = deny; return () => {} } }, systemPrompt: { section: () => () => {} } },
  }
  listeners['agent/created']({ agent })
  assert.ok(denied.includes('read') && denied.includes('bash'))
  assert.ok(!denied.includes('mcp__phone__file_read'), 'approved')
  assert.ok(denied.includes('mcp__phone__sms_send'), 'still to be loaded')
})
