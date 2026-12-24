// Loop guard (R20 2026-12-04, R22 2026-12-05): the model repeated the same action over and over, burning turns while
// nothing changed. Refused with a reason:
//   - the third identical action in a row (reads, waits and scrolling excepted: what they look at changes between calls);
//   - the fourth identical action anywhere in one turn (a subagent spawned again and again with reads in between);
//   - an identical read for the eighth time in one turn;
//   - any call past the turn's step budget;
//   - (Orion report 2026-12-05 B2) the same target worked on again and again with changing arguments — read's file
//     at offsets 111, 112, 113 …, bash's command line with different tails: warned on the TARGET_WARN-th call of a
//     turn (the warning rides on the result), refused on the TARGET_LIMIT-th;
//   - (inline report 2026-12-10, TEFAS) web_fetch of the same URL over and over instead of escalating: warned on
//     the FETCH_WARN-th fetch (the warning names the browser step), refused on the FETCH_LIMIT-th.
//   - (device report 2026-12-13) the same tool called again and again with DIFFERENT arguments
//     (mcp__claude__bridge_report 9 times in 40 seconds, an approval card each time): neither the
//     identical-call nor the per-target guard fires there, so eligible tools are also counted by name
//     in the turn — refused past SAME_TOOL_WINDOW_LIMIT calls inside SAME_TOOL_WINDOW_MS, or past
//     SAME_TOOL_TURN_LIMIT calls in the turn at any pace, and refusing that tool for the rest of the turn;
//   - (device report 2026-12-13) refusals the model ignores: a remote MCP list tool called with identical
//     arguments 15+ times — refused from the 3rd call on, yet the chat looped to the step budget. Refusals
//     now escalate: the REFUSAL_LIMIT-th refusal of a turn (or the SAME_REFUSAL_LIMIT-th of one call/target)
//     stops the turn as a loop; index.js then rejects the step after one grace step, so the turn ends for
//     real even if the model keeps calling.
//   - (dongu-korumasi.md slices 1-3, 2026-12-13) counting by argument SHAPE, SIMILARITY and tool CLASS:
//     bridge_report with a new body every time is still the same call shape, so it trips early; tools are
//     classified READ / WRITE / OUTWARD / PHONE (metadata first, name heuristics after, conservative
//     defaults) with per-class limits (TOOL_LIMITS); outward calls share one budget across tools, which
//     catches A,B,A,B rotation between outward tools. Phone tools are counted too, at PHONE limits.
//     MAY_REPEAT now only softens the identical-call limits, as designed there; the shape/similar/class
//     counters apply regardless. Tools with their own per-target guard (read/bash/web_fetch) keep that
//     sharper guard instead of the class counters, and todo_write stays exempt bookkeeping.
//   - (dongu-korumasi.md slices 4-5, 2026-12-13) every refusal is also a structured TRIP
//     ({key, askKey, tool, cls, kind, count} — never arguments): index.js asks the user on the first
//     trip of a counter key in a turn, grants exactly one continued call on "Bir kez devam"
//     (grantContinue), and logs one argument-free line per trip. A second trip of an asked key
//     hard-stops the turn as a loop. The asked state lives in the turn, so clear() at turn end
//     (index.js session/event turn/end) resets question and counters together.
//   - (Settings › Agent limits) the per-class limits, the step budget and the loop-question timeout
//     are parametric per session: index.js installs sanitizeGuardLimits(raw) from the app's per-prompt
//     permission call (hard-clamped; unknown keys ignored); absent means the defaults frozen above.
//   - (harness bench 2026-12-20, ADR-0084) ten calendar events were refused at the ninth: a phone action whose change
//     was read back (proven()) leaves the shape and similar counters again. The identical-call limits and the
//     tool budgets per minute and turn stay, so even proven work ends.
// Pure: index.js wires it into tools/pre-execute and tools/post-execute and clears a session at turn end.

export const REPEAT_LIMIT = 3
export const TURN_SAME_LIMIT = 4
export const READ_SAME_LIMIT = 8
export const STEP_LIMIT = 120
export const TARGET_WARN = 3
export const TARGET_LIMIT = 5
/** Same-URL web_fetch: two tries, then the browser steps take over (see FETCH_ESCALATION). */
export const FETCH_WARN = 2
export const FETCH_LIMIT = 3
/** Refusals in one turn after which the turn is stopped as a loop (the model kept calling anyway). */
export const REFUSAL_LIMIT = 3
/** Refusals of one call key / target after which the turn is stopped as a loop (told once, called it again). */
export const SAME_REFUSAL_LIMIT = 2
/** Same-tool calls inside one short window after which that tool is refused for the rest of the turn.
 *  Kept for compatibility; the per-class TOOL_LIMITS table below supersedes these generic caps. */
export const SAME_TOOL_WINDOW_LIMIT = 5
/** The window SAME_TOOL_WINDOW_LIMIT counts over (one minute; the 2026-12-13 chain ran 9 calls in 40 s). */
export const SAME_TOOL_WINDOW_MS = 60_000
/** Same-tool calls in one turn at any pace after which that tool is refused for the rest of the turn.
 *  Kept for compatibility; the per-class TOOL_LIMITS table below supersedes these generic caps. */
export const SAME_TOOL_TURN_LIMIT = 8
/** The window the argument-shape counter counts over (five minutes; the 60 s window alone lets a
 *  slow drip of same-shape calls through). */
