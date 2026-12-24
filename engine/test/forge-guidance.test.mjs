import { test } from 'node:test'
import assert from 'node:assert/strict'
import { systemPromptSection } from '../packages/plugin-guard/index.js'

// Device report 2026-12-13: asked for an Excel file, the model hand-wrote XLSX XML with
// bash+zip into /sdcard/Download instead of using doc_create, so chat showed no tappable
// file card. The phone tools are deferred (80-char catalog hints only), so the static
// system prompt must name the file-producing tools and forbid hand-building them.
test('the prompt names the file-producing phone tools', () => {
  const text = systemPromptSection('en-US')
  for (const tool of [
    'mcp__phone__doc_create',
    'mcp__phone__image_chart',
    'mcp__phone__archive_create',
    'mcp__phone__media_generate_image',
    'mcp__phone__media_generate_video',
    'mcp__phone__video_assemble',
  ]) {
    assert.ok(text.includes(tool), `system prompt should mention ${tool}`)
  }
})

test('the prompt sends user files through the tools into the default Clavent download folder', () => {
  const text = systemPromptSection('en-US')
  assert.match(text, /Clavent's default output folder/)
  assert.match(text, /Never hand-build/)
  assert.match(text, /tappable file card/)
})

test('the prompt says to describe the created file instead of pasting its content', () => {
  const text = systemPromptSection('en-US')
  assert.match(text, /Do not paste the file/)
})

test('the prompt says how to learn where a provider makes pictures (ADR-0114)', () => {
  const text = systemPromptSection('en-US')
  assert.match(text, /mcp__phone__media_end_save/)
  assert.match(text, /mcp__phone__media_end_list/)
})
