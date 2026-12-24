#!/usr/bin/env node
// Deterministic zip of a directory tree (Node port of DSH-Android js/scripts/make-zip.py,
// Apache-2.0, DSH_REF 69ebd40): sorted entries, fixed timestamps, unix permission bits
// preserved, regular files only — symlinks are rejected.
//   node make-zip.mjs <src-dir> <out.zip>
import { deflateRawSync } from 'node:zlib'
import { crc32 } from 'node:zlib'
import { closeSync, lstatSync, mkdirSync, openSync, readdirSync, readFileSync, renameSync, statSync, writeSync } from 'node:fs'
import { dirname, join, relative, sep } from 'node:path'

const FIXED_DOS_TIME = 0 // 00:00:00
const FIXED_DOS_DATE = (45 << 9) | (1 << 5) | 1 // 2025-01-01

/** Depth-first file list, byte-sorted by the zip-relative path (Python's os.walk + sort). */
function entriesOf(src) {
  const out = []
  const walk = dir => {
    for (const name of readdirSync(dir)) {
      const full = join(dir, name)
      const st = lstatSync(full)
      if (st.isDirectory()) walk(full)
      else if (st.isFile()) out.push(full)
      else throw new Error(`non-regular file in engine tree: ${full}`)
    }
  }
  walk(src)
  return out.sort((a, b) => zipPath(src, a).localeCompare(zipPath(src, b), 'en'))
}

const zipPath = (src, full) => relative(src, full).split(sep).join('/')

function main() {
  const [src, out] = process.argv.slice(2)
  const central = []
  const parts = []
  let offset = 0
  for (const full of entriesOf(src)) {
    const st = lstatSync(full)
    if (!st.isFile()) throw new Error(`symlink or special file in engine tree: ${full}`)
    const rel = zipPath(src, full)
    const data = readFileSync(full)
    // Zip entries are raw deflate (no zlib header): ZipInputStream on the phone reads them that way.
    const compressed = deflateRawSync(data, { level: 9 })
    const crc = crc32(data) >>> 0
    const name = Buffer.from(rel, 'utf8')
    const mode = (st.mode & 0o111) !== 0 ? 0o755 : 0o644
    const local = Buffer.alloc(30)
    local.writeUInt32LE(0x04034b50, 0)
    local.writeUInt16LE(20, 4) // version needed
    local.writeUInt16LE(0, 6) // flags
    local.writeUInt16LE(8, 8) // deflate
    local.writeUInt16LE(FIXED_DOS_TIME, 10)
    local.writeUInt16LE(FIXED_DOS_DATE, 12)
    local.writeUInt32LE(crc, 14)
    local.writeUInt32LE(compressed.length, 18)
    local.writeUInt32LE(data.length, 22)
    local.writeUInt16LE(name.length, 26)
    local.writeUInt16LE(0, 28)
    parts.push(local, name, compressed)

    const dir = Buffer.alloc(46)
    dir.writeUInt32LE(0x02014b50, 0)
    dir.writeUInt16LE(20, 4) // version made by
    dir.writeUInt16LE(20, 6) // version needed
    dir.writeUInt16LE(0, 8)
    dir.writeUInt16LE(8, 10)
    dir.writeUInt16LE(FIXED_DOS_TIME, 12)
    dir.writeUInt16LE(FIXED_DOS_DATE, 14)
    dir.writeUInt32LE(crc, 16)
    dir.writeUInt32LE(compressed.length, 20)
    dir.writeUInt32LE(data.length, 24)
    dir.writeUInt16LE(name.length, 28)
    dir.writeUInt16LE(0, 30) // extra
    dir.writeUInt16LE(0, 32) // comment
    dir.writeUInt16LE(0, 34) // disk
    dir.writeUInt16LE(0, 36) // internal attrs
    dir.writeUInt32LE(((0o100000 | mode) << 16) >>> 0, 38) // external attrs: S_IFREG | mode (unsigned)
    dir.writeUInt32LE(offset, 42)
    central.push(Buffer.concat([dir, name]))
    offset += local.length + name.length + compressed.length
  }

  const centralBuf = Buffer.concat(central)
  const end = Buffer.alloc(22)
  end.writeUInt32LE(0x06054b50, 0)
  end.writeUInt16LE(0, 4)
  end.writeUInt16LE(0, 6)
  end.writeUInt16LE(central.length, 8)
  end.writeUInt16LE(central.length, 10)
  end.writeUInt32LE(centralBuf.length, 12)
  end.writeUInt32LE(offset, 16)
  end.writeUInt16LE(0, 20)

  mkdirSync(dirname(out), { recursive: true })
  const tmp = `${out}.partial`
  const fd = openSync(tmp, 'w')
  writeSync(fd, Buffer.concat([...parts, centralBuf, end]))
  closeSync(fd)
  renameSync(tmp, out)
}

main()
