// The app unpacks engine.zip with java.util.zip.ZipInputStream, which reads entries as raw deflate.
// A zlib-wrapped stream (deflateSync) fails there with "invalid stored block lengths" (bug 2026-11-26).
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { mkdtempSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { inflateRawSync } from 'node:zlib'

const HERE = dirname(fileURLToPath(import.meta.url))

test('entries are raw deflate that a zip reader can inflate', () => {
  const root = mkdtempSync(join(tmpdir(), 'mkzip-'))
  const src = join(root, 'src')
  mkdirSync(join(src, 'lib'), { recursive: true })
  const body = 'hello engine\n'.repeat(50)
  writeFileSync(join(src, 'lib', 'a.txt'), body)
  const out = join(root, 'out.zip')
  const r = spawnSync(process.execPath, [join(HERE, '..', 'scripts', 'make-zip.mjs'), src, out], { encoding: 'utf8' })
  assert.equal(r.status, 0, r.stderr)
  const zip = readFileSync(out)
  assert.equal(zip.readUInt32LE(0), 0x04034b50)
  const compressedSize = zip.readUInt32LE(18)
  const nameLen = zip.readUInt16LE(26)
  const extraLen = zip.readUInt16LE(28)
  const start = 30 + nameLen + extraLen
  assert.equal(zip.subarray(30, 30 + nameLen).toString(), 'lib/a.txt')
  const data = inflateRawSync(zip.subarray(start, start + compressedSize))
  assert.equal(data.toString(), body)
})