export const SHAPE_WINDOW_MS = 300_000
/** Less text than this says nothing about where a screen action led. */
const SCREEN_MIN = 20
/** Flattened-argument similarity at or above which two calls count as near-identical. */
export const SIMILAR_THRESHOLD = 0.6

/**
 * Per-class limits (dongu-korumasi.md §2.4): a limit is how many calls of that kind run; the next one
 * is refused. `shapeWarnAt` rides a warning on the result of the call that reaches it.
 * READ: shape 6/10, similar 12, tool 12 per minute / 20 per turn.
 * WRITE (local): shape 2/4, similar 4, tool 6/10.
 * OUTWARD: shape warn 2 / limit 3 (three similar outward calls run — a normal two-or-three-message
 * request — the fourth is refused), similar 3, tool 3/4, and one budget
 * shared by every outward tool: 4 per minute / 6 per turn.
 * PHONE (the app's own non-read tools): shape 8, similar 10, tool 20/40 — a long screen task taps
 * freely, a stuck one still stops. Phone reads are READ.
 */
export const TOOL_LIMITS = Object.freeze({
  READ: Object.freeze({ shapeWarnAt: 6, shapeLimit: 10, similarLimit: 12, toolWindowLimit: 12, toolTurnLimit: 20 }),
  WRITE: Object.freeze({ shapeWarnAt: 2, shapeLimit: 4, similarLimit: 4, toolWindowLimit: 6, toolTurnLimit: 10 }),
  OUTWARD: Object.freeze({ shapeWarnAt: 2, shapeLimit: 3, similarLimit: 3, toolWindowLimit: 3, toolTurnLimit: 4, outwardWindowLimit: 4, outwardTurnLimit: 6 }),
  PHONE: Object.freeze({ shapeWarnAt: null, shapeLimit: 8, similarLimit: 10, toolWindowLimit: 20, toolTurnLimit: 40 }),
})

/**
 * Hard clamp ranges for the user-tunable limits (Settings › Agent limits), mirrored in the app's
 * AgentLimits: every value the app sends is clamped again here, so a stale or hostile client can
 * neither disable the guard (huge / tiny values) nor loosen OUTWARD past about twice today's limits.
 * The browser idle minutes are Kotlin-side only and deliberately absent here.
 */
export const LIMIT_RANGES = Object.freeze({
  READ: Object.freeze({ shapeLimit: [2, 40], similarLimit: [2, 48], toolWindowLimit: [2, 60], toolTurnLimit: [2, 100] }),
  WRITE: Object.freeze({ shapeLimit: [1, 20], similarLimit: [1, 20], toolWindowLimit: [1, 30], toolTurnLimit: [1, 50] }),
  OUTWARD: Object.freeze({ shapeLimit: [1, 6], similarLimit: [1, 6], toolWindowLimit: [1, 6], toolTurnLimit: [1, 8], outwardWindowLimit: [1, 8], outwardTurnLimit: [1, 12] }),
  PHONE: Object.freeze({ shapeLimit: [2, 50], similarLimit: [2, 60], toolWindowLimit: [2, 100], toolTurnLimit: [10, 150] }),
  stepLimit: [30, 400],
  loopContinueTimeoutSec: [10, 300],
  // Subagent tree caps (Stitch 33): how deep subagents may nest below the root and how many may
  // run at once. Mirrored in the app's AgentLimits (SUBAGENT_DEPTH_RANGE / SUBAGENT_PARALLEL_RANGE).
  subagentMaxDepth: [1, 5],
  subagentMaxParallel: [1, 8],
})

/** Default subagent tree caps when a session sent none (the values the ranges above clamp around). */
export const SUBAGENT_MAX_DEPTH = 3
export const SUBAGENT_MAX_PARALLEL = 4

const clampLimit = (value, range, fallback) => {
  if (typeof value !== 'number' || !Number.isFinite(value)) return fallback
  return Math.min(range[1], Math.max(range[0], Math.floor(value)))
}

/**
 * The effective guard limits for one raw `limits` object from the app (`android/session/permission`):
 * each known knob clamped to LIMIT_RANGES, unknown keys ignored, unusable values and an absent
 * object falling back to TOOL_LIMITS / STEP_LIMIT / the 60 s loop question. Never throws: a
 * malformed limits value must not break a prompt, it just means defaults. The shape warning tracks
 * a lowered shape limit (warn on the last allowed call); phone tools stay warning-free.
 */
export function sanitizeGuardLimits(raw) {
  const src = raw !== null && typeof raw === 'object' && !Array.isArray(raw) ? raw : {}
  const out = {}
  for (const cls of Object.keys(TOOL_LIMITS)) {
    const group = src[cls.toLowerCase()] !== null && typeof src[cls.toLowerCase()] === 'object' ? src[cls.toLowerCase()] : {}
    const limits = {}
    for (const key of Object.keys(LIMIT_RANGES[cls])) {
      limits[key] = clampLimit(group[key], LIMIT_RANGES[cls][key], TOOL_LIMITS[cls][key])
    }
    const warnAt = TOOL_LIMITS[cls].shapeWarnAt
    limits.shapeWarnAt = warnAt === null ? null : Math.min(warnAt, limits.shapeLimit)
    out[cls] = Object.freeze(limits)
  }
  out.stepLimit = clampLimit(src.stepLimit, LIMIT_RANGES.stepLimit, STEP_LIMIT)
  out.loopContinueTimeoutSec = clampLimit(src.loopContinueTimeoutSec, LIMIT_RANGES.loopContinueTimeoutSec, 60)
  out.subagentMaxDepth = clampLimit(src.subagentMaxDepth, LIMIT_RANGES.subagentMaxDepth, SUBAGENT_MAX_DEPTH)
  out.subagentMaxParallel = clampLimit(src.subagentMaxParallel, LIMIT_RANGES.subagentMaxParallel, SUBAGENT_MAX_PARALLEL)
  return Object.freeze(out)
}

