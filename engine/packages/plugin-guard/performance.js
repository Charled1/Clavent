// How well the agent does its work, whatever model is behind it (harness item 6, ADR-0084).
//
// One line per finished piece of work in $DSH_HOME/android/performance.jsonl, for conversations and scheduled tasks alike.
// The outcome is judged from the session log (what the phone proved, what failed and was never made good, how the turn
// ended), never from what the model says about itself, so every model is held to the same yardstick and a better harness
// shows as a better number. The app reads the file (Kotlin: AgentPerformanceStore).
//   - `ok`      the work ended and nothing in it is open;
//   - `doubt`   it was called done, but an action was never proven or a failed step never made good;
//   - `failed`  it ended without being done: given up, unfinished, a loop, a limit, a service error, cut off;
//   - `user`    the user stopped it, said no, or still has to answer. Neither a success nor a failure.
// A line without an outcome marks work that has started. It is written before the work, because a task that ran out of time
// is killed with its engine: a start without an end is how such work is still counted.
// No request, answer, argument, tool or app name is kept.
import { createHash } from 'node:crypto'
import { appendFileSync, mkdirSync, renameSync, statSync } from 'node:fs'
import { join } from 'node:path'
import { isExam } from './book.js'
import { openTurnEvents, OUTCOME_TYPE, textOf } from './continuation.js'
import { APP_PROMPT_PREFIX } from './plan-carry.js'
import { BOOKKEEPING, callIdOf, selfCheck, unanswered, verdictOf } from './self-check.js'
import { TASK_DONE } from './task-done.js'

export const PERFORMANCE_FILE = 'performance.jsonl'
/** The file before this one; together they hold some thousand pieces of work. */
export const PERFORMANCE_OLD = 'performance.old.jsonl'
const VERSION = 1
const FILE_LIMIT = 512 * 1024

/** The tool itself waits for the user. */
const ASKS = /(?:^|__)(?:ask_user_question|screen_handoff)$/
/** McpHandler.USER_APPROVED_NOTE right above the verdict: a card was open during this call. */
const CARD = /\n\[user approved this action\]\n\neffect: [^\n]*$/
/** turn-outcome reason → why the work was not done. */
const NOT_DONE = { gave_up: 'gave_up', pending_work: 'unfinished', continue_limit: 'unfinished', loop: 'loop', budget: 'limit' }

/** How long at least one of the [from, to] spans was open. */
function covered(spans) {
  let total = 0
  let until = -Infinity
  for (const [from, to] of spans.filter(([from, to]) => to > from).sort((a, b) => a[0] - b[0])) {
    total += Math.max(0, to - Math.max(from, until))
    until = Math.max(until, to)
  }
  return total
}

/** The calls of a turn: how many, how they went, what they took, and what was left open at the end. */
function walk(events, infoOf) {
  const calls = new Map()
  const asks = new Map()
  const declined = new Set()
  const answers = new Map()
  const spans = { tools: [], user: [] }
  const count = { calls: 0, failed: 0, repeated: 0 }
  let openAction = false
  let openRead = false
  let openNo = false
  let unconfirmed = false
  for (const e of events) {
    const data = e?.data
    if (e?.type === 'tool/call') calls.set(data?.callId, { name: String(data?.name ?? ''), args: String(data?.arguments ?? ''), at: e.time })
    else if (e?.type === 'approval/asked') asks.set(data?.id, { callId: data?.callId, at: e.time })
    else if (e?.type === 'approval/decided') {
      const ask = asks.get(data?.id)
      if (ask === undefined) continue
      spans.user.push([ask.at, e.time])
      if (data.outcome === 'rejected') declined.add(ask.callId)
    }
    if (e?.type !== 'tool/result') continue
    const message = data?.message
    const call = calls.get(callIdOf(message))
    if (call === undefined) continue
    const { name, args, at } = call
    const text = textOf(message.content)
    if (name === TASK_DONE && text.includes('\nself-check: unconfirmed: ')) unconfirmed = true
    if (BOOKKEEPING.has(name)) continue
    const { effect } = verdictOf(name, message)
    const { read = false } = infoOf(name)
    const no = declined.has(callIdOf(message)) || effect === 'NEEDS_USER'
    spans[no || ASKS.test(name) || CARD.test(text) ? 'user' : 'tools'].push([at, e.time])
    count.calls++
    const key = `${name} ${args}`
    const ok = message.isError !== true && effect !== 'FAILED' && effect !== 'UNKNOWN'
    if (no) openNo = true
    // Asked again for what it already knew: the same answer, or a refusal by the loop guard.
    else if (read && answers.has(key) && (!ok || answers.get(key) === text)) count.repeated++
    else if (!ok) count.failed++
    if (no) continue
    if (read) {
      if (ok) answers.set(key, text)
      openRead = !ok && !answers.has(key)
    } else {
      // An action whose answer was lost is in doubt, not failed: selfCheck knows whether a read settled it.
      openAction = !ok && effect !== 'UNKNOWN' && !unanswered(data)
      if (!openAction) {
        openRead = openNo = false
        answers.clear()
      }
    }
  }
  return { count, spans, openNo, unconfirmed, openFailure: openAction || openRead }
}

