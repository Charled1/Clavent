// claude-phone: app secrets the engine's own file tools may not touch (Task 11, fix round 1).
//
// The app passes the token holders in DSH_ANDROID_PROTECTED_PATHS (colon separated): its shared_prefs (phone-mcp
// bearer) and the legacy Claude Code config in proot. `/proc/<pid>/{environ,cmdline,mem}` are refused by rule: every
// engine process (chat, task, legacy CLI) carries a phone-mcp token in its environment, and all of them run as the
// app's uid. Shell commands and file writes are judged again in the app (DshApprovals); chat reads never reach
// the app, while unattended task reads are routed there by patch 91 for the task allow-list. Same uid is not a real
// boundary: this closes the direct paths only.
import { realpathSync } from 'node:fs'
import { basename, dirname, join, posix } from 'node:path'

/** Built-in file tools and the argument that names their path (dsh-tool-fs, dsh-tool-fs-search). */
export const FS_PATH_TOOLS = new Map([
  ['read', 'file_path'],
  ['read_image', 'file_path'],
  ['write', 'file_path'],
  ['edit', 'file_path'],
  ['grep', 'path'],
  ['glob', 'path'],
])
const SEARCH_TOOLS = new Set(['grep', 'glob'])
const PROC_SECRET = /^\/proc\/[^/]+(?:\/task\/[^/]+)?\/(?:environ|cmdline|mem)$/
const SECRET_SEGMENT = /(?:^|\/)(?:environ|shared_prefs|phone_mcp\.xml|\.claude\.json)(?:\/|$)/
const SECRET_TEXT = /(?<![\w.-])environ(?![\w-])|shared_prefs|phone_mcp|\.claude\.json|\/proc\/\S*\/(?:cmdline|mem)(?![\w-])/
// F1: engine secret env names and non-benign process.env reads in shell text (mirrors hardline.js).
const SECRET_ENV_TEXT = /DSH_ANDROID_KEY|[A-Za-z0-9_]*_AUTHORIZATION\b/
const PROCESS_ENV_BAD = /process\.env(?!\.(?:HOME|PATH|TMPDIR|USER|LOGNAME|SHELL|PWD|LANG|LANGUAGE|LC_ALL|TZ|TERM)(?![A-Za-z0-9_]))/

const under = (p, dir) => p === dir || p.startsWith(dir.endsWith('/') ? dir : dir + '/')

/** Resolve symlinks of the deepest existing ancestor (as plugin-guard's own realish). */
export function realish(p) {
  const rest = []
  let cur = p
  for (;;) {
    try { return join(realpathSync(cur), ...rest.reverse()) } catch {}
    const parent = dirname(cur)
    if (parent === cur) return p
    rest.push(basename(cur))
    cur = parent
  }
}

/** The protected roots from the environment, with Android's /data/data ↔ /data/user/0 alias and real paths. */
export function protectedRoots(value, real = realish) {
  const out = new Set()
  for (const raw of (value ?? '').split(':')) {
    const p = raw.trim().replace(/\/+$/, '')
    if (!p.startsWith('/')) continue
    const forms = [p]
    if (p.startsWith('/data/user/0/')) forms.push('/data/data/' + p.slice('/data/user/0/'.length))
    if (p.startsWith('/data/data/')) forms.push('/data/user/0/' + p.slice('/data/data/'.length))
    for (const f of forms) { out.add(f); out.add(real(f)) }
  }
  return [...out]
}

const verdict = (segment, summary) => ({ rule: 'app-secret', summary, segment })

/**
 * A file tool call that would read or write an app secret, or a search that would walk into one; else undefined.
 * `cwd` is the session's working directory (relative paths resolve against it).
 */
export function protectedPathVerdict(name, args, { cwd, roots, real = realish }) {
  const field = FS_PATH_TOOLS.get(name)
  if (field === undefined) return undefined
  const search = SEARCH_TOOLS.has(name)
  let p = args?.[field]
  if (typeof p !== 'string' || p.trim() === '') {
    if (!search) return undefined
    p = '.'
  }
  if (SECRET_SEGMENT.test(p)) return verdict(p, 'touches a file that holds an app secret')
  if (name === 'glob' && typeof args?.pattern === 'string' && SECRET_SEGMENT.test(args.pattern)) {
    return verdict(args.pattern, 'touches a file that holds an app secret')
  }
  const abs = posix.resolve(cwd ?? '/', p)
  for (const f of new Set([abs, real(abs)])) {
    if (PROC_SECRET.test(f) || roots.some(r => under(f, r))) return verdict(p, 'touches a file that holds an app secret')
    if (search && (under(f, '/proc') || under('/proc', f) || roots.some(r => under(r, f)))) {
      return verdict(p, 'searches a tree that holds an app secret')
    }
  }
  return undefined
}

/** Text-level backstop for shell commands (the app judges them in full). */
export function protectedShellVerdict(text, roots) {
  if (typeof text !== 'string') return undefined
  const flat = text.replace(/["'\\]/g, '')
  if (SECRET_TEXT.test(flat) || SECRET_ENV_TEXT.test(flat) || PROCESS_ENV_BAD.test(flat) || roots.some(r => flat.includes(r))) {
    return verdict(text, 'reads or writes an app secret')
  }
  return undefined
}

/**
 * E9 skill lifecycle: the folders the engine loads skills from (and their `skills-disabled` siblings), with the
 * /data/data alias and real paths. A skill lands there only when the user activates a draft in the app.
 */
export function skillRoots(env = process.env, real = realish) {
  const dirs = []
  for (const base of [env.HOME && `${env.HOME}/.dsh`, env.HOME && `${env.HOME}/.agents`, env.DSH_HOME]) {
    if (typeof base !== 'string' || !base.startsWith('/')) continue
    const b = base.replace(/\/+$/, '')
    dirs.push(`${b}/skills`, `${b}/skills-disabled`)
  }
  return protectedRoots(dirs.join(':'), real)
}

/** A `write`/`edit` into a skill folder; else undefined. Reads stay allowed. */
export function skillDirVerdict(name, args, { cwd, roots, real = realish }) {
  if (name !== 'write' && name !== 'edit') return undefined
  const p = args?.file_path
  if (typeof p !== 'string' || p.trim() === '') return undefined
  const abs = posix.resolve(cwd ?? '/', p)
  for (const f of new Set([abs, real(abs)])) {
    if (roots.some(r => under(f, r))) {
      return {
        rule: 'skill-dir',
        summary: 'writes into a skill folder',
        instead: 'Skills are never written in place: call the phone skill_propose tool with the name, description and body; the user reviews and activates the draft in Settings › MCP and Skills.',
        segment: p,
      }
    }
  }
  return undefined
}
