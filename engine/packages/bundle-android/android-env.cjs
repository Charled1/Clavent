// Copied from jackwener/DSH-Android js/packages/bundle-android/android-env.cjs @ 283a6eafeba171f744951c0d4f3182e47f8f197f (Apache-2.0).
'use strict'
// Preloaded by the app (`node --require …/android-env.cjs …/dsh/lib/bin.js`, EngineRuntimeEnv.nodeArgv).
//
// Android app processes are forked from zygote and run with AT_SECURE=1 in their auxv. Node then
// treats the process as privileged and its native SafeGetenv() refuses every environment lookup
// that goes through it, even though the variables are set (process.env still sees them). On the
// phone that silently disables:
//   - os.tmpdir() (TMPDIR)        -> '/tmp', which does not exist: spill-local's mkdtemp failed
//                                    with EACCES on every start, so the plugin never activated
//   - NODE_COMPILE_CACHE          -> no V8 code cache
//   - NODE_EXTRA_CA_CERTS         -> the exported Android CA store (user/corporate CAs) unused
//   - NODE_OPTIONS                -> handled by the app, which passes those flags in argv instead
// This preload restores the first three from process.env before dsh loads. It changes nothing
// when Node already honours the environment (host runs), unless DSH_ANDROID_ENV_FORCE=1 (tests).
//
// Time zone: Android has no TZ / /etc/localtime that Node's ICU reads, so the process would run
// in UTC (wrong dates in the prompt's time context, budget day rollover at UTC midnight). The app
// passes the device zone as TZ and DSH_ANDROID_TZ; if the zone ICU resolved differs (TZ unset
// or not honoured), assigning process.env.TZ makes Node reset ICU's default zone.

const os = require('node:os')
const { isMainThread } = require('node:worker_threads')
const env = process.env
// Workers re-run this preload (they need the tmpdir fix too); only the main thread logs.
const note = message => { if (isMainThread) process.stderr.write(`android-env: ${message}\n`) }

const wantZone = env.DSH_ANDROID_TZ || ''
if (wantZone !== '') {
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: wantZone }) // throws for an unknown zone
    if (Intl.DateTimeFormat().resolvedOptions().timeZone !== wantZone) {
      env.TZ = wantZone
      note(`time zone ${Intl.DateTimeFormat().resolvedOptions().timeZone} (from DSH_ANDROID_TZ)`)
    }
  } catch {
    note(`DSH_ANDROID_TZ=${JSON.stringify(wantZone)} is not a known time zone; using ${Intl.DateTimeFormat().resolvedOptions().timeZone}`)
  }
}
const tmp = env.TMPDIR
const gated = env.DSH_ANDROID_ENV_FORCE === '1' || (tmp !== undefined && tmp !== '' && os.tmpdir() !== tmp.replace(/(.)\/$/, '$1'))

if (gated) {
  const restored = []
  if (tmp) {
    const dir = tmp.length > 1 && tmp.endsWith('/') ? tmp.slice(0, -1) : tmp
    os.tmpdir = function tmpdir() { return dir }
    // `import { tmpdir } from 'node:os'` bindings follow the patched CommonJS export.
    require('node:module').syncBuiltinESMExports()
    restored.push('TMPDIR')
  }
  if (env.NODE_COMPILE_CACHE) {
    try {
      const r = require('node:module').enableCompileCache(env.NODE_COMPILE_CACHE)
      if (r && r.status !== undefined) restored.push('NODE_COMPILE_CACHE')
    } catch (error) {
      note(`compile cache unavailable: ${error && error.message}`)
    }
  }
  if (env.NODE_EXTRA_CA_CERTS) {
    try {
      const tls = require('node:tls')
      const pem = require('node:fs').readFileSync(env.NODE_EXTRA_CA_CERTS, 'utf8')
      const extra = pem.match(/-----BEGIN CERTIFICATE-----[\s\S]+?-----END CERTIFICATE-----/g) ?? []
      if (extra.length > 0) {
        tls.setDefaultCACertificates([...new Set([...tls.getCACertificates('default'), ...extra])])
        restored.push(`NODE_EXTRA_CA_CERTS(${extra.length})`)
      }
    } catch (error) {
      note(`extra CA certificates not loaded: ${error && error.message}`)
    }
  }
  note(`Node ignores the environment (AT_SECURE); restored ${restored.join(', ') || 'nothing'}`)
}

// ── claude-phone F1 (security review 2.0): engine secrets must not reach spawned children ──────────────
// The app puts provider keys (DSH_ANDROID_KEY_*) and MCP tokens (*_AUTHORIZATION) in this process's
// environment; the engine's own LLM/MCP clients read them in-process and must keep working. But children the
// engine spawns — the bash tool's shell, scripts the model runs — inherit that environment by default, so
// `echo $DSH_ANDROID_KEY_…`, `env` or `printenv` in the shell printed the secrets without any approval card.
// Strip secret-named variables from every spawned child's environment (fork excluded: it starts engine
// process trees, and a model-spawned node already runs with the stripped environment). The hardline floors
// (policy/Hardline.kt, plugin-guard) refuse commands that try to read the secrets anyway; this closes the
// path at the source. Node refuses non-enumerable/accessor process.env entries, so the filter has to sit
// on child_process instead — the preload runs before the bundle loads, so its named imports see the wrapped
// functions. Best-effort only: a failure here must never stop the engine from starting.
const isSecretEnvName = name => typeof name === 'string' && (name.startsWith('DSH_ANDROID_KEY') || name.endsWith('_AUTHORIZATION'))

const sanitizeEnv = envObj => {
  if (envObj === null || envObj === undefined || typeof envObj !== 'object') return envObj
  const out = {}
  for (const [k, v] of Object.entries(envObj)) {
    if (!isSecretEnvName(k)) out[k] = v
  }
  return out
}

try {
  const cp = require('node:child_process')
  if (!cp.__claventChildEnvSanitized) {
    const isOpts = v => v !== null && typeof v === 'object' && !Array.isArray(v)
    // Index of the options argument for each child_process signature (args array, then options, then callback).
    const afterArray = args => (isOpts(args[1]) || typeof args[1] === 'function' ? 1 : 2)
    const wrap = (fn, pick) => function wrapped(...args) {
      const i = pick(args)
      if (isOpts(args[i])) args[i] = { ...args[i], env: sanitizeEnv(args[i].env ?? process.env) }
      else args.splice(i, 0, { env: sanitizeEnv(process.env) })
      return fn.apply(this, args)
    }
    cp.spawn = wrap(cp.spawn, afterArray)
    cp.spawnSync = wrap(cp.spawnSync, afterArray)
    cp.exec = wrap(cp.exec, () => 1)
    cp.execSync = wrap(cp.execSync, () => 1)
    cp.execFile = wrap(cp.execFile, afterArray)
    cp.execFileSync = wrap(cp.execFileSync, afterArray)
    cp.__claventChildEnvSanitized = true
  }
} catch (error) {
  note(`child environment sanitizer unavailable: ${error && error.message}`)
}

module.exports = { isSecretEnvName, sanitizeEnv }
