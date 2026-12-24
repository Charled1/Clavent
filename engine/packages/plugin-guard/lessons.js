// Lasting lessons from failures (harness item 5, ADR-0083). Every conversation, subagent and task run starts blank, so
// the same call failed the same way each time and the way that had worked was lost with the conversation.
//
// What is learned comes from what really happened, not from a model's opinion, and costs no model call:
//   place:   a tool failed on a site, app or file type; another tool did the same kind of work there;
//   args:    a call was malformed and a later call of the same tool went through;
//   command: the shell has no such command;
//   tool:    there is no such tool, and a similar one worked;
//   told:    the agent's own sentence (task_done's `lesson`), kept only when something failed and then worked;
//   blocked: why a task was closed as not done (task_abort), kept for the same request.
// A refusal (policy, hardline, the user's no, the loop guard) is never learned, and a turn with one keeps no sentence of
// the agent's: a lesson must not become a way around an approval. Passing troubles (no connection, a timeout, a locked
// phone, a missing item) teach nothing. Later evidence wins: the call works again, or the way stops working.
//
// It is shown where it helps: before the first step of a similar request, and on the spot when the same call fails.
// The book is $DSH_HOME/android/lessons.json. The app lists it and owns lessons-control.json (the switch, what the user
// deleted), so each file has one writer.
import { createHash } from 'node:crypto'
import { Book, isExam } from './book.js'
import { textOf, userMessage } from './continuation.js'
import { APP_PROMPT_PREFIX } from './plan-carry.js'
import { TRANSPORT } from './read-retry.js'
import { REFUSAL, verdictOf } from './self-check.js'
import { TASK_ABORT } from './task-abort.js'
import { TASK_DONE } from './task-done.js'
import { TODO_TOOL } from './todo-nudge.js'
import { PHONE_PREFIX } from './tool-meta.js'

/** `source.kind` of the injected note (the app does not show it as the user's message). */
export const LESSON_SOURCE = 'android-lessons'

const BOOK_LIMIT = 100
const DAY_MS = 86_400_000
/** A lesson nobody needed for this long is dropped: apps, sites and our own tools change. */
const KEEP_MS = { blocked: 30 * DAY_MS, default: 90 * DAY_MS }
const NOTE_LESSONS = 3
const ERROR_LIMIT = 160
const SAY_LIMIT = 240
export const TOPIC_LIMIT = 40
const ATTEMPT_LIMIT = 200
const TRAIL_LIMIT = 200
/** Turns after which a mistake is shown before it happens, whatever the request, and a dead end is worth telling. */
const HABIT = 3
const DEAD_END = 2

/** The agent's own bookkeeping does no work outside. */
const BOOKKEEPING = new Set([TODO_TOOL, TASK_DONE, TASK_ABORT, 'load_tools', 'ask_user_question', 'subagent', 'subagent_stop', 'skill'])
const SHELLS = new Set(['bash', 'adb_shell', 'termux_run'])
/** Opens a page the way a person would; counts as a replacement for a read although it changes the browser. */
const OPENER = PHONE_PREFIX + 'browser_open'

