#!/usr/bin/env node
// Node port of jackwener/DSH-Android js/build-engine.sh + js/scripts/make-zip.py
// @ 283a6eafeba171f744951c0d4f3182e47f8f197f (Apache-2.0), adapted for claude-phone (Windows or Linux build host,
// no python/patch/tar needed).
//
//   node engine/scripts/build-engine.mjs [--out <dir>] [--work <dir>]
//     --out   default app/src/main/assets → engine.zip, engine.sha256 (sha256sum format)
//     --work  default build/dsh-engine    → stage/ (the engine tree; tests run against stage/node_modules),
//                                            engine-version.txt, size-report.txt
//
// Steps: npm ci (exact lockfile, production, no install scripts) → add our packages → add the sharp
// WebAssembly build → apply patches/ (all hunks checked first, exact context, no fuzz) → prune →
// verify (no symlinks, patch markers present) → deterministic zip + sha256.
import { execFileSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import {
  copyFileSync, cpSync, existsSync, lstatSync, mkdirSync, readFileSync, readdirSync, renameSync, rmSync, statSync, writeFileSync,
} from 'node:fs'
import { dirname, join, resolve, sep } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { crc32, deflateRawSync } from 'node:zlib'
import { checkProfile, composedProfile, parseRows } from './profile-check.mjs'

const ENGINE_DIR = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const REPO = resolve(ENGINE_DIR, '..')
/** Our packages, copied (never linked) into node_modules/<package name>. */
export const OUR_PKGS = ['bundle-android', 'plugin-guard', 'plugin-mode', 'plugin-account', 'llm-service-lite']

const log = message => process.stderr.write(`[build-engine] ${message}\n`)
class BuildError extends Error {}
const die = message => { throw new BuildError(message) }

// ── unified diff (patch -p1 --forward --fuzz=0) ─────────────────────────────

/** Parses a unified diff into per-file hunks (paths with the a/ b/ prefix stripped). */
export function parsePatch(text) {
  const files = []
  const lines = text.split('\n')
  let file
  for (let i = 0; i < lines.length; i += 1) {
    const line = lines[i]
    if (line.startsWith('--- ') && lines[i + 1]?.startsWith('+++ ')) {
      const target = lines[i + 1].slice(4).split('\t')[0].trim()
      if (!target.startsWith('b/')) die(`patch target ${target} is not b/-prefixed`)
      file = { path: target.slice(2), hunks: [] }
      files.push(file)
      i += 1
      continue
    }
    const m = /^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@/.exec(line)
    if (m) {
      if (file === undefined) die('hunk before any file header')
      const hunk = { oldStart: Number(m[1]), oldLines: m[2] === undefined ? 1 : Number(m[2]), newLines: m[4] === undefined ? 1 : Number(m[4]), old: [], new: [] }
      let o = 0; let n = 0
      while (o < hunk.oldLines || n < hunk.newLines) {
        i += 1
        const l = lines[i]
        if (l === undefined) die(`truncated hunk in ${file.path}`)
        if (l.startsWith('\\')) die(`"${l}" markers are not supported (${file.path})`)
        const tag = l[0] ?? ' '
        const body = l.slice(1)
        if (tag === ' ') { hunk.old.push(body); hunk.new.push(body); o += 1; n += 1 } else if (tag === '-') { hunk.old.push(body); o += 1 } else if (tag === '+') { hunk.new.push(body); n += 1 } else die(`bad hunk line in ${file.path}: ${JSON.stringify(l)}`)
      }
      file.hunks.push(hunk)
    }
  }
  return files
}

const matchesAt = (lines, at, want) => at >= 0 && at + want.length <= lines.length && want.every((l, k) => lines[at + k] === l)

/** Applies hunks to text with exact context (offsets allowed, no fuzz); throws on any mismatch. */
export function applyHunks(text, hunks, label) {
  const lines = text.split('\n')
  let shift = 0
  let floor = 0
  for (const [index, h] of hunks.entries()) {
    const expected = h.oldStart - 1 + shift
    let at = -1
    for (let d = 0; d <= lines.length; d += 1) {
      if (expected - d >= floor && matchesAt(lines, expected - d, h.old)) { at = expected - d; break }
      if (matchesAt(lines, expected + d, h.old)) { at = expected + d; break }
      if (expected - d < floor && expected + d > lines.length) break
    }
    if (at < 0) {
      const applied = h.new.length > 0 && lines.some((_, k) => matchesAt(lines, k, h.new))
      die(`${label}: hunk ${index + 1} ${applied ? 'is already applied' : 'does not apply'}`)
    }
    lines.splice(at, h.old.length, ...h.new)
    shift += h.new.length - h.old.length + (at - expected)
    floor = at + h.new.length
  }
  return lines.join('\n')
}

/**
 * Applies one patch file to `root`: every target must exist (a renamed content-hashed chunk
 * `name-XXXXXXXX.js` resolves to the single current chunk with the same stem), every hunk of every
 * file is checked before anything is written.
 */
export function applyPatch(root, patchText, name) {
  const results = []
  for (const f of parsePatch(patchText)) {
    let target = f.path
    if (!existsSync(join(root, target))) {
      const m = /^(.*)-[A-Za-z0-9_]{8}\.js$/.exec(target)
      const found = m === null ? [] : readdirSync(join(root, dirname(target))).filter(n => n.startsWith(m[1].split('/').pop() + '-') && /-[A-Za-z0-9_]{8}\.js$/.test(n))
      if (found.length !== 1) die(`patch ${name} targets ${target}, which this tree does not have (upgrade? rebase or drop the patch)`)
      target = `${dirname(target)}/${found[0]}`
      log(`  ${f.path} -> ${target} (content-hashed chunk renamed)`)
    }
    const prior = results.find(r => r.target === target)
    const text = prior?.text ?? readFileSync(join(root, target), 'utf8')
    const out = applyHunks(text, f.hunks, `patch ${name} (${target})`)
    if (prior) prior.text = out; else results.push({ target, text: out })
  }
  for (const r of results) writeFileSync(join(root, r.target), r.text)
}

// ── deterministic zip (make-zip.py) ──────────────────────────────────────────

/** Every regular file under dir (sorted relative posix paths); symlinks and other types are refused. */
export function listTree(dir, excludedRoots = new Set()) {
  const out = []
  const walk = rel => {
    for (const name of readdirSync(join(dir, rel)).sort()) {
      if (rel === '' && excludedRoots.has(name)) continue
      const r = rel === '' ? name : `${rel}/${name}`
      const st = lstatSync(join(dir, r))
      if (st.isSymbolicLink()) die(`symlink in engine tree: ${r}`)
      if (st.isDirectory()) walk(r)
      else if (st.isFile()) out.push(r)
      else die(`non-regular file in engine tree: ${r}`)
    }
  }
  walk('')
  return out.sort((a, b) => (a < b ? -1 : a > b ? 1 : 0))
}

/** 2025-01-01 00:00:00 in DOS format (make-zip.py FIXED_TIME). */
const DOS_TIME = 0
const DOS_DATE = ((2025 - 1980) << 9) | (1 << 5) | 1

/** Writes a deterministic zip (sorted entries, fixed time, unix modes 0644/0755, deflate level 9). */
export function makeZip(srcDir, outFile) {
  const entries = listTree(srcDir)
  if (entries.length > 0xffff) die(`too many files for a non-zip64 archive: ${entries.length}`)
  const tmp = `${outFile}.partial`
  const chunks = []
  const central = []
  let offset = 0
  for (const rel of entries) {
    const abs = join(srcDir, rel)
    const data = readFileSync(abs)
    const exec = process.platform !== 'win32' && (statSync(abs).mode & 0o111) !== 0
    const mode = exec ? 0o755 : 0o644
    const deflated = deflateRawSync(data, { level: 9 })
    const name = Buffer.from(rel, 'utf8')
    const crc = crc32(data) >>> 0
    if (offset > 0xffffffff || deflated.length > 0xffffffff) die('engine.zip exceeds 4 GiB (zip64 not supported)')
    const local = Buffer.alloc(30)
    local.writeUInt32LE(0x04034b50, 0); local.writeUInt16LE(20, 4); local.writeUInt16LE(0x0800, 6); local.writeUInt16LE(8, 8)
    local.writeUInt16LE(DOS_TIME, 10); local.writeUInt16LE(DOS_DATE, 12); local.writeUInt32LE(crc, 14)
    local.writeUInt32LE(deflated.length, 18); local.writeUInt32LE(data.length, 22); local.writeUInt16LE(name.length, 26); local.writeUInt16LE(0, 28)
    const cd = Buffer.alloc(46)
    cd.writeUInt32LE(0x02014b50, 0); cd.writeUInt16LE((3 << 8) | 20, 4); cd.writeUInt16LE(20, 6); cd.writeUInt16LE(0x0800, 8); cd.writeUInt16LE(8, 10)
    cd.writeUInt16LE(DOS_TIME, 12); cd.writeUInt16LE(DOS_DATE, 14); cd.writeUInt32LE(crc, 16); cd.writeUInt32LE(deflated.length, 20)
    cd.writeUInt32LE(data.length, 24); cd.writeUInt16LE(name.length, 28); cd.writeUInt32LE(((0o100000 | mode) << 16) >>> 0, 38); cd.writeUInt32LE(offset, 42)
    chunks.push(local, name, deflated)
    central.push(cd, name)
    offset += local.length + name.length + deflated.length
  }
  const cdSize = central.reduce((n, b) => n + b.length, 0)
  const end = Buffer.alloc(22)
  end.writeUInt32LE(0x06054b50, 0); end.writeUInt16LE(entries.length, 8); end.writeUInt16LE(entries.length, 10)
  end.writeUInt32LE(cdSize, 12); end.writeUInt32LE(offset, 16)
  writeFileSync(tmp, Buffer.concat([...chunks, ...central, end]))
  renameSync(tmp, outFile)
  return entries.length
}

// ── build ────────────────────────────────────────────────────────────────────

function run(cmd, args, opts = {}) {
  // npm is a .cmd shim on Windows: it needs a shell there (the arguments here are fixed flags).
  const stdio = ['ignore', 'inherit', 'inherit']
  if (process.platform === 'win32') execFileSync([cmd, ...args].join(' '), { stdio, shell: true, ...opts })
  else execFileSync(cmd, args, { stdio, ...opts })
}

const rm = p => rmSync(p, { recursive: true, force: true })
const children = dir => (existsSync(dir) ? readdirSync(dir) : [])

function walkDirs(dir, visit) {
  for (const name of readdirSync(dir)) {
    const p = join(dir, name)
    const st = lstatSync(p)
    if (st.isDirectory()) { if (visit(p, name, true) !== false) walkDirs(p, visit) } else visit(p, name, false)
  }
}

function duKb(dir) {
  let bytes = 0
  walkDirs(dir, (p, _n, isDir) => { if (!isDir) bytes += lstatSync(p).size })
  return Math.round(bytes / 1024)
}

/** Hash the same inputs as :app:buildDshEngine, excluding concurrent Kotlin build outputs. */
export function inputHash() {
  const h = createHash('sha256')
  const excluded = new Set(['test', 'node_modules', 'build', 'src', 'config', 'build.gradle.kts'])
  for (const rel of listTree(ENGINE_DIR, excluded)) {
    h.update(rel + '\0')
    h.update(readFileSync(join(ENGINE_DIR, rel)))
    h.update('\0')
  }
  return h.digest('hex')
}

/**
 * node_modules-relative package dirs the engine needs to run on this build host (Windows: koffi
 * FFI for file and session locks; Linux/macOS: the system addon for flock), which prune() removes
 * from the shipped tree.
 */
function hostNativePackages(nm) {
  const host = `${process.platform}-${process.arch}`
  const pick = (scope, test) => children(join(nm, scope)).filter(test).map(n => (scope === '' ? n : `${scope}/${n}`))
  return [
    ...pick('', n => n === 'koffi' || n === 'node-pty' || n.startsWith(`node-addon-require-builtin-${host}`)),
    ...pick('@koromix', n => n === `koffi-${host}`),
    ...pick('@deepseek-ai', n => n === `node-addon-system-${host}`),
  ]
}

function prune(nm, stage) {
  const rmPkg = (...names) => names.forEach(n => rm(join(nm, n)))
  rmPkg('@deepseek-ai/libreoffice-kit-wasm', '@deepseek-ai/dsh-experimental-cua-macos')
  for (const n of children(join(nm, '@deepseek-ai'))) if (n.startsWith('libreoffice-kit-')) rmPkg(`@deepseek-ai/${n}`)
  // The profile disables `llm-pi-ai` (and with it pi-ai's `anthropic` OAuth login): pi-ai and the
  // provider SDKs only it reaches (computed from the lockfile).
  const piOnly = execFileSync(process.execPath, [join(ENGINE_DIR, 'scripts/unreachable.mjs'), join(stage, 'package-lock.json'), '@earendil-works/pi-ai'], { encoding: 'utf8' })
    .split('\n').filter(Boolean)
  for (const key of piOnly) rm(join(stage, key))
  log(`pruned ${piOnly.length} packages only reachable through @earendil-works/pi-ai`)
  for (const n of children(join(nm, '@deepseek-ai'))) {
    // Desktop profiles only. The Android bundle uses phone-mcp and the native app UI.
    if (n === 'dsh-computer-use' || n === 'dsh-cua' || n.startsWith('dsh-cua-') || n === 'dsh-office-frame-forwarding-bundle' ||
        n === 'dsh-read-aloud' || n === 'dsh-read-aloud-bundle' || n.startsWith('dsh-client-ui-') || n.startsWith('dsh-experimental-client-ui-')) rmPkg(`@deepseek-ai/${n}`)
  }
  rmPkg('@deepseek-ai/dsh-web-frontend', '@deepseek-ai/dsh-experimental-inspector')
  for (const n of children(nm)) if (n.startsWith('sherpa-onnx') || n.startsWith('node-addon-require-builtin-') || n === 'esbuild') rmPkg(n)
  for (const n of children(join(nm, '@img'))) if (n.startsWith('sharp-') && n !== 'sharp-freebsd-wasm32' && n !== 'sharp-wasm32') rmPkg(`@img/${n}`)
  for (const n of children(join(nm, '@deepseek-ai'))) if (n.startsWith('node-addon-system-')) rmPkg(`@deepseek-ai/${n}`)
  for (const n of children(join(nm, '@koromix'))) if (n.startsWith('koffi-')) rmPkg(`@koromix/${n}`)
  for (const n of children(join(nm, '@vscode'))) if (n.startsWith('ripgrep-')) rmPkg(`@vscode/${n}`)
  rmPkg('@esbuild', '@vscode/ripgrep/bin', 'node-pty/prebuilds', 'node-pty/build', 'node-pty/third_party', 'node-pty/src', 'node-pty/deps', 'koffi/build', 'koffi/src')
  // claude-phone ships no dsh plugin manager (DSH-Android ran it on the bundled pnpm).
  rmPkg('pnpm')
  const nativeKeep = join(nm, '@img', 'sharp-wasm32')
  const docFile = n => /^(readme|changelog|contributing)/i.test(n) || /^history\.md$/i.test(n) || n === 'README.i18n.yaml'
  walkDirs(nm, (p, n, isDir) => {
    if (isDir) {
      if (n === 'prebuilds' || n === '.bin') { rm(p); return false }
      return true
    }
    if (/\.(node|dylib|dll|exe|pdb)$/.test(n) && !p.startsWith(nativeKeep + sep)) rm(p)
    else if (/\.(map|d\.ts|d\.mts|d\.cts|tsbuildinfo)$/.test(n) || docFile(n)) rm(p)
  })
  const pkgDirs = children(nm).flatMap(n => (n.startsWith('@') ? children(join(nm, n)).map(m => join(nm, n, m)) : n.startsWith('.') ? [] : [join(nm, n)]))
  for (const d of pkgDirs) for (const sub of ['docs', 'doc', 'test', 'tests', '__tests__', 'example', 'examples', 'benchmark', 'benchmarks', '.github']) rm(join(d, sub))
  const dropEmpty = dir => {
    for (const n of readdirSync(dir)) { const p = join(dir, n); if (lstatSync(p).isDirectory()) dropEmpty(p) }
    if (readdirSync(dir).length === 0) rmSync(dir, { recursive: true })
  }
  dropEmpty(nm)
}

/** Patch markers and entry points the shipped tree must have. */
function verify(nm, stage, dshVersion) {
  const has = (rel, needle) => existsSync(join(nm, rel)) && (needle === undefined || readFileSync(join(nm, rel), 'utf8').includes(needle))
  listTree(stage) // throws on any symlink or special file
  const checks = [
    ['@deepseek-ai/dsh/lib/bin.js', undefined, 'missing dsh entry point'],
    ['@deepseek-ai/node-addon-system/lib/flock.js', 'libdsh_flock.so', 'flock patch missing'],
    ['@deepseek-ai/dsh-official-bundles/lib/index.js', '"@dsh-android/bundle-android"', 'profile template patch missing'],
    ['@deepseek-ai/dsh-sdk-jsonrpc-server/lib/index.js', 'sdkExtensions', 'SDK extension patch missing'],
    ['node-addon-require-builtin/lib/index.js', 'expose-internals', 'require-builtin patch missing'],
    ['@deepseek-ai/dsh-sdk-jsonrpc-server/lib/index.js', 'promptTimeZone', 'SDK prompt time-zone patch missing'],
    ['@deepseek-ai/dsh-fs-local/lib/index.js', '__dshLinkFallbackCodes', 'fs-local hard-link fallback (patch 05) missing'],
    ['@deepseek-ai/dsh-time-context/package.json', undefined, 'time-context package missing'],
    ['@deepseek-ai/dsh-tool-ask-user/package.json', undefined, 'ask-user package missing'],
    ['@img/sharp-wasm32/package.json', undefined, 'sharp wasm build missing'],
    ['@snnh/dsh-llm-service-lite/lib/index.js', 'describeTransportCause', 'llm-service-lite transport-cause patch missing'],
    ['eventsource-parser/package.json', undefined, 'eventsource-parser missing'],
    ['@deepseek-ai/dsh-http-proxy/lib/index.js', 'patch 24', 'proxy direct-fallback patch (24) missing'],
    ['@deepseek-ai/dsh-tools/lib/index.js', 'js patch 19', 'tool owner patch (19) missing'],
    ['@deepseek-ai/dsh-sdk-jsonrpc-server/lib/index.js', 'js patch 21', 'SDK prompt steer patch (21) missing'],
    ['@dsh-android/bundle-android/main.mjs', undefined, 'engine entry main.mjs missing'],
    ['@deepseek-ai/dsh-sdk-jsonrpc-server/lib/index.js', 'claude-phone patch 90', 'approval arguments patch (90) missing in the SDK server'],
    ['@deepseek-ai/dsh-tools/lib/shared-DQyaYz78.js', 'claude-phone patch 90', 'approval arguments patch (90) missing in the tool pipeline'],
    ['@dsh-android/plugin-guard/index.js', 'claude-phone patch 91', 'no-auto-allow patch (91) missing in plugin-guard'],
    ['@dsh-android/plugin-guard/index.js', 'const TASK_READ_TOOLS', 'task read allow-list routing missing in plugin-guard'],
    ['@dsh-android/plugin-guard/index.js', 'unattended && TASK_READ_TOOLS.has(exec.name)', 'unattended read approval branch missing in plugin-guard'],
    ['@deepseek-ai/dsh-sdk-jsonrpc-server/lib/index.js', 'claude-phone patch 92', 'require-guard patch (92) missing in the SDK server'],
    ['@deepseek-ai/dsh-sdk-jsonrpc-server/lib/index.js', 'claude-phone patch 93', 'approval reason patch (93) missing in the SDK server'],
    ['@dsh-android/plugin-guard/index.js', 'claude-phone patch 93', 'approval reason patch (93) missing in plugin-guard'],
    ['@dsh-android/plugin-guard/index.js', 'export const ASK_FLOOR', 'plugin-guard lacks its fixed askTools floor'],
    ['@dsh-android/plugin-guard/paths.js', 'export function protectedPathVerdict', 'plugin-guard lacks the app-secret path guard'],
    ['@dsh-android/plugin-guard/screen-lease.js', 'export class ScreenLease', 'plugin-guard lacks the screen lease (E5)'],
    ['@dsh-android/plugin-guard/repeat-guard.js', 'export class RepeatGuard', 'plugin-guard lacks the loop guard (R20)'],
    ['@dsh-android/plugin-guard/todo-nudge.js', 'export class TodoNudge', 'plugin-guard lacks the todo nudge'],
  ['@dsh-android/plugin-guard/subagent-loop.js', 'export class SubagentLoopGuard', 'plugin-guard lacks the subagent loop guard'],
    ['@dsh-android/plugin-guard/tool-meta.js', 'export class SerialQueue', 'plugin-guard lacks the tool metadata reader (ADR-0050)'],
    ['@deepseek-ai/dsh-mcp-client/lib/index.js', 'claude-phone patch 26', 'tool metadata patch (26) missing in dsh-mcp-client'],
    ['@dsh-android/plugin-guard/jobs-ext.js', 'export function jobMethods', 'plugin-guard lacks the job card methods (E13)'],
  ]
  for (const n of [16, 17, 18, 22, 23]) checks.push(['@snnh/dsh-llm-service-lite/lib/index.js', `patch ${n}`, `llm-service-lite patch ${n} missing`])
  for (const [rel, needle, message] of checks) if (!has(rel, needle)) die(message)
  if (existsSync(join(nm, '@earendil-works/pi-ai')) || existsSync(join(nm, 'openai'))) die('provider SDK prune failed (pi-ai carries the anthropic OAuth login)')
  for (const gone of ['@dsh-android/plugin-device', '@dsh-android/plugin-extensions', 'pnpm']) if (existsSync(join(nm, gone))) die(`${gone} must not ship`)
  const profile = readFileSync(join(nm, '@dsh-android/bundle-android/cordis.patch.yml'), 'utf8')
  if (!/- id: llm-pi-ai\n {2}disabled: true/.test(profile)) die('llm-pi-ai (anthropic OAuth login) must stay disabled')
  // The composed profile keeps every writer gated (profile-check.mjs): android-guard mounted, tool-fs
  // applyPatch off, no terminal_* / str_replace_editor row.
  const problems = checkProfile(parseRows(composedProfile(nm, join(dirname(stage), 'profile-check'))))
  if (problems.length > 0) die(`composed android profile: ${problems.join('; ')}`)
  for (const d of readdirSync(join(nm, '@dsh-android'))) {
    const want = JSON.parse(readFileSync(join(nm, '@dsh-android', d, 'package.json'), 'utf8')).engines?.dsh
    if (want !== undefined && want !== dshVersion) die(`@dsh-android/${d} declares engines.dsh ${want}, but the engine bundles dsh ${dshVersion}`)
  }
}

export async function build({ out, work }) {
  const pkg = JSON.parse(readFileSync(join(ENGINE_DIR, 'package.json'), 'utf8'))
  const dshVersion = pkg.dependencies['@deepseek-ai/dsh']
  if (!/^\d+\.\d+\.\d+(-[0-9A-Za-z.]+)?$/.test(dshVersion)) die(`dsh must be pinned to an exact version (got ${dshVersion})`)
  const stage = join(work, 'stage')
  const nm = join(stage, 'node_modules')
  const tmp = join(work, 'tmp')
  mkdirSync(out, { recursive: true }); mkdirSync(tmp, { recursive: true })

  // ── 1. production install from the committed lockfile ──
  log(`npm ci @deepseek-ai/dsh@${dshVersion} (production, --ignore-scripts)`)
  rm(stage)
  mkdirSync(stage, { recursive: true })
  copyFileSync(join(ENGINE_DIR, 'package.json'), join(stage, 'package.json'))
  copyFileSync(join(ENGINE_DIR, 'package-lock.json'), join(stage, 'package-lock.json'))
  run('npm', ['ci', '--omit=dev', '--ignore-scripts', '--no-audit', '--no-fund', '--loglevel=error'], { cwd: stage, env: { ...process.env, TMPDIR: tmp } })

  // ── 2. our packages, copied (never linked) ──
  log(`adding ${OUR_PKGS.join(', ')}`)
  const stagePkg = JSON.parse(readFileSync(join(stage, 'package.json'), 'utf8'))
  for (const dir of OUR_PKGS) {
    const src = join(ENGINE_DIR, 'packages', dir)
    const manifest = JSON.parse(readFileSync(join(src, 'package.json'), 'utf8'))
    const dst = join(nm, manifest.name)
    for (const f of manifest.files) {
      mkdirSync(dirname(join(dst, f)), { recursive: true })
      copyFileSync(join(src, f), join(dst, f))
    }
    stagePkg.dependencies[manifest.name] = manifest.version
  }
  writeFileSync(join(stage, 'package.json'), JSON.stringify(stagePkg, null, 2) + '\n')
  // The vendored adapter's runtime dependencies must come from the lockfile-pinned tree.
  const { default: semver } = await import(pathToFileURL(join(nm, 'semver', 'index.js')).href)
  const lock = JSON.parse(readFileSync(join(stage, 'package-lock.json'), 'utf8')).packages
  const liteDeps = JSON.parse(readFileSync(join(nm, '@snnh/dsh-llm-service-lite/package.json'), 'utf8')).dependencies
  for (const [name, range] of Object.entries(liteDeps)) {
    const locked = lock[`node_modules/${name}`]
    let have; try { have = JSON.parse(readFileSync(join(nm, name, 'package.json'), 'utf8')).version } catch {}
    if (!locked || have !== locked.version || !semver.satisfies(have, range, { includePrerelease: true }))
      die(`llm-service-lite dependency ${name}@${range}: locked ${locked?.version}, installed ${have}`)
  }

  // ── 3. sharp WebAssembly build (attachment images on android; see patch 09) ──
  log('adding @img/sharp-freebsd-wasm32 closure (lockfile-pinned, integrity-checked)')
  execFileSync(process.execPath, [join(ENGINE_DIR, 'scripts/fetch-locked.mjs'), join(stage, 'package-lock.json'), nm,
    '@img/sharp-freebsd-wasm32', '@img/sharp-wasm32', '@emnapi/runtime', 'tslib'], { stdio: ['ignore', 'inherit', 'inherit'] })

  // ── 4. patches ──
  for (const name of readdirSync(join(ENGINE_DIR, 'patches')).filter(n => n.endsWith('.patch')).sort()) {
    log(`patch ${name}`)
    applyPatch(nm, readFileSync(join(ENGINE_DIR, 'patches', name), 'utf8'), name)
  }

  // ── 5. prune ──
  // The build host's own native packages are pruned from the shipped tree but kept aside: after the
  // zip is written they go back into stage/ so the engine tests can run it on this host.
  const overlay = join(work, 'host-overlay')
  rm(overlay)
  for (const rel of hostNativePackages(nm)) cpSync(join(nm, rel), join(overlay, rel), { recursive: true })
  log('pruning')
  const beforeKb = duKb(nm)
  prune(nm, stage)
  const afterKb = duKb(nm)

  // ── 6. verify ──
  verify(nm, stage, dshVersion)
  log('no symlinks; entry point and patches verified')

  // ── 7. version, zip, digest, report ──
  const engineVersion = `${dshVersion}-a${inputHash().slice(0, 10)}`
  writeFileSync(join(stage, 'engine-version.txt'), engineVersion + '\n')
  writeFileSync(join(work, 'engine-version.txt'), engineVersion + '\n')
  log(`engine version ${engineVersion}`)
  const zip = join(out, 'engine.zip')
  const files = makeZip(stage, zip)
  const sha = createHash('sha256').update(readFileSync(zip)).digest('hex')
  writeFileSync(join(out, 'engine.sha256'), `${sha}  engine.zip\n`)
  // stage/ = the zip's tree + the host test overlay (never zipped).
  if (existsSync(overlay)) cpSync(overlay, nm, { recursive: true })
  const report = [
    `clavent dsh engine ${engineVersion} (dsh ${dshVersion})`,
    `built on ${process.platform}-${process.arch}, node ${process.version}`,
    '',
    `node_modules before prune: ${Math.round(beforeKb / 1024)} MiB`,
    `node_modules after prune:  ${Math.round(afterKb / 1024)} MiB`,
    `files: ${files}, symlinks: 0`,
    `engine.zip: ${statSync(zip).size} bytes`,
    `sha256: ${sha}`,
    '',
  ].join('\n')
  writeFileSync(join(work, 'size-report.txt'), report)
  process.stderr.write(report)
  log(`done: ${zip}`)
  return { zip, sha, engineVersion, files }
}

function args(argv) {
  const opts = { out: join(REPO, 'app/src/main/assets'), work: join(REPO, 'build/dsh-engine') }
  for (let i = 0; i < argv.length; i += 1) {
    if (argv[i] === '--out') opts.out = resolve(argv[++i])
    else if (argv[i] === '--work') opts.work = resolve(argv[++i])
    else die(`unknown argument ${argv[i]}`)
  }
  return opts
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  try {
    await build(args(process.argv.slice(2)))
  } catch (error) {
    process.stderr.write(`[build-engine] ERROR: ${error instanceof BuildError ? error.message : error?.stack ?? error}\n`)
    process.exit(1)
  }
}
