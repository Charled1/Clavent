// engine/scripts/build-engine.mjs helpers: the unified-diff applier (exact context, offsets, no fuzz)
// and the deterministic zip.   node --test engine/test/build-engine.test.mjs
import test from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { applyHunks, applyPatch, makeZip, parsePatch } from '../scripts/build-engine.mjs'

const patch = `--- a/pkg/lib/index.js
+++ b/pkg/lib/index.js
@@ -2,3 +2,4 @@
 two
 three
+inserted
 four
`
const original = 'one\ntwo\nthree\nfour\nfive\n'

test('applies a hunk at its line and at an offset', () => {
  const [file] = parsePatch(patch)
  assert.equal(file.path, 'pkg/lib/index.js')
  assert.equal(applyHunks(original, file.hunks, 't'), 'one\ntwo\nthree\ninserted\nfour\nfive\n')
  assert.equal(applyHunks('zero\n' + original, file.hunks, 't'), 'zero\none\ntwo\nthree\ninserted\nfour\nfive\n')
})

test('refuses changed context and an already applied patch', () => {
  const [file] = parsePatch(patch)
  assert.throws(() => applyHunks('one\ntwo\nTHREE\nfour\n', file.hunks, 't'), /does not apply/)
  assert.throws(() => applyHunks('one\ntwo\nthree\ninserted\nfour\n', file.hunks, 't'), /already applied/)
})

test('applyPatch writes nothing when a later file fails', () => {
  const root = mkdtempSync(join(tmpdir(), 'apply-'))
  try {
    mkdirSync(join(root, 'pkg/lib'), { recursive: true })
    writeFileSync(join(root, 'pkg/lib/index.js'), original)
    writeFileSync(join(root, 'pkg/lib/other.js'), 'nothing to match\n')
    const two = patch + patch.replaceAll('index.js', 'other.js')
    assert.throws(() => applyPatch(root, two, 'two.patch'), /other\.js/)
    assert.equal(readFileSync(join(root, 'pkg/lib/index.js'), 'utf8'), original)
  } finally { rmSync(root, { recursive: true, force: true }) }
})

test('zip is byte-identical across runs and refuses symlinks', t => {
  const root = mkdtempSync(join(tmpdir(), 'zip-'))
  try {
    mkdirSync(join(root, 'src/b'), { recursive: true })
    writeFileSync(join(root, 'src/b/z.txt'), 'z')
    writeFileSync(join(root, 'src/a.txt'), 'a'.repeat(1000))
    makeZip(join(root, 'src'), join(root, '1.zip'))
    makeZip(join(root, 'src'), join(root, '2.zip'))
    const one = readFileSync(join(root, '1.zip'))
    assert.ok(one.equals(readFileSync(join(root, '2.zip'))))
    assert.ok(one.indexOf('a.txt') < one.indexOf('b/z.txt'), 'sorted entries')
    try { symlinkSync(join(root, 'src/a.txt'), join(root, 'src/link')) } catch { t.diagnostic('symlinks unavailable on this host; refusal not checked'); return }
    assert.throws(() => makeZip(join(root, 'src'), join(root, '3.zip')), /symlink/)
  } finally { rmSync(root, { recursive: true, force: true }) }
})
