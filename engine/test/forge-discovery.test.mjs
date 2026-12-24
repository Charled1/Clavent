import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { catalogSection, resolveLoad, shortHint } from '../packages/plugin-mode/deferred.js'

// Regression audit 2026-12-13: on the phone the app's tools land in the "extensions" catalog
// group, so load_tools(["files"]) matched no group and no family prefix (doc_create does not
// start with files_), and the 80-char catalog hint cut doc_create before "xlsx|pptx".

/** The SimpleTool description of [toolName] in a tools/media Kotlin file, string parts joined. */
function toolDescription(file, toolName) {
  const source = readFileSync(new URL(`../../tools/src/main/java/dev/clavent/tools/media/${file}`, import.meta.url), 'utf8')
  const at = source.indexOf(`"${toolName}"`)
  assert.notEqual(at, -1, `${toolName} not found in ${file}`)
  const rest = source.slice(at)
  const schemaAt = rest.indexOf('\n        {')
  const head = schemaAt >= 0 ? rest.slice(0, schemaAt) : rest.slice(0, 2000)
  const literals = [...head.matchAll(/"([^"\\]*(?:\\.[^"\\]*)*)"/g)].map(m => m[1])
  // literals[0] is the tool name, [1] its group; the rest are the description parts.
  return literals.slice(2).join('').replaceAll('\\n', '\n')
}

const extensionsCatalog = [{
  id: 'extensions',
  tools: [
    'mcp__phone__doc_create',
    'mcp__phone__image_chart',
    'mcp__phone__archive_create',
    'mcp__phone__video_assemble',
    'mcp__phone__screen_tap',
  ],
}]

test('a device group name loads its phone tools out of the extensions catalog (no descriptor)', () => {
  const { add, text } = resolveLoad(['files'], extensionsCatalog, new Set())
  assert.deepEqual(add, [
    'mcp__phone__archive_create',
    'mcp__phone__doc_create',
    'mcp__phone__image_chart',
    'mcp__phone__video_assemble',
  ])
  assert.doesNotMatch(text, /Not available/)
})

test('a device group name loads the phone tools whose descriptor group matches', () => {
  const descriptorOf = name => ({
    'mcp__phone__doc_create': { group: 'files' },
    'mcp__phone__screen_tap': { group: 'screen' },
  })[name]
  const { add } = resolveLoad(['files'], extensionsCatalog, new Set(), () => false, descriptorOf)
  assert.deepEqual(add, ['mcp__phone__doc_create'])
})

test('the doc_create catalog hint names the office formats within 80 characters', () => {
  const hint = shortHint(toolDescription('ForgeMediaTools.kt', 'doc_create'))
  assert.match(hint, /xlsx/)
  assert.match(hint, /docx/)
  assert.match(hint, /pptx/)
})

test('a bare tool name loads its mcp__phone__ tool out of the extensions catalog', () => {
  const { add } = resolveLoad(['doc_create'], [{ id: 'extensions', tools: ['mcp__phone__doc_create'] }], new Set())
  assert.deepEqual(add, ['mcp__phone__doc_create'])
})

test('a bare tool name loads the one mcp__<server>__ tool with that name', () => {
  const { add } = resolveLoad(['ask'], [{ id: 'extensions', tools: ['mcp__claude__ask', 'mcp__phone__doc_create'] }], new Set())
  assert.deepEqual(add, ['mcp__claude__ask'])
})

test('an ambiguous bare tool name loads nothing and hints the full names', () => {
  const { add, text } = resolveLoad(['thing'], [{ id: 'extensions', tools: ['mcp__phone__thing', 'mcp__claude__thing'] }], new Set())
  assert.deepEqual(add, [])
  assert.match(text, /mcp__phone__thing/)
  assert.match(text, /mcp__claude__thing/)
})

test('the phone group loads all phone tools when there are few', () => {
  const { add } = resolveLoad(['phone'], [{ id: 'extensions', tools: ['mcp__phone__doc_create', 'mcp__phone__screen_tap', 'mcp__claude__ask'] }], new Set())
  assert.deepEqual(add, ['mcp__phone__doc_create', 'mcp__phone__screen_tap'])
})

test('the phone group hints the exact names instead of loading dozens of tools', () => {
  const tools = Array.from({ length: 30 }, (_, i) => `mcp__phone__tool_${i}`)
  const { add, text } = resolveLoad(['phone'], [{ id: 'extensions', tools }], new Set())
  assert.deepEqual(add, [])
  assert.match(text, /mcp__phone__tool_0/)
  assert.match(text, /mcp__phone__tool_29/)
})

test('the catalog section names the file-producing forge tools', () => {
  const descriptions = {
    doc_create: toolDescription('ForgeMediaTools.kt', 'doc_create'),
    image_chart: toolDescription('ForgeMediaTools.kt', 'image_chart'),
    archive_create: toolDescription('DataTools.kt', 'archive_create'),
    video_assemble: toolDescription('VideoAssembleTool.kt', 'video_assemble'),
  }
  const section = catalogSection(extensionsCatalog, name => descriptions[name.replace('mcp__phone__', '')])
  for (const tool of ['mcp__phone__doc_create', 'mcp__phone__image_chart', 'mcp__phone__archive_create', 'mcp__phone__video_assemble']) {
    assert.ok(section.includes(tool), `catalog should name ${tool}`)
  }
  assert.match(section, /xlsx/)
})
