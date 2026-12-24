// Adapted from jackwener/DSH-Android js/scripts/fetch-locked.mjs @ 283a6eafeba171f744951c0d4f3182e47f8f197f (Apache-2.0).
// Install lockfile-pinned packages that `npm ci` skips on the build host
// (e.g. os-restricted optional packages) into a node_modules tree, verifying
// each tarball's integrity against package-lock.json. Already-present packages
// at the locked version are left alone.
//   node fetch-locked.mjs <package-lock.json> <node_modules> <name>...
// claude-phone: downloads the lockfile's `resolved` URL with fetch() and unpacks the tarball in
// Node (no npm/tar child processes), so it behaves the same on Windows and Linux build hosts.
import { createHash } from 'node:crypto'
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join, posix } from 'node:path'
import { pathToFileURL } from 'node:url'
import { gunzipSync } from 'node:zlib'

/**
 * Regular files and directories of a .tgz, first path component stripped.
 * Symlinks, hard links and devices are refused (the engine tree must have none).
 * @returns {Array<{ path: string, mode: number, data: Buffer }>} the files.
 */
export function untgz(tgz) {
  const tar = gunzipSync(tgz)
  const files = []
  let longName
  let paxPath
  for (let off = 0; off + 512 <= tar.length;) {
    const h = tar.subarray(off, off + 512)
    if (h.every(b => b === 0)) break
    const str = (start, len) => { const s = h.subarray(start, start + len); const z = s.indexOf(0); return s.subarray(0, z < 0 ? len : z).toString('utf8') }
    const size = parseInt(str(124, 12).trim() || '0', 8)
    const type = String.fromCharCode(h[156] || 48)
    const body = tar.subarray(off + 512, off + 512 + size)
    off += 512 + Math.ceil(size / 512) * 512
    if (type === 'x') { paxPath = /(?:^|\n)\d+ path=([^\n]*)\n/.exec(body.toString('utf8'))?.[1]; continue }
    if (type === 'g') continue
    if (type === 'L') { longName = body.toString('utf8').replace(/\0.*$/s, ''); continue }
    const prefix = str(345, 155)
    const name = paxPath ?? longName ?? (prefix ? `${prefix}/${str(0, 100)}` : str(0, 100))
    paxPath = undefined; longName = undefined
    if (type === '5') continue
    if (type !== '0' && type !== '7') throw new Error(`tarball entry ${name}: type ${type} is not a regular file`)
    const rel = posix.normalize(name.split('/').slice(1).join('/'))
    if (rel === '.' || rel.startsWith('../') || posix.isAbsolute(rel)) throw new Error(`tarball entry ${name} escapes the package`)
    files.push({ path: rel, mode: parseInt(str(100, 8).trim() || '644', 8) & 0o777, data: Buffer.from(body) })
  }
  return files
}

async function main() {
  const [lockPath, modulesDir, ...names] = process.argv.slice(2)
  const lock = JSON.parse(readFileSync(lockPath, 'utf8')).packages
  for (const name of names) {
    const entry = lock[`node_modules/${name}`]
    if (entry === undefined) throw new Error(`${name} is not in ${lockPath}`)
    const dest = join(modulesDir, name)
    const manifest = join(dest, 'package.json')
    if (existsSync(manifest) && JSON.parse(readFileSync(manifest, 'utf8')).version === entry.version) {
      console.error(`[fetch-locked] ${name}@${entry.version} already installed`)
      continue
    }
    if (typeof entry.resolved !== 'string' || !entry.resolved.startsWith('https://')) throw new Error(`${name}: no https resolved URL in the lockfile`)
    const res = await fetch(entry.resolved)
    if (!res.ok) throw new Error(`${name}@${entry.version}: HTTP ${res.status} from ${entry.resolved}`)
    const tgz = Buffer.from(await res.arrayBuffer())
    const [algo, expected] = entry.integrity.split('-')
    const actual = createHash(algo).update(tgz).digest('base64')
    if (actual !== expected) throw new Error(`${name}@${entry.version}: integrity mismatch (lock ${expected}, got ${actual})`)
    const files = untgz(tgz)
    rmSync(dest, { recursive: true, force: true })
    for (const f of files) {
      const to = join(dest, f.path)
      mkdirSync(dirname(to), { recursive: true })
      writeFileSync(to, f.data, { mode: f.mode })
    }
    console.error(`[fetch-locked] ${name}@${entry.version} installed (${algo} verified)`)
  }
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) await main()