/** Today's fixed behaviour, for sessions that never sent limits. */
export const DEFAULT_GUARD_LIMITS = sanitizeGuardLimits(undefined)

const FETCH_ESCALATION = 'escalate instead: open the page with browser_open (the built-in browser) and read it with ' +
  'browser_read; if a login or permission dialog blocks it, read the device browser with the screen tools or use ' +
  'screen_handoff so the user can complete it.'

/** Shell lines that only set the stage; the first other line is the command. */
const SETUP_LINE = /^(cd|set|export|source|\.|#)(\s|$)/

/** `./a/../a.md` and `a/a.md` are the same path: backslashes become slashes, `.`/`..` resolve lexically. */
function normalizePath(value) {
  const parts = []
  for (const seg of String(value).replace(/\\/g, '/').trim().split('/')) {
    if (seg === '' || seg === '.') continue
    if (seg === '..') { parts.pop(); continue }
    parts.push(seg)
  }
  return parts.join('/')
}

/** Tracking parameters (`utm_*`, click ids) and parameter order must not make a new target of one URL. */
const TRACKING_PARAM = key => key.startsWith('utm_') || key === 'fbclid' || key === 'gclid' || key === 'msclkid'
function normalizeUrl(value) {
  const raw = String(value).trim()
  try {
    const url = new URL(raw)
    const params = [...url.searchParams.entries()]
      .filter(([k]) => !TRACKING_PARAM(k.toLowerCase()))
      .sort((a, b) => a[0].localeCompare(b[0]) || a[1].localeCompare(b[1]))
    const qs = params.map(([k, v]) => `${k}=${v}`).join('&')
    return `${url.protocol}//${url.host}${url.pathname}${qs === '' ? '' : `?${qs}`}`
  } catch {
    return raw
  }
}

/** The command line a call works on: setup lines fall away, the first real line stays. */
function normalizeCommand(value) {
  const lines = String(value ?? '').split('\n').map(l => l.trim()).filter(l => l !== '')
  const line = lines.find(l => !SETUP_LINE.test(l))
  return line === undefined ? lines.join('\n') : line
}

const PATH_KEYS = new Set(['path', 'file_path', 'filepath'])
const URL_KEYS = new Set(['url', 'href'])
/**
 * Argument keys whose VALUE is the target of the call: kept (normalised) in the shape, and matched
 * exactly for similarity. Coordinates are targets too — a tap elsewhere is a different step, while
 * the same spot again and again is a loop. Everything else (bodies, titles, pages, ids, offsets)
 * buckets by type and length, so changing them does not mint a new shape.
 */
const TARGET_KEYS = new Set([...PATH_KEYS, ...URL_KEYS, 'command', 'query', 'task_id', 'x', 'y'])

const lenBucket = n => n === 0 ? 'empty' : n <= 32 ? 'short' : n <= 256 ? 'medium' : 'long'
const arrBucket = n => n === 0 ? '0' : n === 1 ? '1' : n <= 4 ? '2-4' : n <= 16 ? '5-16' : '17+'

function scalarShape(key, value) {
  if (value === null) return 'null'
  if (typeof value === 'number') {
    if ((key === 'x' || key === 'y') && Number.isFinite(value)) return `t:n:${value}`
    return Number.isInteger(value) ? 'n:int' : 'n:float'
  }
  if (typeof value === 'boolean') return 'b'
  if (typeof value === 'string') {
    if (PATH_KEYS.has(key)) return `t:path:${normalizePath(value)}`
    if (URL_KEYS.has(key)) return `t:url:${normalizeUrl(value)}`
    if (key === 'command') return `t:cmd:${normalizeCommand(value)}`
    if (key === 'query') return `t:q:${value.trim().replace(/\s+/g, ' ')}`
    if (key === 'task_id') return `t:id:${value.trim()}`
    return `s:${lenBucket(value.length)}`
  }
  return typeof value
}

function shapeValue(key, value) {
  if (Array.isArray(value)) {
    return { arr: [arrBucket(value.length), value.length === 0 ? 'empty' : shapeValue('', value[0])] }
  }
  if (value !== null && typeof value === 'object') {
    const out = {}
    for (const k of Object.keys(value).sort()) {
      if (value[k] !== undefined) out[k] = shapeValue(k, value[k])
    }
    return out
  }
  return scalarShape(key, value)
}

/**
 * The shape of a call's arguments (dongu-korumasi.md §2.3): keys sorted, target values normalised
 * and kept, every other scalar reduced to its type and length bucket, arrays to a length bucket
 * plus the first element's shape. Content may change every call; the shape stays the same.
 */
export function shapeOf(args) {
  return shapeValue('', args ?? {})
}

const stable = value => {
  if (Array.isArray(value)) return `[${value.map(stable).join(',')}]`
  if (value !== null && typeof value === 'object') return `{${Object.keys(value).sort().map(k => `${JSON.stringify(k)}:${stable(value[k])}`).join(',')}}`
  return JSON.stringify(value) ?? 'null'
}

/** "Only the body/title/id changed" maps to one key. */
export function shapeKeyOf(args) {
  return stable(shapeOf(args))
}

/** What a call works on, without offset/limit: read → its file, bash → its command line, web_fetch → its URL. */
export function targetOf(short, args) {
  if (short === 'read' || short === 'file_read') {
    const file = args?.file_path ?? args?.path
    return typeof file === 'string' && file !== '' ? `file ${normalizePath(file) || file}` : undefined
  }
  if (short === 'web_fetch' || short === 'webfetch') {
    const url = args?.url ?? args?.href
    return typeof url === 'string' && url !== '' ? `url ${normalizeUrl(url) || url}` : undefined
  }
  if (short === 'bash') {
    const lines = String(args?.command ?? '').split('\n').map(l => l.trim()).filter(l => l !== '')
    const line = lines.find(l => !SETUP_LINE.test(l))
    return line === undefined ? undefined : `command ${line}`
  }
  return undefined
}

/**
 * Polling and read-only tools legitimately repeat: the screen, a job or a page changes between calls.
 * Deliberately NOT widened with `tasks` (2026-12-13): mcp__claude__bridge_tasks looped on identical calls,
 * and may-repeat would have let the first READ_SAME_LIMIT of them actually run. Consecutive identical calls
 * have nothing between them that could change the answer; the refusal escalation stops that loop instead.
 * MAY_REPEAT only softens the identical-call limits (below); it no longer exempts a tool from the
 * shape/similarity/class counters, which have their own READ limits for such tools.
 */
const MAY_REPEAT = /(^|_)(read|reads|wait|status|output|list|screenshot|ocr|time|get|find|search|state|tail|fetch)(_|$)/

/** Going further down a list is the same call every time, on another part of the list. */
const scrollsOnly = (short, args) => short === 'screen_scroll' ||
  (short === 'screen_do' && Array.isArray(args?.steps) && args.steps.length > 0 && args.steps.every(s => s?.action === 'scroll'))

/**
 * Bookkeeping that legitimately repeats and acts on nothing outside the turn: todo_write is updated
 * after every step by instruction, so the class counters must not refuse it mid-task.
 */
const SAME_TOOL_SKIP = new Set(['todo_write'])
const PHONE_PREFIX = 'mcp__phone__'

const shortName = name => String(name).replace(/^mcp__[^_]+__/, '')

// ── Tool classification (dongu-korumasi.md §2.4) ────────────────────────────────────────────────

/** Name tokens of tools whose effect leaves the device (sends, posts, reports, pays…). */
const OUTWARD_NAME = /(^|_)(send|post|report|notify|share|publish|message|deliver|dispatch|submit|upload|forward|reply|mail|pay|order|call)(_|$)/
/** Name tokens of tools that read state. */
const READ_NAME = /(^|_)(read|reads|wait|status|output|list|screenshot|ocr|time|get|find|search|state|tail|fetch|tasks)(_|$)/
/** Name tokens of tools that mutate local state. */
const WRITE_NAME = /(^|_)(write|edit|create|update|delete|remove|set|insert|append|move|rename|mkdir|touch|save|store|apply|todo)(_|$)/

/** Built-in engine tools whose class the tokens above would miss. */
const BUILTIN_CLASS = new Map([
  ['browser_open', 'READ'],
  ['agent', 'WRITE'],
  ['ask_user_question', 'WRITE'],
  ['todo_write', 'WRITE'],
  ['task_abort', 'WRITE'],
  ['task_done', 'WRITE'],
])

/**
 * The class of a tool (READ / WRITE / OUTWARD / PHONE), from the metadata already on its definition
 * when there is any — `readOnly` (MCP readOnlyHint, patch 25), the phone tools' `_meta` risk
 * (read/write/sensitive/dangerous, patch 26) or a descriptor of the same shape — then from its
 * name. Conservative where it matters: a destructive hint or an outward-sounding name (send, post,
 * report, notify, share…) classifies OUTWARD even over a readOnly hint; every other unknown tool
 * defaults WRITE (never READ) — remote connectors often carry no readOnly hint, so a hint-less
 * reader must not be held to outward limits.
 * Phone tools read as READ when they read, else PHONE; a phone tool that sends is OUTWARD.
 */
export function classifyTool(name, meta) {
  const raw = String(name ?? '')
  const short = shortName(raw)
  const m = meta !== null && typeof meta === 'object' ? meta : {}
  const nested = m.meta !== null && typeof m.meta === 'object' ? m.meta : {}
  const riskRaw = m.risk ?? nested.risk
  const risk = typeof riskRaw === 'string' ? riskRaw.toLowerCase() : undefined
  if (m.destructiveHint === true || m.annotations?.destructiveHint === true || risk === 'dangerous') return 'OUTWARD'
  if (OUTWARD_NAME.test(short)) return 'OUTWARD'
  if (m.readOnly === true || m.readOnlyHint === true || m.annotations?.readOnlyHint === true || risk === 'read') return 'READ'
  if (raw.startsWith(PHONE_PREFIX)) return READ_NAME.test(short) ? 'READ' : 'PHONE'
  const builtin = BUILTIN_CLASS.get(short)
  if (builtin !== undefined) return builtin
  if (WRITE_NAME.test(short)) return 'WRITE'
  if (READ_NAME.test(short)) return 'READ'
  return 'WRITE'
}

// ── Argument similarity (dongu-korumasi.md §2.3) ───────────────────────────────────────────────

function flatten(value, prefix = '', out = new Map()) {
  if (Array.isArray(value)) {
    if (value.length === 0 && prefix !== '') out.set(prefix, '[]')
    value.slice(0, 16).forEach((v, i) => flatten(v, `${prefix}[${i}]`, out))
  } else if (value !== null && typeof value === 'object') {
    const keys = Object.keys(value).filter(k => value[k] !== undefined)
    if (keys.length === 0 && prefix !== '') out.set(prefix, '{}')
    for (const k of keys) flatten(value[k], prefix === '' ? k : `${prefix}.${k}`, out)
  } else {
    out.set(prefix, value)
  }
  return out
}

function levenshtein(a, b) {
  if (a === b) return 0
  let prev = Array.from({ length: b.length + 1 }, (_, i) => i)
  for (let i = 1; i <= a.length; i++) {
    const cur = [i]
    for (let j = 1; j <= b.length; j++) {
      cur[j] = Math.min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1))
    }
    prev = cur
  }
  return prev[b.length]
}

