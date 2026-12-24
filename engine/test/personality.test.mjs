import { test } from 'node:test'
import assert from 'node:assert/strict'
import { systemPromptSection } from '../packages/plugin-guard/index.js'

// Tasarım 5 · Ayarlar "Kişilik": Kısa ve net (default) / Sıcak / Ayrıntılı, one line in the system prompt.
test('short and clear is the default tone', () => {
  const text = systemPromptSection('tr-TR')
  assert.match(text, /Tone: short and clear/)
})

test('warm and detailed tones each get their own line', () => {
  assert.match(systemPromptSection('tr-TR', { personality: 'warm' }), /Tone: warm/)
  assert.match(systemPromptSection('tr-TR', { personality: 'detailed' }), /Tone: detailed/)
})

test('an unknown value falls back to short and clear', () => {
  assert.match(systemPromptSection('tr-TR', { personality: 'shouty' }), /Tone: short and clear/)
})

// Inline report 2026-12-10 (item 5): the model assumed curl/python3 existed, failed mid-task and
// retried; /system/bin was unreachable in that runtime. Probe once at the start, then route around.
test('the prompt probes shell capabilities once at task start instead of assuming them', () => {
  const text = systemPromptSection('en-US')
  assert.match(text, /probe once/)
  assert.match(text, /command -v curl/)
  assert.match(text, /python3/)
  assert.doesNotMatch(systemPromptSection('en-US', { shell: false }), /probe once/)
})

// Inline report 2026-12-10 (item 10): a dividend figure and a fund transfer time were presented
// from a single aggregator (Yahoo) as settled fact — the transfer then turned out delayed.
test('the prompt reads through permission and cookie dialogs instead of tapping at them', () => {
  const text = systemPromptSection('en-US')
  assert.match(text, /permission or cookie dialog/)
  assert.match(text, /browser_read/)
})

test('the prompt cross-checks important figures instead of trusting a single aggregator', () => {
  const text = systemPromptSection('en-US')
  assert.match(text, /second source/)
  assert.match(text, /settled fact/)
  assert.match(text, /Yahoo/)
})
