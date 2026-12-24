// The book of what the agent could not do (ADR-0108). A job it had to give up was forgotten with the conversation, so nobody
// saw what was missing, how often it was wanted or who could close it.
//
// A gap is written when a task is closed as not done (task_abort's `gap`): the kind of work in the agent's own general words,
// what is missing, which ways ended where, and who can close it:
//   tool:  a small tool of the agent's own over the tools it has would do;
//   app:   the app has no part for it, an update is needed;
//   user:  a permission or a sign-in only the user can give (`grant`);
//   never: something the agent does not do.
// A turn with a refusal in it writes only `user` or `never`: a no is not a missing tool. The request's own words are never
// kept, only one-way marks of them (lessons.js topicOf), so the same job is recognised again.
// Later work on the same request that ended with nothing open (performance.js) is written as a hit.
import { textOf } from './continuation.js'
import { Book, isExam } from './book.js'
import { cut, fold, hash, likeness, mask, ownWords, topicOf, TOPIC_LIMIT } from './lessons.js'
import { GRANTS, NEEDS } from './task-abort.js'

const BOOK_LIMIT = 60
const KEEP_MS = 180 * 86_400_000
/** Trying the same thing again right away is not a second time. */
const ONCE_MS = 3_600_000
const TIMES_LIMIT = 30
const WAYS_LIMIT = 4
const NAME_LIMIT = 60
const MISSING_LIMIT = 160
const STOP_LIMIT = 100
/** How alike two requests are when they are called the same job: a wrong "I can do this now" is worse than none. */
const SAME_JOB = 0.8

const plain = (value, limit) => cut(mask(typeof value === 'string' ? value : ''), limit)

/** task_abort's `gap` as it is written, or undefined. `attempts`, `refused`: the turn so far (lessons.js). */
export function gapOf(args, { attempts = [], refused = false } = {}) {
  const needs = args?.needs
  if (!NEEDS.includes(needs) || (refused && needs !== 'user' && needs !== 'never')) return undefined
  const name = ownWords(plain(args.work, NAME_LIMIT), attempts, NAME_LIMIT)
  const missing = plain(args.missing, MISSING_LIMIT)
  if (name === undefined || missing === '') return undefined
  const tried = (Array.isArray(args.tried) ? args.tried : [])
    .map(t => ({ how: plain(t?.way, NAME_LIMIT), stop: plain(t?.stop, STOP_LIMIT) }))
    .filter(t => t.how !== '').slice(0, WAYS_LIMIT)
  return { name, needs, missing, tried, ...needs === 'user' ? { grant: GRANTS.includes(args.grant) ? args.grant : 'other' } : {} }
}

const isLive = (gap, now) => now - gap.lastAt <= KEEP_MS
const sameName = (a, b) => fold(a) === fold(b) || likeness(topicOf(a), topicOf(b)) > 0
const sorted = gaps => gaps.sort((a, b) => b.lastAt - a.lastAt).slice(0, BOOK_LIMIT)

/** The book after a job on `topic` was given up because of `gap`. */
export function miss(gaps, gap, topic, now) {
  const live = gaps.filter(g => isLive(g, now))
  const old = live.find(g => sameName(g.name, gap.name)) ?? live.find(g => likeness(g.topic, topic) >= SAME_JOB)
  const misses = old?.misses ?? []
  const again = misses.length > 0 && now - misses.at(-1) < ONCE_MS && !(old.hits.at(-1) > misses.at(-1))
  const { name, id } = old ?? { name: gap.name, id: hash('gap', fold(gap.name), now) }
  const next = {
    id, ...gap, name,
    topic: [...new Set([...topic, ...old?.topic ?? []])].slice(0, TOPIC_LIMIT),
    misses: again ? misses : [...misses, now].slice(-TIMES_LIMIT),
    hits: old?.hits ?? [],
    lastAt: now,
  }
  return sorted([next, ...live.filter(g => g !== old)])
}

/** The book after work on `topic` was done with nothing left open; the same array when it says nothing about a gap. */
export function hit(gaps, topic, now) {
  const about = gaps.filter(g => isLive(g, now) && likeness(g.topic, topic) >= SAME_JOB)
  if (about.length === 0) return gaps
  return sorted(gaps.map(g => about.includes(g) ? { ...g, hits: [...g.hits, now].slice(-TIMES_LIMIT), lastAt: now } : g))
}

const isGap = g => typeof g.name === 'string' && NEEDS.includes(g.needs) && Array.isArray(g.misses) && Array.isArray(g.hits) && Array.isArray(g.topic)

/**
 * `miss(agent, args, turn)`: the written gap `{ id, name }` or undefined (`args` = task_abort's `gap`, `turn` = { attempts,
 * refused, topic }); `worked(session, record, events)`: a finished piece of work (performance.js).
 */
export function setupGaps(ctx, { dir, log = () => {}, now = Date.now }) {
  const book = new Book(dir, 'gaps', isGap)
  const safely = fn => { try { return fn() } catch (error) { log(ctx, 'warn', `gaps: not written: ${error?.message ?? error}`); return undefined } }
  return {
    miss: (agent, args, turn = {}) => safely(() => {
      if (agent?.session === undefined || isExam(agent.session) || agent.session.header?.parentSession !== undefined) return undefined
      const gap = gapOf(args, turn)
      if (gap === undefined) return undefined
      const at = now()
      book.update(gaps => miss(gaps, gap, turn.topic ?? [], at))
      const written = book.all().find(g => g.lastAt === at)
      return written === undefined ? undefined : { id: written.id, name: written.name }
    }),
    worked: (session, record, events) => safely(() => {
      if (record?.outcome !== 'ok' || isExam(session) || session?.header?.parentSession !== undefined) return
      const asked = events.find(e => e?.type === 'user/message' && e.data?.source?.kind === 'user')
      const topic = topicOf(textOf(asked?.data?.content))
      if (topic.length > 1 && book.all().length > 0) book.update(gaps => hit(gaps, topic, now()))
    }),
  }
}