const normalText = value => String(value).trim().replace(/\s+/g, ' ').toLowerCase().slice(0, 512)

function textSimilarity(a, b) {
  const x = normalText(a)
  const y = normalText(b)
  if (x === '' || y === '') return x === y ? 1 : 0
  return 1 - levenshtein(x, y) / Math.max(x.length, y.length)
}

const magnitude = v => v === 0 ? '0' : String(Math.floor(Math.log10(Math.abs(v))))

function targetEqual(key, a, b) {
  if (PATH_KEYS.has(key)) return typeof a === 'string' && typeof b === 'string' && normalizePath(a) === normalizePath(b)
  if (URL_KEYS.has(key)) return typeof a === 'string' && typeof b === 'string' && normalizeUrl(a) === normalizeUrl(b)
  if (key === 'command') return typeof a === 'string' && typeof b === 'string' && normalizeCommand(a) === normalizeCommand(b)
  if (key === 'query') return typeof a === 'string' && typeof b === 'string' && a.trim().replace(/\s+/g, ' ') === b.trim().replace(/\s+/g, ' ')
  if (key === 'task_id') return String(a).trim() === String(b).trim()
  return a === b // x/y coordinates and any other target: exact
}

function valueSimilarity(leaf, a, b) {
  if (TARGET_KEYS.has(leaf)) return targetEqual(leaf, a, b) ? 1 : 0
  if (typeof a === 'number' && typeof b === 'number') {
    if (a === b) return 1
    return magnitude(a) === magnitude(b) ? 0.8 : 0.25
  }
  if (typeof a === 'string' && typeof b === 'string') return textSimilarity(a, b)
  return a === b ? 1 : 0
}

