// Inline report 2026-12-10 (item 6): agent-1 looped with repeated interim "still working"
// messages and closed without finishing. Count identical interim texts per subagent; at the
// limit, trip once so the parent is told to subagent_stop it (its partial work is preserved).
//   node --test engine/test/subagent-loop.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { SubagentLoopGuard, SUBAGENT_LOOP_LIMIT, loopNotice } from '../packages/plugin-guard/subagent-loop.js'

test('the same interim text trips once at the limit, then stays quiet', () => {
  const g = new SubagentLoopGuard()
  assert.equal(g.observe('A', 'devam ediyorum'), undefined)
  assert.equal(g.observe('A', 'devam ediyorum'), undefined)
  assert.deepEqual(g.observe('A', 'devam ediyorum'), { agentKey: 'A', text: 'devam ediyorum', count: SUBAGENT_LOOP_LIMIT })
  assert.equal(g.observe('A', 'devam ediyorum'), undefined)
})

test('whitespace variants count as the same message; other texts and agents count apart', () => {
  const g = new SubagentLoopGuard()
  g.observe('A', 'devam  ediyorum')
  g.observe('A', ' devam ediyorum ')
  assert.equal(g.observe('A', 'dosyayı okudum')?.count, undefined)
  assert.equal(g.observe('B', 'devam ediyorum'), undefined)
  assert.equal(g.observe('A', 'devam ediyorum')?.count, SUBAGENT_LOOP_LIMIT)
})

test('blank texts never trip, and forget resets an agent for its next turn', () => {
  const g = new SubagentLoopGuard()
  for (let i = 0; i < SUBAGENT_LOOP_LIMIT + 2; i++) assert.equal(g.observe('A', '  '), undefined)
  g.observe('A', 'devam ediyorum')
  g.observe('A', 'devam ediyorum')
  g.forget('A')
  assert.equal(g.observe('A', 'devam ediyorum'), undefined)
})

test('the notice names the subagent, the count and subagent_stop', () => {
  const text = loopNotice({ agentName: 'agent-1', count: 3 })
  assert.match(text, /agent-1/)
  assert.match(text, /3 times/)
  assert.match(text, /subagent_stop/)
  assert.match(text, /partial/i)
})
