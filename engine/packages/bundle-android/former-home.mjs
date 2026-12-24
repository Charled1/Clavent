// The app's package name was dev.claudephone. Chats that came over in a backup carry the old install's folder twice:
// in the name of their project folder and in the log's header, and dsh refuses a log whose two do not agree. Before dsh
// starts, those logs are pointed at this install's folder. One chat that fails stays as it is and is tried again next time.
import { existsSync, mkdirSync, readFileSync, readdirSync, renameSync, rmdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { constants, zstdCompressSync, zstdDecompressSync } from 'node:zlib'

const FORMER = 'dev.claudephone'
const PATHS = /(\/data\/(?:user\/0|data)\/)dev\.claudephone(?![\w.])/g
const FRAME = { params: { [constants.ZSTD_c_checksumFlag]: 1 } }

/** Latin-1 keeps every other byte as it is; the header line stays a frame of its own, as dsh writes it. */
function pointed(bytes, zstd, own) {
  const text = (zstd ? zstdDecompressSync(bytes) : bytes).toString('latin1')
  const moved = text.replace(PATHS, `$1${own}`)
  if (moved === text) return null
  if (!zstd) return Buffer.from(moved, 'latin1')
  const header = moved.indexOf('\n') + 1 || moved.length
  return Buffer.concat([moved.slice(0, header), moved.slice(header)].filter(Boolean).map(part => zstdCompressSync(Buffer.from(part, 'latin1'), FRAME)))
}

function moveSession(from, to, own) {
  for (const entry of readdirSync(from, { withFileTypes: true })) {
    if (!entry.isFile() || !/\.jsonl(\.zstd)?$/.test(entry.name)) continue
    const path = join(from, entry.name)
    const moved = pointed(readFileSync(path), entry.name.endsWith('.zstd'), own)
    if (moved === null) continue
    writeFileSync(`${path}.moved`, moved, { mode: 0o600 })
    renameSync(`${path}.moved`, path)
  }
  renameSync(from, to)
}

/** Returns how many chats moved. `dshHome` is `/data/user/0/<this app>/files/dsh-home`. */
export function moveFormerSessions(dshHome, own = /^\/data\/(?:user\/0|data)\/([\w.]+)\//.exec(dshHome)?.[1], log = line => process.stderr.write(`${line}\n`)) {
  const root = join(dshHome, 'sessions')
  if (!own || own === FORMER || !existsSync(root)) return 0
  let count = 0
  for (const name of readdirSync(root)) {
    const target = name.replace(/^(--data-(?:user-0|data)-)dev\.claudephone(?=-)/, `$1${own}`)
    if (target === name) continue
    mkdirSync(join(root, target), { recursive: true, mode: 0o700 })
    for (const id of readdirSync(join(root, name))) {
      const to = join(root, target, id)
      if (existsSync(to)) continue
      try {
        moveSession(join(root, name, id), to, own)
        count += 1
      } catch (error) {
        log(`[former-home] a chat could not be moved: ${error?.code ?? error?.name}`)
      }
    }
    try {
      rmdirSync(join(root, name))
    } catch { /* what could not move is still in it */ }
  }
  return count
}
