// 2026-12-05: todo-nudge.js was imported by plugin-guard but missing from its package.json "files", so the build left
// it out of the stage and the engine refused to start (android-guard not mounted). Every local import of our packages
// must be in the package's file list.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, readdirSync, existsSync } from 'node:fs'
import { join, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'

const PKGS = join(dirname(fileURLToPath(import.meta.url)), '..', 'packages')

test('every local import of a shipped package is listed in its files', () => {
  const missing = []
  for (const name of readdirSync(PKGS)) {
    const manifestPath = join(PKGS, name, 'package.json')
    if (!existsSync(manifestPath)) continue
    const manifest = JSON.parse(readFileSync(manifestPath, 'utf8'))
    if (!Array.isArray(manifest.files)) continue
    const listed = new Set(manifest.files)
    const queue = [...manifest.files.filter(f => /\.[cm]?js$/.test(f))]
    const seen = new Set()
    while (queue.length > 0) {
      const file = queue.shift()
      if (seen.has(file)) continue
      seen.add(file)
      const path = join(PKGS, name, file)
      if (!existsSync(path)) { missing.push(`${name}/${file} (listed, not on disk)`); continue }
      const src = readFileSync(path, 'utf8')
      for (const m of src.matchAll(/(?:from|import)\s*\(?\s*['"](\.\/[^'"]+)['"]/g)) {
        const dep = m[1].slice(2)
        if (!listed.has(dep)) missing.push(`${name}/${dep} (imported by ${file})`)
        queue.push(dep)
      }
    }
  }
  assert.deepEqual(missing, [])
})
