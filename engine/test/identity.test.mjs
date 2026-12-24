// The assistant introduces itself as Clavent (Mika merge spec: one name in the app and in chat).
//   node --test engine/test/
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { systemPromptSection } from '../packages/plugin-guard/index.js'

for (const locale of ['tr-TR', undefined]) {
  test(`system prompt names the assistant Clavent (${locale ?? 'no locale'})`, () => {
    const text = systemPromptSection(locale)
    assert.match(text, /You are Clavent/)
    assert.match(text, /Introduce yourself as Clavent/)
    assert.doesNotMatch(text, /claude-phone app/)
  })
}