const leafName = key => key.split('.').pop().split('[')[0]

function similarityOfMaps(fa, fb) {
  if (fa.size === 0 && fb.size === 0) return 1
  let common = 0
  let score = 0
  for (const [key, value] of fa) {
    if (!fb.has(key)) continue
    common++
    score += valueSimilarity(leafName(key), value, fb.get(key))
  }
  if (common === 0) return 0
  const union = fa.size + fb.size - common
  return (common / union) * (score / common)
}

/**
 * How alike two argument sets are: Jaccard over the flattened keys times the average per-value
 * likeness (numbers by magnitude class, strings by normalised Levenshtein, targets exact).
 * Same keys and one character changed in a body scores well above SIMILAR_THRESHOLD.
 */
export function similarityOf(a, b) {
  return similarityOfMaps(flatten(a ?? {}), flatten(b ?? {}))
}

const sameKeys = (fa, fb) => fa.size === fb.size && [...fa.keys()].every(k => fb.has(k))

const STOP_ADVICE = 'Check what actually happened (read the last result), try a different way, or stop and tell the user ' +
  'what was done, what remains and what is blocking you.'

/** Why a loop-stopped turn closed; shared by the closing refusal and every later refusal of the turn. */
const LOOP_REASON = 'the agent kept repeating refused calls'
const LOOP_STOP = 'Do not call more tools in this turn; give the final reply now: ' +
  'what was done, what remains, and what you need from the user.'

export class RepeatGuard {
  constructor(limit = REPEAT_LIMIT, now = () => Date.now()) {
    this.limit = limit
    this.now = now
    /** session id → { key, count } of the last action. */
    this.last = new Map()
    /**
     * session id → turn state: steps, seen (identical calls), targets, and the class counters —
     * tools (by FULL tool name), shapes (full name + shape key, 5-minute times), similar (per-tool
     * near-identical chains over the last 8 calls) and the shared outward budget. clear() at turn
     * end drops all of it.
     */
    this.turns = new Map()
    /** session id → sanitized parametric limits (Settings › Agent limits; index.js sets them per prompt). */
    this.sessionLimits = new Map()
  }

  /** Installs one session's parametric limits (sanitized here); absent/null restores the defaults. */
  setSessionLimits(sessionId, raw) {
    if (raw === undefined || raw === null) this.sessionLimits.delete(sessionId)
    else this.sessionLimits.set(sessionId, sanitizeGuardLimits(raw))
  }