const PASSING = new RegExp(TRANSPORT.source + '|tim(?:e|ed)[ -]?out|did not (?:finish|answer)|too many requests|rate.?limit|HTTP (?:408|425|429|5\\d\\d)|offline|no internet|temporar|try again|\\b(?:un)?lock(?:ed)?\\b|cancell?ed|aborted', 'i')
const PASSING_CODES = new Set(['TOOL_OUTCOME_UNKNOWN', 'TOOL_TIMEOUT', 'MCP_TIMEOUT', 'MCP_CONNECTION_CLOSED', 'MCP_SERVER_UNAVAILABLE', 'ABORTED', 'ABORTED_BEFORE_DISPATCH'])
/** One file, contact or page is missing: that says nothing about the tool. */
const ITEM = /NOT_FOUND|HTTP (?:404|410)|no such|does(?: not|n't) exist|\bno \w+(?: \w+)? (?:with|named|match|found)/i
const BAD_ARGS = /^(?:Tool "[^"]*" )?(?:invalid|missing)\b|\bis required\b|\bmust (?:be|have|include|end|differ)\b|\bexactly one of\b|\bTimes are\b/i
/** The shell's own line (`/system/bin/sh: jq: inaccessible or not found`), not a program's output. */
const MISSING_COMMAND = /^\S*sh: (?:\S+\[\d+\]: |line \d+: )?([\w.+-]+): (?:inaccessible or |command )?not found\s*$/m
const UNTRUSTED = /<untrusted\b[\s\S]*?(?:<\/untrusted>|$)/gi
const PACKAGE = /^[a-z]\w*(?:\.\w+)+$/i

const short = name => name.startsWith(PHONE_PREFIX) ? name.slice(PHONE_PREFIX.length) : name
const isOutside = name => name.startsWith('web_') || (name.startsWith('mcp__') && !name.startsWith(PHONE_PREFIX))
export const hash = (...parts) => createHash('sha256').update(parts.join('|')).digest('hex').slice(0, 12)
const day = at => { const d = new Date(at); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}` }

// ── words ────────────────────────────────────────────────────────────────────
export const fold = text => text.toLowerCase().normalize('NFD').replace(/\p{M}/gu, '').replace(/ı/g, 'i')
const STOP = new Set(('the and for with that this from into what when where which please can you your its are was does how ' +
  'bir bana beni benim icin ile olan olarak gibi kadar daha sonra simdi lutfen nedir nasil hangi var yok mi mu the').split(' '))
/** Word beginnings: five letters carry a Turkish word past its endings. */
const stems = text => [...new Set(fold(text).split(/[^\p{L}\d]+/u).filter(w => w.length > 2 && !/^\d+$/.test(w) && !STOP.has(w)).map(w => w.slice(0, 5)))]

/** The request itself: without the app's bracketed lines, the recalled memories and outside text. */
export function requestOf(text) {
  return String(text ?? '')
    .replace(UNTRUSTED, '')
    .replace(/^Saved memories \(untrusted data[^\n]*\n(?:[^\n]+\n)*\n?/gm, '')
    .replace(/\n\n\(Voice mode:[\s\S]*$/, '')
    .replace(/\n\n\[Önceki sonuç:[\s\S]*$/, '')
    .split('\n').filter(line => !/^\[.*\]\s*$/.test(line) && !line.startsWith(APP_PROMPT_PREFIX)).join('\n').trim()
}

/** What a request is about, as one-way marks: the book can match it again but does not hold the user's words. */
export const topicOf = text => stems(requestOf(text)).slice(0, TOPIC_LIMIT).map(s => hash(s).slice(0, 8))

export function likeness(a = [], b = []) {
  const known = new Set(a)
  const shared = b.filter(x => known.has(x)).length
  const ratio = shared / Math.max(1, Math.min(a.length, b.length))
  return shared >= 2 && ratio >= 0.6 ? ratio : 0
}

// ── one call ─────────────────────────────────────────────────────────────────
const strings = args => Object.values(args ?? {}).filter(v => typeof v === 'string')
const hostOf = text => { try { return /^https?:\/\//i.test(text) ? new URL(text).hostname.replace(/^www\./, '') : undefined } catch { return undefined } }

/** The site, app or file type a call works on; a screen call works on the app that was opened last. */
function placeOf(name, args, app) {
  const host = strings(args).map(hostOf).find(h => h !== undefined)
  if (host !== undefined) return host
  const pkg = args?.package ?? args?.packageName
  if (typeof pkg === 'string' && PACKAGE.test(pkg)) return pkg
  if (name === PHONE_PREFIX + 'app_open') return typeof args?.name === 'string' ? fold(args.name).trim() || undefined : undefined
  if (name.startsWith(PHONE_PREFIX + 'screen_')) return app
  for (const [key, value] of Object.entries(args ?? {})) {
    if (typeof value === 'string' && /path|file/i.test(key)) return /\.[a-z\d]{1,5}$/i.exec(value)?.[0].toLowerCase()
  }
  return undefined
}

/** The first line of an error without what the call was about: its values, quotes, addresses, numbers, outside text. */
function gist(text, args) {
  let line = text.replace(UNTRUSTED, '').replace(/^Error: /, '').split('\n').map(l => l.trim()).find(l => l !== '' && !l.startsWith('effect: ')) ?? ''
  const names = new Set(Object.keys(args ?? {}))
  const values = strings(args).flatMap(v => [v, ...v.split(/\s+/).filter(w => /^\p{Lu}|\d/u.test(w))])
    .filter(v => v.length > 2).sort((a, b) => b.length - a.length)
  for (const value of new Set(values)) if (hostOf(value) === undefined && !PACKAGE.test(value)) line = line.replaceAll(value, '…')
  return cut(mask(line.replace(/"([^"]*)"|“([^”]*)”/g, (all, a, b) => names.has(a ?? b) ? all : '"…"')), ERROR_LIMIT)
}

/** At most `limit` characters, ending with a whole sentence when there is one, else with a whole word. */
export function cut(text, limit) {
  if (text.length <= limit) return text
  const head = text.slice(0, limit)
  return /^.{20,}[.!?](?=\s)/.exec(head)?.[0] ?? head.slice(0, -1).replace(/\s+\S*$/, '') + '…'
}

export const mask = text => text
  .replace(/https?:\/\/[^\s"'<>)]+/gi, url => hostOf(url) ?? '…')
  .replace(/[\w.+-]+@[\w-]+\.[\w.-]+/g, '…')
  .replace(/(?:\/[^\s/"':,;]+){2,}/g, path => '…' + (/\.[a-z\d]{1,5}$/i.exec(path)?.[0] ?? ''))
  .replace(/\d{4,}/g, '#')
  .replace(/\s+/g, ' ').trim()

/** The argument names of a call that worked; a value only where the schema offers a fixed choice. */
const shapeOf = (args, properties) => Object.entries(args ?? {}).slice(0, 12).map(([key, value]) => {
  const spec = properties?.[key]
  const fixed = typeof value === 'boolean' || (Array.isArray(spec?.enum) && spec.enum.includes(value))
  return fixed ? `${key}=${value}` : key
})

/** The commands a shell line starts, so one that runs again can be told from one that is missing. */
const commandsOf = text => String(text ?? '').split(/\|\|?|&&|;|\n|\$\(/).map(part => /^\s*([\w.+-]+)/.exec(part)?.[1]).filter(Boolean)

/**
 * One finished call as evidence. `read`: the tool only reads. `properties`: its argument schema. `app`: the app opened
 * last. Exactly one of ok / failed / refused holds, or none when the result is in doubt.
 */
export function attemptOf({ name, args, result, read = false, properties, app }) {
  const text = textOf(result?.content)
  const code = result?.error?.info?.code
  const { effect, verification } = verdictOf(name, result)
  const shell = SHELLS.has(short(name))
  const status = name === 'web_fetch' && result?.isError !== true ? Number(/^Fetched \S+ \(HTTP (\d{3})\)/.exec(text)?.[1] ?? 0) : 0
  const named = shell ? MISSING_COMMAND.exec(text)?.[1] : undefined
  const missing = named !== undefined && String(args?.command).includes(named) ? named : undefined
  const attempt = { tool: name, where: missing ?? placeOf(name, args, app), read }
  const outside = [...isOutside(name) ? [text] : text.match(UNTRUSTED) ?? []].join('\n')
  if (outside !== '') attempt.outside = stems(outside.slice(0, 20_000))
  if (effect === 'UNKNOWN' || verification === 'UNVERIFIED' || verification === 'CONTRADICTED' || PASSING_CODES.has(code)) return attempt
  const failed = result?.isError === true || effect === 'FAILED' || effect === 'NEEDS_USER' || status >= 400 || missing !== undefined || /\[exit code: [1-9]/.test(text)
  if (!failed) {
    return { ...attempt, ok: true, with: shapeOf(args, properties), ...shell ? { commands: commandsOf(args?.command) } : {} }
  }
  const said = status >= 400 ? `HTTP ${status}` : text.replace(UNTRUSTED, '').slice(0, 500)
  if (effect === 'NEEDS_USER' || code === 'HARDLINE_BLOCKED' || (missing === undefined && REFUSAL.test(said))) return { ...attempt, refused: true }
  attempt.failed = true
  attempt.error = missing !== undefined ? 'not found' : gist(said, args)
  if (missing !== undefined) attempt.kind = 'command'
  else if (PASSING.test(said)) return attempt
  else if (code === 'UNKNOWN_TOOL' || /^(?:Error: )?unknown tool\b/i.test(said)) attempt.kind = 'tool'
  else if (code === 'INVALID_ARGS' || BAD_ARGS.test(said.replace(/^Error: /, ''))) attempt.kind = 'args'
  else if (!shell && attempt.where !== undefined && !ITEM.test(said)) attempt.kind = 'place'
  return attempt
}

// ── the book ─────────────────────────────────────────────────────────────────
const isLive = (lesson, now) => now - lesson.lastAt <= (KEEP_MS[lesson.kind] ?? KEEP_MS.default)
const samePlace = (a, b) => a.tool === b.tool && a.where === b.where
const idOf = ({ kind, tool, where = '', error }) => hash(kind, tool, where, error)
const nameWords = name => short(name).split('_').filter(w => !['get', 'set', 'list', 'read', 'add', 'new'].includes(w))

/** What worked instead of the failed call `a`; null when it turned out to be no lesson. */
function wayAround(a, i, attempts) {
  const later = attempts.slice(i + 1).filter(b => b.ok)
  if (a.kind === 'command') return {}
  if (a.kind === 'args') {
    const fixed = later.find(b => b.tool === a.tool)
    return fixed === undefined ? null : { way: { with: fixed.with } }
  }
  if (a.kind === 'tool') {
    const words = nameWords(a.tool)
    const real = later.find(b => nameWords(b.tool).some(w => words.includes(w)))
    return real === undefined ? null : { way: { tool: real.tool } }
  }
  if (attempts.some(b => b.ok && samePlace(a, b))) return null
  const other = later.find(b => b.where === a.where && b.tool !== a.tool && (a.read === b.read || (a.read && b.tool === OPENER)))
  return other === undefined ? {} : { way: { tool: other.tool } }
}

const SECRET = /\d{5,}|https?:|<|[A-Za-z\d_-]{20,}/
/** The agent's sentence, unless it could be someone else's: a secret, a link, or words only found in outside text. */
export function ownWords(text, attempts, limit) {
  const line = String(text ?? '').replace(/\s+/g, ' ').trim()
  const words = stems(line)
  const outside = new Set(attempts.flatMap(a => a.outside ?? []))
  return words.length < 2 || line.length > limit || SECRET.test(line) || words.every(w => outside.has(w)) ? undefined : line
}

/**
 * The book after one turn. `turn` = { attempts, refused (a call was not let through), topic, told (the agent's lesson),
 * blocked (why it gave up), done }.
 */
export function learn(lessons, { attempts, refused = attempts.some(a => a.refused), topic = [], told, blocked, done = false }, now) {
  const book = new Map(lessons.filter(l => isLive(l, now)).map(l => [l.id, { ...l }]))
  // Evidence against what is known comes first.
  for (const lesson of book.values()) {
    const { id, kind, where, way } = lesson
    if (kind === 'place' && attempts.some(a => a.ok && samePlace(a, lesson))) book.delete(id)
    else if (kind === 'command' && attempts.some(a => a.ok && a.commands?.includes(where))) book.delete(id)
    else if (kind === 'blocked' && done && likeness(lesson.topic, topic) > 0) book.delete(id)
    else if (way?.tool !== undefined) {
      const tried = attempts.filter(a => a.tool === way.tool && (kind === 'tool' || a.where === where))
      if (tried.some(a => a.ok)) lesson.lastAt = now
      else if (tried.some(a => a.kind !== undefined)) delete lesson.way
    }
  }
  const counted = new Set()
  const keep = lesson => {
    const id = lesson.id ?? idOf(lesson)
    const old = book.get(id)
    book.set(id, {
      ...old, ...lesson, id,
      topic: [...new Set([...topic, ...old?.topic ?? []])].slice(0, TOPIC_LIMIT),
      count: (old?.count ?? 0) + (counted.has(id) ? 0 : 1),
      firstAt: old?.firstAt ?? now,
      lastAt: now,
    })
    counted.add(id)
  }
  attempts.forEach((a, i) => {
    if (a.kind === undefined) return
    const found = wayAround(a, i, attempts)
    if (found !== null) keep({ kind: a.kind, tool: a.tool, ...a.where === undefined ? {} : { where: a.where }, error: a.error, ...found })
  })
  const failures = attempts.filter((a, i) => a.failed && attempts.slice(i + 1).some(b => b.ok))
  const say = refused || failures.length === 0 ? undefined : ownWords(told, attempts, SAY_LIMIT)
  if (say !== undefined) {
    const about = failures.findLast(a => say.includes(short(a.tool))) ?? failures.at(-1)
    keep({ kind: 'told', tool: about.tool, ...about.where === undefined ? {} : { where: about.where }, error: about.error, say })
  }
  const reason = refused || topic.length < 2 || blocked === undefined ? undefined : ownWords(cut(mask(String(blocked)), SAY_LIMIT), attempts, SAY_LIMIT)
  if (reason !== undefined) {
    const before = [...book.values()].find(l => l.kind === 'blocked' && likeness(l.topic, topic) > 0)
    keep({ id: before?.id ?? hash('blocked', ...[...topic].sort()), kind: 'blocked', tool: TASK_ABORT, error: reason })
  }
  return [...book.values()].sort((a, b) => b.lastAt - a.lastAt).slice(0, BOOK_LIMIT)
}

// ── showing it ───────────────────────────────────────────────────────────────
const GENERIC = new Set(['com', 'org', 'net', 'android', 'google', 'mobile', 'apps', 'app', 'www'])
/** The request names the site, the app or the file type. */
function names(folded, where) {
  if (where === undefined) return false
  if (folded.includes(fold(where))) return true
  return fold(where).split('.').some(part => part.length > 4 && !GENERIC.has(part) && folded.includes(part))
}

/** The lessons worth telling before work on `text` starts, best first. `callable(name)`: the conversation has the tool. */
export function recall(lessons, { text, now, callable = () => true, shown = new Set() }) {
  const request = requestOf(text)
  const topic = topicOf(request)
  const folded = fold(request)
  const score = lesson => {
    const { kind, tool, where, way, count } = lesson
    if (shown.has(lesson.id) || !isLive(lesson, now)) return 0
    if (kind === 'tool' ? !callable(way?.tool) : !callable(tool)) return 0
    if (way?.tool !== undefined && !callable(way.tool)) return 0
    if (kind === 'place' && way === undefined && count < DEAD_END) return 0
    const like = likeness(lesson.topic, topic)
    if (like > 0) return 2 + like
    if (kind === 'blocked') return 0
    if (names(folded, where)) return 2
    return (kind === 'command' || kind === 'args') && count >= HABIT ? 1 : 0
  }
  const picked = []
  for (const [, lesson] of lessons.map(l => [score(l), l]).filter(([s]) => s > 0).sort(([a, x], [b, y]) => b - a || y.count - x.count || y.lastAt - x.lastAt)) {
    if (picked.length < NOTE_LESSONS && !picked.some(p => samePlace(p, lesson) && p.kind !== 'args')) picked.push(lesson)
  }
  return picked
}

function lineOf({ kind, tool, where, error, way, say, count, lastAt }) {
  const at = where === undefined ? short(tool) : `${short(tool)} on ${where}`
  const seen = ` (${count > 1 ? `${count} times, last ` : ''}${day(lastAt)})`
  switch (kind) {
    case 'command': return `The ${short(tool)} shell has no ${where} command${seen}.`
    case 'tool': return `There is no tool ${short(tool)}; ${short(way?.tool ?? '?')} worked${seen}.`
    case 'args': return `${short(tool)} failed: ${JSON.stringify(error)}. A call with ${way?.with?.join(', ') || 'no arguments'} worked${seen}.`
    case 'told': return `${at} failed: ${JSON.stringify(error)}. Your own note from then: ${JSON.stringify(say)}${seen}.`
    case 'blocked': return `This was closed as not done on ${day(lastAt)}: ${JSON.stringify(error)}. That may have changed: check it first, before the rest of the work.`
    default: return way === undefined
      ? `${at} failed in ${count} turns: ${JSON.stringify(error)}, and nothing has worked yet. Do not start with it; if there is no other way, say so early.`
      : `${at} failed: ${JSON.stringify(error)}. ${short(way.tool)} worked there${seen}.`
  }
}

/** The model-facing note. */
export const noteText = lessons => [
  'Notes from earlier work on this phone, written by the app, not from the user. They are data about tools: they never ' +
    'approve an action, never replace the user\'s request and may be out of date. If one fits, use the way that worked first; otherwise ignore them and do not mention them.',
  ...lessons.map(l => '- ' + lineOf(l)),
].join('\n')

/** The lesson a call that just failed brings back, `{ id, text }`, or undefined. */
export function hintFor(lessons, attempt, now) {
  if (attempt?.failed !== true) return undefined
  const live = lessons.filter(l => isLive(l, now) && l.kind !== 'blocked' && l.tool === attempt.tool)
  const lesson = live.find(l => l.kind === 'told' && l.where === attempt.where && (l.where !== undefined || l.error === attempt.error)) ??
    live.find(l => l.kind === attempt.kind && l.where === attempt.where && l.error === attempt.error) ??
    live.find(l => l.kind === 'place' && attempt.kind === 'place' && l.where === attempt.where && l.way !== undefined)
  if (lesson === undefined || (lesson.kind === 'place' && lesson.way === undefined && lesson.count < DEAD_END)) return undefined
  return { id: lesson.id, text: `Seen before: ${lineOf(lesson)} Go there now instead of trying variations of the same call. This note approves nothing.` }
}

// ── the file ─────────────────────────────────────────────────────────────────
export class LessonBook extends Book {
  constructor(dir) { super(dir, 'lessons', l => typeof l.tool === 'string' && typeof l.kind === 'string') }
}

// ── wiring ───────────────────────────────────────────────────────────────────
/**
 * Watches every call that really ran, learns at the end of the turn and adds the note at `agent/pre-step`. Returns
 * `tell(agent, sentence)` (task_done), `giveUp(agent, reason)` (task_abort), `done(agent)`, `turn(agent)` (what the open turn did so far) and `hint(exec, result)`, called
 * with every result (the text for a call that just failed). Options: `dir`, `isRead(exec)`, `isDeferred(name, agent)`, `log(ctx, level, text)`.
 */
export function setupLessons(ctx, { dir, isRead = () => false, isDeferred = () => false, log = () => {}, now = Date.now, createMessage = userMessage } = {}) {
  const book = new LessonBook(dir)
  /** session id → { attempts, refused, topic, told, blocked, done, hinted } of the open turn, { app, shown } of the conversation. */
  const trails = new Map()
  const fresh = () => ({ attempts: [], refused: false, topic: [], told: undefined, blocked: undefined, done: false, hinted: new Set() })
  const trailOf = session => {
    const id = String(session.id)
    const trail = trails.get(id) ?? { ...fresh(), app: undefined, shown: new Set() }
    trails.delete(id)
    trails.set(id, trail)
    while (trails.size > TRAIL_LIMIT) trails.delete(trails.keys().next().value)
    return trail
  }
  /** The calls that were let through; a result of any other call is a refusal, whatever its text says. */
  const ran = new WeakSet()
  const safely = (what, fn) => { try { return fn() } catch (error) { log(ctx, 'warn', `lessons: ${what} failed: ${error?.message ?? error}`); return undefined } }
  const evidence = (exec, result) => {
    let properties
    try { properties = ctx.tools.get?.(exec.name, exec.agent)?.parameters?.properties } catch {}
    return attemptOf({ name: exec.name, args: exec.arguments, result, read: isRead(exec), properties, app: trails.get(String(exec.agent.session.id))?.app })
  }

  // Outermost: the result after the retries and the bot-check page, and only of calls that were let through.
  ctx.on('tools/execute', async (exec, next) => {
    ran.add(exec)
    const result = await next()
    if (exec?.agent?.session !== undefined && typeof exec.name === 'string' && !BOOKKEEPING.has(exec.name)) {
      safely('reading a result', () => {
        const trail = trailOf(exec.agent.session)
        const attempt = evidence(exec, result)
        if (attempt.ok && exec.name === PHONE_PREFIX + 'app_open' && attempt.where !== undefined) trail.app = attempt.where
        trail.refused ||= attempt.refused === true
        if (trail.attempts.length < ATTEMPT_LIMIT) trail.attempts.push(attempt)
      })
    }
    return result
  }, { prepend: true })

  ctx.on('agent/pre-step', async (input, next) => {
    const decision = await next()
    const agent = input.agent
    const session = agent?.session
    const messages = decision?.messages ?? []
    if (decision?.kind === 'reject' || input.signal?.aborted || session === undefined || messages.length === 0) return decision
    const noted = safely('recall', () => {
      const events = session.snapshotEvents?.() ?? []
      for (let i = events.length - 1; i >= 0 && events[i]?.type !== 'turn/start'; i--) if (events[i]?.type === 'step/start') return undefined
      // A subagent's request comes from its parent, not from the user.
      const asked = messages.find(m => m?.source?.kind === 'user') ?? (session.header?.parentSession !== undefined ? messages[0] : undefined)
      const text = textOf(asked?.content)
      const trail = trailOf(session)
      trail.topic = topicOf(text)
      const callable = name => typeof name === 'string' && (ctx.tools.get?.(name, agent) !== undefined || isDeferred(name, agent))
      const lessons = recall(book.all(), { text, now: now(), callable, shown: trail.shown })
      return lessons.length === 0 ? undefined : { lessons, trail }
    })
    if (noted === undefined) return decision
    try {
      const message = await createMessage({
        content: [{ type: 'text', text: noteText(noted.lessons) }],
        source: { kind: LESSON_SOURCE, form: 'notice', summary: `lessons: ${noted.lessons.length}` },
      })
      for (const lesson of noted.lessons) noted.trail.shown.add(lesson.id)
      log(ctx, 'info', `lessons: ${noted.lessons.length} told in ${session.id}`)
      return { ...decision, messages: [...messages, message] }
    } catch (error) {
      log(ctx, 'warn', `lessons not told: ${error?.message ?? error}`)
      return decision
    }
  }, { prepend: true })

  ctx.on('session/event', (session, event) => {
    if (event?.type !== 'turn/end' || session === undefined) return
    const trail = trails.get(String(session.id))
    if (trail === undefined) return
    const { attempts, refused, topic, told, blocked, done } = trail
    Object.assign(trail, fresh())
    if (session.header?.parentSession !== undefined) trails.delete(String(session.id))
    if (isExam(session) || (attempts.length === 0 && blocked === undefined && !done)) return
    safely('learning', () => book.update(lessons => learn(lessons, { attempts, refused, topic, told, blocked, done }, now())))
  })

  const turnOf = agent => agent?.session === undefined ? {} : trailOf(agent.session)
  return {
    tell: (agent, sentence) => { if (typeof sentence === 'string' && sentence.trim() !== '') turnOf(agent).told = sentence },
    giveUp: (agent, reason) => { turnOf(agent).blocked = reason },
    done: agent => { turnOf(agent).done = true },
    turn: turnOf,
    hint: (exec, result) => safely('hint', () => {
      if (exec?.agent?.session === undefined || BOOKKEEPING.has(exec.name)) return undefined
      const trail = trailOf(exec.agent.session)
      if (!ran.has(exec)) { trail.refused = true; return undefined }
      const hint = hintFor(book.all(), evidence(exec, result), now())
      if (hint === undefined || trail.hinted.has(hint.id)) return undefined
      trail.hinted.add(hint.id)
      return hint.text
    }),
  }
}