function outcomeOf(events, infoOf, { openNo, openFailure, unconfirmed }) {
  const end = events.at(-1)?.data?.reason ?? {}
  const said = events.findLast(e => e?.type === OUTCOME_TYPE)?.data?.reason
  if (end.kind === 'aborted') return end.reason?.kind === 'user' ? ['user', 'stopped'] : ['failed', 'cut']
  if (end.kind === 'error') return ['failed', 'error']
  if (end.kind === 'max-tokens') return ['failed', 'limit']
  if (said in NOT_DONE) return ['failed', NOT_DONE[said]]
  if (end.kind === 'blocked') return ['failed', 'limit']
  if (said === 'needs_user') return ['user', 'asked']
  if (openNo) return ['user', 'declined']
  if (unconfirmed || said === 'unchecked' || selfCheck(events, infoOf).unchecked === true) return ['doubt', 'unproven']
  return openFailure ? ['doubt', 'failed_step'] : ['ok']
}

/**
 * What one turn's events (its `turn/start` to its `turn/end`) say about the work. `infoOf(name)` as in self-check.js.
 * @returns undefined when nothing was done in it and `always` is not set: a conversation is not work.
 */
export function workRecord(events, infoOf, { always = false } = {}) {
  const walked = walk(events, infoOf)
  if (walked.count.calls === 0 && !always) return undefined
  const { spans } = walked
  let steps = 0
  let helps = 0
  const closings = new Set()
  let stepAt
  const think = []
  for (const e of events) {
    if (e?.type === 'step/start') stepAt = e.time
    else if (e?.type === 'assistant/message') {
      steps++
      if (stepAt !== undefined) think.push([stepAt, e.time])
    } else if (e?.type === 'user/message' && String(e.data?.source?.kind).startsWith('android-')) helps++
    else if (e?.type === 'tool/call' && e.data?.name === TASK_DONE) closings.add(e.data.callId)
    else if (e?.type === 'tool/result' && e.data?.message?.isError === true && closings.has(callIdOf(e.data.message))) helps++
  }
  const [outcome, why] = outcomeOf(events, infoOf, walked)
  const user = covered(spans.user)
  const request = events.find(e => e?.type === 'user/message' && e.data?.source?.kind === 'user')
  return {
    ms: events.at(-1).time - events[0].time,
    think: covered(think),
    // A card that was open while tools ran is the user's time.
    tools: covered([...spans.tools, ...spans.user]) - user,
    user,
    steps,
    ...walked.count,
    helps,
    outcome,
    ...why === undefined ? {} : { why },
    ...textOf(request?.data?.content).startsWith(APP_PROMPT_PREFIX.trim()) ? { resumed: true } : {},
  }
}

const number = value => Number.isFinite(Number(value)) ? Math.max(0, Math.round(Number(value))) : 0

/**
 * Installs the record. Options: `dir` (the file's folder), `app` (the app version), `infoOf(agentSession)` = the tool
 * lookup workRecord needs, `isTask(rootId)`, `log(ctx, level, text)`, `limit` (bytes, tests).
 * `onWork(session, record, events)`: called with every finished piece of work.
 * @returns `spend(rootId, usage)`: adds a model call's tokens, a subagent's too, to the root conversation's open turn.
 */
export function setupPerformance(ctx, { dir, app = '', infoOf, isTask = () => false, log = () => {}, limit = FILE_LIMIT, onWork = () => {} }) {
  /** Root session id → its open turn. */
  const open = new Map()
  const file = join(dir, PERFORMANCE_FILE)
  const safely = fn => { try { fn() } catch (error) { log(ctx, 'warn', `performance not recorded: ${error?.code ?? error?.message ?? error}`) } }
  const write = line => {
    mkdirSync(dir, { recursive: true })
    const size = (() => { try { return statSync(file).size } catch { return 0 } })()
    // Renamed, not trimmed: several engines append to it at once and a rewrite would lose their lines.
    if (size >= limit) renameSync(file, join(dir, PERFORMANCE_OLD))
    appendFileSync(file, JSON.stringify(line) + '\n')
  }
  const idOf = (session, turn) => `${createHash('sha256').update(String(session.id)).digest('hex').slice(0, 12)}-${turn}`

  ctx.on('session/event', (session, event) => {
    if (session?.header?.parentSession !== undefined) return
    const root = String(session?.id)
    if (event?.type === 'turn/start') {
      open.set(root, { turn: event.data?.turn, task: isTask(root), started: false, tokens: { in: 0, cached: 0, out: 0 } })
      return
    }
    const work = open.get(root)
    if (work === undefined) return
    const head = () => {
      const { provider = '', model = '' } = session.requestHeader?.()?.config ?? {}
      return { v: VERSION, id: idOf(session, work.turn), at: event.time, run: isExam(session) ? 'exam' : work.task ? 'task' : 'chat', app, provider, model }
    }
    if (!work.started && (event.type === 'request/header' ? work.task : event.type === 'tool/call' && !BOOKKEEPING.has(event.data?.name))) {
      work.started = true
      safely(() => write(head()))
    }
    if (event.type !== 'turn/end') return
    open.delete(root)
    if (!work.started) return
    safely(() => {
      const events = openTurnEvents(session, work.turn)
      if (events.at(-1)?.type !== 'turn/end') events.push(event)
      const record = workRecord(events, infoOf(session), { always: true })
      write({ ...head(), ...record, tokens: work.tokens })
      onWork(session, record, events)
    })
  })

  return {
    spend: (root, usage) => {
      const tokens = open.get(root)?.tokens
      if (tokens === undefined) return
      tokens.in += number(usage?.inputTokens) + number(usage?.cacheWriteTokens)
      tokens.cached += number(usage?.cacheReadTokens)
      tokens.out += number(usage?.outputTokens)
    },
  }
}