  #effectiveLimits(sessionId) {
    return this.sessionLimits.get(sessionId) ?? DEFAULT_GUARD_LIMITS
  }

  /** The loop-continue question timeout for a session that sent limits; undefined = caller's fallback. */
  loopContinueTimeoutMs(sessionId) {
    const limits = this.sessionLimits.get(sessionId)
    return limits === undefined ? undefined : limits.loopContinueTimeoutSec * 1000
  }

  /**
   * The subagent tree caps for a root session (Stitch 33): the greatest depth a new subagent may
   * reach below the root and how many subagents may run at once. Defaults when the session sent none.
   */
  subagentCaps(sessionId) {
    const limits = this.sessionLimits.get(sessionId)
    return {
      maxDepth: limits?.subagentMaxDepth ?? SUBAGENT_MAX_DEPTH,
      maxParallel: limits?.subagentMaxParallel ?? SUBAGENT_MAX_PARALLEL,
    }
  }

  /** Records the call; returns a refusal text when it must not run, else undefined. `meta` is the
   *  tool definition's hints (readOnly, risk…) classifyTool reads; omit it outside the engine. */
  check(sessionId, name, args, meta) {
    return this.inspect(sessionId, name, args, meta).deny
  }

  /** Records the call; `{ deny, trip }` when it must not run (trip = argument-free loop facts, slice 4),
   *  `{ warn }` when it runs with a warning, else `{}`. */
  inspect(sessionId, name, args, meta) {
    if (this.turns.get(sessionId)?.aborted === true) {
      if (this.turns.get(sessionId).closedAs === 'loop') {
        return { deny: `"${shortName(name)}" was not run: this turn was stopped because ${LOOP_REASON}. ${LOOP_STOP}` }
      }
      const how = this.turns.get(sessionId).closedAs === 'done' ? 'closed as done with task_done' : 'closed with task_abort'
      return { deny: `"${shortName(name)}" was not run: the task was ${how}. Do not call more tools in this turn; give the final reply.` }
    }
    const hit = this.#identical(sessionId, name, args, meta)
    if (hit !== undefined) return hit
    const short = shortName(name)
    const target = targetOf(short, args)
    if (target === undefined) return this.#classed(sessionId, name, short, args, meta)
    const turn = this.turns.get(sessionId)
    turn.targets ??= new Map()
    const n = (turn.targets.get(target) ?? 0) + 1
    turn.targets.set(target, n)
    const fetch = target.startsWith('url ')
    const what = target.replace(/^(file|command|url) /, '')
    if (n >= (fetch ? FETCH_LIMIT : TARGET_LIMIT)) {
      const cls = classifyTool(name, meta)
      if (fetch) {
        return this.#tripDeny(turn, target, target, name, short, cls, 'fetch', n,
          `"${short}" fetched the same URL (${what}) ${n} times in this turn, so the call was not run: ` +
          `retrying the fetch will not change the answer; ${FETCH_ESCALATION} ${STOP_ADVICE}`)
      }
      return this.#tripDeny(turn, target, target, name, short, cls, 'target', n,
        `"${short}" worked on the same ${target.startsWith('file') ? 'file' : 'command'} (${what}) ${n} times in this turn, so the call was not run: ` +
        `changing offsets or details does not make it a new step. ${STOP_ADVICE}`)
    }
    if (n >= (fetch ? FETCH_WARN : TARGET_WARN)) {
      if (fetch) {
        return { warn: `Fetch warning: "${short}" has fetched ${what} ${n} times in this turn. If this fetch fails, ` +
          `do not retry it: ${FETCH_ESCALATION}` }
      }
      return { warn: `Loop warning: "${short}" has worked on ${what} ${n} times in this turn. Read larger parts at once or ` +
        `change approach; at ${TARGET_LIMIT} the call is refused.` }
    }
    return {}
  }

  /**
   * Class counters for a call with no per-target guard (dongu-korumasi.md §2.4), keyed by the FULL
   * tool name so two servers' same-named tools never share a counter. The call is recorded first
   * (shape in the 5-minute window, near-identical chain against the tool's last 8 calls, same-tool
   * count in the 60-second window and the turn, and — for OUTWARD tools — the budget shared across
   * tools), then refused on the first counter past its class limit, in that order; a same-tool trip
   * also blocks the tool for the rest of the turn, as the generic guard always has. Refusals go
   * through #refuse, so ignored refusals still stop the turn as a loop.
   */
  #classed(sessionId, name, short, args, meta) {
    if (SAME_TOOL_SKIP.has(short)) return {}
    const turn = this.turns.get(sessionId)
    const full = String(name)
    const cls = classifyTool(full, meta)
    const limits = this.#effectiveLimits(sessionId)[cls]
    turn.tools ??= new Map()
    const tool = turn.tools.get(full) ?? { count: 0, times: [], blocked: undefined }
    turn.tools.set(full, tool)
    if (tool.blocked !== undefined) {
      return this.#tripDeny(turn, `tool:${full}`, `tool:${full}`, full, short, cls, 'tool', tool.count, tool.blocked)
    }
    const now = this.now()
    turn.shapes ??= new Map()
    const shapeKey = shapeKeyOf(args ?? {})
    const shapeId = `${full}#${shapeKey}`
    const shapeEntry = turn.shapes.get(shapeId) ?? { times: [] }
    turn.shapes.set(shapeId, shapeEntry)
    shapeEntry.times = shapeEntry.times.filter(t => now - t < SHAPE_WINDOW_MS)
    shapeEntry.times.push(now)
    const shapeCount = shapeEntry.times.length
    turn.similar ??= new Map()
    const simEntry = turn.similar.get(full) ?? { chain: 0, recent: [] }
    turn.similar.set(full, simEntry)
    const flat = flatten(args ?? {})
    const similar = simEntry.recent.some(recent => sameKeys(recent, flat) && similarityOfMaps(recent, flat) >= SIMILAR_THRESHOLD)
    simEntry.chain = similar ? simEntry.chain + 1 : 1
    simEntry.recent.push(flat)
    if (simEntry.recent.length > 8) simEntry.recent.shift()
    tool.count++
    tool.times = tool.times.filter(t => now - t < SAME_TOOL_WINDOW_MS)
    tool.times.push(now)
    let outwardWindow = 0
    let outwardTurn = 0
    if (cls === 'OUTWARD') {
      turn.outward ??= { times: [], count: 0 }
      turn.outward.count++
      turn.outward.times = turn.outward.times.filter(t => now - t < SAME_TOOL_WINDOW_MS)
      turn.outward.times.push(now)
      outwardWindow = turn.outward.times.length
      outwardTurn = turn.outward.count
    }
    if (shapeCount > limits.shapeLimit) {
      return this.#tripDeny(turn, `shape:${shapeId}`, `shape:${shapeId}`, full, short, cls, 'shape', shapeCount,
        `"${short}" was called ${shapeCount} times with the same call shape in this turn, so the call was not run: ` +
        `changing titles, bodies or ids does not make it a new step. ${STOP_ADVICE}`)
    }
    if (simEntry.chain > limits.similarLimit) {
      return this.#tripDeny(turn, `similar:${full}`, `similar:${full}`, full, short, cls, 'similar', simEntry.chain,
        `"${short}" was called with near-identical arguments ${simEntry.chain} times in a row, so the call was not run: ` +
        `small changes to the arguments do not make progress. ${STOP_ADVICE}`)
    }
    const stop = `calling the same tool over and over does not make progress. Do not call "${short}" again in this turn; ` +
      'stop and summarize what was done, what remains and what is blocking you.'
    let why
    let whyCount = 0
    if (tool.times.length > limits.toolWindowLimit) {
      whyCount = tool.times.length
      why = `"${short}" was called ${tool.times.length} times within ${SAME_TOOL_WINDOW_MS / 1000} seconds in this turn, so the call was not run: ${stop}`
    } else if (tool.count > limits.toolTurnLimit) {
      whyCount = tool.count
      why = `"${short}" was called ${tool.count} times in this turn, so the call was not run: ${stop}`
    }
    if (why !== undefined) {
      tool.blocked = why
      return this.#tripDeny(turn, `tool:${full}`, `tool:${full}`, full, short, cls, 'tool', whyCount, why)
    }
    if (cls === 'OUTWARD' && (outwardWindow > limits.outwardWindowLimit || outwardTurn > limits.outwardTurnLimit)) {
      const span = outwardWindow > limits.outwardWindowLimit
        ? `${outwardWindow} outward calls within ${SAME_TOOL_WINDOW_MS / 1000} seconds`
        : `${outwardTurn} outward calls in this turn`
      const count = outwardWindow > limits.outwardWindowLimit ? outwardWindow : outwardTurn
      return this.#tripDeny(turn, 'outward:global', 'outward:global', full, short, cls, 'outward', count,
        `"${short}" was not run: ${span} already ran in this turn across tools; ` +
        `rotating between outward tools does not make progress. ${STOP_ADVICE}`)
    }
    if (limits.shapeWarnAt !== null && shapeCount === limits.shapeWarnAt) {
      return { warn: `Loop warning: "${short}" has been called ${shapeCount} time(s) with the same call shape in this turn (titles, bodies and ids changed). ` +
        'Calling it again with a similar shape will be refused; finish the work in one call instead.' }
    }
    return {}
  }

  /**
   * The phone read the change of this call back. Entering ten events is ten steps forward, not one step tried ten
   * times, so the call no longer counts as "the same shape again". Phone actions only: what leaves the phone keeps
   * its limits, proven or not.
   */
  proven(sessionId, name, args, meta) {
    const turn = this.turns.get(sessionId)
    const full = String(name)
    if (turn === undefined || classifyTool(full, meta) !== 'PHONE') return
    turn.shapes?.get(`${full}#${shapeKeyOf(args ?? {})}`)?.times.pop()
    const similar = turn.similar?.get(full)
    if (similar !== undefined && similar.chain > 0) similar.chain--
  }

  /**
   * Whether a screen action brought something this turn has not seen: then it went somewhere, however alike the calls look
   * (tap e4, tap e7, …). Going round between the same screens is not new. Digits do not count: a clock or a counter that
   * moves on is no progress. `text` = the texts of the screen, without ids and places.
   */
  newScreen(sessionId, text) {
    const turn = this.turns.get(sessionId)
    const screen = String(text ?? '').replace(/\d+/g, '#').replace(/\s+/g, ' ').trim()
    if (turn === undefined || screen.length < SCREEN_MIN) return false
    turn.screens ??= new Set()
    if (turn.screens.has(screen)) return false
    turn.screens.add(screen)
    return true
  }

  #identical(sessionId, name, args, meta) {
    const short = shortName(name)
    const key = `${name} ${stable(args ?? {})}`
    const turn = this.turns.get(sessionId) ?? { steps: 0, seen: new Map() }
    this.turns.set(sessionId, turn)
    turn.steps++
    const cls = classifyTool(name, meta)
    const stepLimit = this.#effectiveLimits(sessionId).stepLimit
    if (turn.steps >= stepLimit) {
      return this.#tripDeny(turn, key, 'steps', name, short, cls, 'steps', turn.steps,
        `The call to "${short}" was not run: this turn reached its step budget (${stepLimit} tool calls). ` +
        'Do not call more tools in this turn. Answer now: what was done, what remains, and what you need from the user.')
    }
    const seen = (turn.seen.get(key) ?? 0) + 1
    turn.seen.set(key, seen)
    const mayRepeat = MAY_REPEAT.test(short) || scrollsOnly(short, args)
    const turnLimit = mayRepeat ? READ_SAME_LIMIT : TURN_SAME_LIMIT
    if (seen >= turnLimit) {
      return this.#tripDeny(turn, key, key, name, short, cls, 'identical', seen,
        `"${short}" was called with the same arguments ${seen} times in this turn, so the call was not run: ` +
        `it is going in a loop. Do not call it again with these arguments. ${STOP_ADVICE}`)
    }
    if (mayRepeat) return undefined
    const prev = this.last.get(sessionId)
    const count = prev?.key === key ? prev.count + 1 : 1
    this.last.set(sessionId, { key, count })
    if (count < this.limit) return undefined
    return this.#tripDeny(turn, key, key, name, short, cls, 'identical', count,
      `"${short}" was called with the same arguments ${count} times in a row, so the call was not run: ` +
      `repeating it will not change the result. Do not call it again with these arguments. ${STOP_ADVICE}`)
  }

  /**
   * A refusal that is also a loop trip (slices 4-5): the structured, argument-free trip facts
   * beside the model-facing refusal text, for index.js (the ask and the log line).
   */
  #tripDeny(turn, key, askKey, full, tool, cls, kind, count, text) {
    const deny = this.#refuse(turn, key, text, askKey)
    return { deny, trip: { key, askKey, full, tool, cls, kind, count, refusals: turn.refusals ?? 0 } }
  }

  /**
   * Counts one refusal of the turn (per root session) under `key` (the call's name+arguments, or its target).
   * The REFUSAL_LIMIT-th refusal of the turn — or the SAME_REFUSAL_LIMIT-th of one key — closes the turn as a
   * loop: the refusal text gains the stop sentence, and every later call is refused with the loop wording.
   * A trip whose counter key (`askKey`) was already asked about (slice 4) closes the turn as a loop at
   * once: the user had their one question, and "continue" was either declined or spent.
   */
  #refuse(turn, key, text, askKey = key) {
    turn.refusals = (turn.refusals ?? 0) + 1
    turn.refusalKeys ??= new Map()
    const sameKey = (turn.refusalKeys.get(key) ?? 0) + 1
    turn.refusalKeys.set(key, sameKey)
    const alreadyAsked = turn.asked?.has(askKey) === true
    if (!alreadyAsked && turn.refusals < REFUSAL_LIMIT && sameKey < SAME_REFUSAL_LIMIT) return text
    turn.aborted = true
    turn.closedAs = 'loop'
    return `${text} This turn is now stopped: ${LOOP_REASON}. ${LOOP_STOP}`
  }

  /** True when the user was already asked about this counter key in this turn (slice 4). */
  hasAsked(sessionId, askKey) {
    return this.turns.get(sessionId)?.asked?.has(askKey) === true
  }

  /** Marks a counter key asked (index.js, before it asks) so a second trip never asks again. */
  markAsked(sessionId, askKey) {
    const turn = this.turns.get(sessionId)
    if (turn === undefined) return
    turn.asked ??= new Set()
    turn.asked.add(askKey)
  }

  /**
   * "Bir kez devam" (slice 4): the user granted this one call, so the trip's refusal count — and a
   * loop close that very refusal caused — is undone and any tool block it set is lifted for the
   * continued call. The asked mark stays: the next trip of the same key hard-stops the turn.
   */
  grantContinue(sessionId, trip) {
    const turn = this.turns.get(sessionId)
    if (turn === undefined || trip === null || typeof trip !== 'object') return false
    if (turn.refusalKeys?.has(trip.key)) {
      const n = turn.refusalKeys.get(trip.key) - 1
      if (n <= 0) turn.refusalKeys.delete(trip.key)
      else turn.refusalKeys.set(trip.key, n)
    }
    if ((turn.refusals ?? 0) > 0) turn.refusals--
    if (turn.closedAs === 'loop') {
      turn.aborted = false
      turn.closedAs = undefined
      turn.loopSteps = 0
    }
    if (typeof trip.full === 'string') {
      const tool = turn.tools?.get(trip.full)
      if (tool !== undefined) tool.blocked = undefined
    }
    return true
  }

  /**
   * Step gate for index.js (`agent/pre-step`): after a loop stop the model gets one step to write its final
   * reply without a tool call; if it spends that step on a tool call instead, the next step is rejected and
   * the turn ends for real. False for sessions whose turn is not loop-stopped (incl. task_abort/task_done).
   */
  loopRejects(sessionId) {
    const turn = this.turns.get(sessionId)
    if (turn?.closedAs !== 'loop') return false
    turn.loopSteps = (turn.loopSteps ?? 0) + 1
    return turn.loopSteps > 1
  }

  /** task_abort (`how` = 'abort') or task_done ('done'): no further tool runs in this turn. ('loop' closes via #refuse.) */
  abort(sessionId, how = 'abort') {
    const turn = this.turns.get(sessionId) ?? { steps: 0, seen: new Map() }
    turn.aborted = true
    turn.closedAs = how
    this.turns.set(sessionId, turn)
  }

  clear(sessionId) {
    this.last.delete(sessionId)
    this.turns.delete(sessionId)
    this.sessionLimits.delete(sessionId)
  }
}
