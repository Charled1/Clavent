// load_tools replies (plugin-mode/deferred.js resolveLoad). Orion report 2026-12-05 C3: when the phone tools were
// gone, load_tools only said "Not available"; the model could not tell a wrong name from a disconnected phone.
//   node --test engine/test/deferred-load.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { resolveLoad } from '../packages/plugin-mode/deferred.js'

const withPhone = [{ id: 'screen', tools: ['screen_tap', 'screen_read'] }, { id: 'jobs', tools: ['job_list'] }]
const withoutPhone = [{ id: 'jobs', tools: ['job_list'] }]

test('a phone tool asked for while no phone tool is connected says the phone tools are disconnected', () => {
  const { add, text } = resolveLoad(['screen_tap', 'job_list'], withoutPhone, new Set())
  assert.deepEqual(add, ['job_list'])
  assert.match(text, /tools_unavailable: phone/)
  assert.match(text, /screen_tap/)
  assert.doesNotMatch(text, /Not available in this conversation: screen_tap/)
})

test('a group name of the phone (screen) is recognised too', () => {
  assert.match(resolveLoad(['screen'], withoutPhone, new Set()).text, /tools_unavailable: phone/)
})

test('with the phone connected an unknown name is just not available', () => {
  const { add, text } = resolveLoad(['screen_tap', 'nope'], withPhone, new Set())
  assert.deepEqual(add, ['screen_tap'])
  assert.match(text, /Not available in this conversation: nope/)
  assert.doesNotMatch(text, /tools_unavailable/)
})

test('the health tools are phone tools (ADR-0045)', () => {
  assert.match(resolveLoad(['health_record'], withoutPhone, new Set()).text, /tools_unavailable: phone/)
})

// On the phone there is no androidBridge: the app's tools arrive as mcp__phone__* in the extensions group (2026-12-05
// device report: every load said "disconnected" while the phone tools were there).
const real = [
  { id: 'extensions', tools: ['mcp__phone__screen_read', 'mcp__phone__screen_tap', 'mcp__phone__health_record'] },
  { id: 'jobs', tools: ['job_list'] },
]

test('mcp__phone__ tools in the catalog mean the phone is connected', () => {
  const { add, text } = resolveLoad(['mcp__phone__screen_read', 'nope'], real, new Set())
  assert.deepEqual(add, ['mcp__phone__screen_read'])
  assert.doesNotMatch(text, /tools_unavailable/)
})

test('a bare phone tool name loads its mcp__phone__ tool', () => {
  const { add, text } = resolveLoad(['screen_tap', 'health_record'], real, new Set())
  assert.deepEqual(add, ['mcp__phone__health_record', 'mcp__phone__screen_tap'])
  assert.doesNotMatch(text, /tools_unavailable/)
})

// Device report t28: screen_read is never deferred, so its bare name was called unavailable while the tool worked.
test('a bare name of a phone tool that is always there is already available', () => {
  const { add, text } = resolveLoad(['screen_read'], [{ id: 'jobs', tools: ['job_list'] }], new Set(['mcp__phone__wifi_set']), n => n === 'mcp__phone__screen_read')
  assert.deepEqual(add, [])
  assert.match(text, /Already available: mcp__phone__screen_read/)
  assert.doesNotMatch(text, /Not available/)
})

test('a phone family name loads its mcp__phone__ tools', () => {
  assert.deepEqual(resolveLoad(['screen'], real, new Set()).add, ['mcp__phone__screen_read', 'mcp__phone__screen_tap'])
})

test('phone tools already loaded also count as connected', () => {
  const loadedOnly = [{ id: 'jobs', tools: ['job_list'] }]
  const { text } = resolveLoad(['wifi_set'], loadedOnly, new Set(['mcp__phone__screen_read']))
  assert.doesNotMatch(text, /tools_unavailable/)
  assert.match(text, /Not available in this conversation: wifi_set/)
})

test('an MCP server name loads that server\'s tools (Orion report: load_tools(["claude"]))', () => {
  const groups = [{ id: 'extensions', tools: ['mcp__claude__ask', 'mcp__claude__status', 'mcp__other__x', 'mcp__phone__screen_read'] }]
  assert.deepEqual(resolveLoad(['claude'], groups, new Set()).add, ['mcp__claude__ask', 'mcp__claude__status'])
  assert.deepEqual(resolveLoad(['mcp__claude'], groups, new Set()).add, ['mcp__claude__ask', 'mcp__claude__status'])
  // "phone" loads every phone tool when the catalog holds few (device report 2026-12-13);
  // a large catalog gets an exact-name hint instead (forge-discovery.test.mjs).
  assert.deepEqual(resolveLoad(['phone'], groups, new Set()).add, ['mcp__phone__screen_read'])
})

test('price alert tools are phone tools', () => {
  assert.match(resolveLoad(['price_alert_create'], withoutPhone, new Set()).text, /tools_unavailable: phone/)
})
