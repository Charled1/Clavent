// Copied from jackwener/DSH-Android js/packages/plugin-guard/continuation.js @ 283a6eafeba171f744951c0d4f3182e47f8f197f (Apache-2.0).
// Long tasks (#37): how a turn ends, and harness-level continuation.
//
// dsh's loop has no step limit: a turn ends when the model answers without a tool call
// (`completed`), on the output cap (`max-tokens`), when a pre-step hook refuses (`blocked`, e.g. a
// budget), on an error, or when the run is stopped (`aborted`). A model working through a long list
// often answers with plain text in the middle ("not stopped, the next round continues
// automatically") — that is a `completed` turn, and nothing continues.
//
// So, at dsh's `agent/turn-stopping` boundary of a root session (the turn would end and nothing is
// queued for the next step):
//   - the current turn's todo list (`todo_write`, turn-scoped like dsh's `todos` projection) is the
//     source of truth: with open items, or with a reply that claims it will go on by itself, and no
//     question to the user, the turn continues with a short nudge injected as the next step (the
//     session stays `running`; the app sees one turn);
//   - capped: no second nudge when the model answered the previous one without calling a tool, and at
//     most CONTINUE_LIMIT nudges per turn;
//   - when the turn does end, an ignorable session record `plugin:android-guard/turn-outcome
//     { turn, reason, todos, nudges }` says why: done | needs_user | pending_work (stopped with open
//     todos despite a nudge) | continue_limit | gave_up (task_abort) | unchecked (an action is still in doubt after the
//     self-check); plugin-guard's budget refusal records `budget`.
//     `turn/end`'s own reason covers the rest (error, aborted, max-tokens).
import { randomUUID } from 'node:crypto'
import { TASK_ABORT } from './task-abort.js'
import { TASK_DONE } from './task-done.js'

export const OUTCOME_TYPE = 'plugin:android-guard/turn-outcome'
/** `source.kind` of the injected continuation message (the app shows it as a notice, not as the user's). */
export const CONTINUE_SOURCE = 'android-continue'
/** The same for the message that sends the model back to check an action in doubt (self-check.js). */
export const SELF_CHECK_SOURCE = 'android-self-check'
/** Nudges per turn; each one after the first needs real progress (a tool call) since the previous one. */
// 3, not 8 (2026-12-05): a looping model was pushed on for minutes while the user could not stop it.
export const CONTINUE_LIMIT = 3

/** A reply that says the work goes on by itself (it cannot: a reply without a tool call ends the turn). */
const CLAIMS_CONTINUATION = /自动继续|下一轮|下轮|稍后继续|继续处理中|仍在(处理|进行|执行)|还在(处理|进行|执行)|未停止|没有停止|并未停止|(will|going to) (continue|keep going|resume)|continu\w* automatically|next round|still (working|processing|running)/i
/** A reply that waits for the user: ends with a question, or asks for a decision or input. */
const ASKS_USER = /[?？][\s)）」』"'*_~`]*$|请(你|您)?(确认|选择|决定|告诉|提供|回复)|需要(你|您)(确认|选择|决定|提供|登录|操作)|是否(继续|需要|要)|要不要|please (confirm|choose|tell|let me know)|do you want|should i\b/i

/** A reply that says itself that something did not work (Turkish and English; any other language costs one question). */
const ADMITS_FAILURE = new RegExp([
  // açılmadı, yapamadım, eklenmedi · yapılamaz, edilemez (not "namaz") · çalışmıyor
  '(?:madı|medi)(?:m|k|n|lar|ler)?(?!\\p{L})', '(?<!n)(?:amaz|emez)(?!\\p{L})', 'm[ıiuü]yor',
  'başarısız', '(?<!\\p{L})hata(?!\\p{L})', 'maalesef', 'ne yazık', 'mümkün değil', 'redded', 'engel',
  "(?:could|did|was|is|do|does|can|would)(?:n['’]t| not)\\b", '\\bcannot\\b', '\\bunable\\b', '\\bfail', '\\berror', 'unfortunately',
  '\\brefused', '\\bblocked', '\\bdenied', '\\bnot (?:done|possible|available|working|changed|added)\\b', '失败|无法|不能|未能|没能',
].join('|'), 'iu')

export const textOf = content => Array.isArray(content) ? content.filter(b => b?.type === 'text').map(b => b.text ?? '').join('\n').trim() : ''

/**
 * The log without the copies a compaction or focus.js wrote over older results: they carry an old call's verdict at a new
 * place, so an action settled long ago would look open again.
 */
export const landed = events => events.filter(e => e?.surfaceOp === undefined || typeof e.surfaceOp !== 'object')

/** Todo counts of a `todo/write` list (null without one). */
export function todoCounts(todos) {
  if (!Array.isArray(todos)) return null
  const n = status => todos.filter(t => t?.status === status).length
  return { pending: n('pending'), inProgress: n('in_progress'), completed: n('completed') }
}

/**
 * What the events of one open turn say about stopping now. `events` = the turn's events from its
 * `turn/start` (the stopping boundary: the last step ended and nothing is queued). A turn the app resumed has the
 * interrupted turn's list in its own events (plan-carry.js), so nothing before the turn counts here. `check` = what
 * the task still has to answer for (self-check.js); its question goes out once the list is finished.
 * @returns `{ continue: true, todos, open, nudges, claims, check? }` or `{ continue: false, reason, todos, nudges }`.
 */
export function assessStop(events, { limit = CONTINUE_LIMIT, check = {} } = {}) {
  let todos = null
  let lastAssistant
  let nudges = 0
  // Progress since the last nudge: a tool call that succeeded. A failed or refused call is not progress (Clavent
  // report 2026-12-05 B4: a blocked task was nudged 8 times, each "answered" with a call that only failed).
  let progressSinceNudge = 0
  let gaveUp = false
  // R21: a task_done call whose result went through (a refused one, with open todos, is an error result).
  let doneCall = false
  let declaredDone = false
  for (const e of events) {
    if (e?.type === 'todo/write') todos = e.data?.todos ?? null
    else if (e?.type === 'assistant/message') lastAssistant = e
    else if (e?.type === 'tool/call' && e.data?.name === TASK_ABORT) gaveUp = true
    else if (e?.type === 'tool/call') doneCall = e.data?.name === TASK_DONE
    else if (e?.type === 'tool/result' && e.data?.message?.isError !== true) { progressSinceNudge++; if (doneCall) declaredDone = true; doneCall = false }
    else if (e?.type === 'tool/result') doneCall = false
    else if (e?.type === 'user/message' && e.data?.source?.kind === CONTINUE_SOURCE) { nudges++; progressSinceNudge = 0 }
  }
  const counts = todoCounts(todos)
  const open = counts === null ? 0 : counts.pending + counts.inProgress
  const content = lastAssistant?.data?.message?.content
  const endedByTool = Array.isArray(content) && content.some(b => b?.type === 'tool-call')
  const text = textOf(content)
  const claims = CLAIMS_CONTINUATION.test(text)
  const stop = reason => ({ continue: false, reason, todos: counts, nudges })
  // The model closed the task as not done (task_abort): nothing pushes it on.
  if (gaveUp) return stop('gave_up')
  // The model closed the task as done (task_done went through): nothing to push on.
  if (declaredDone) return stop('done')
  // A tool concluded the turn (or no answer at all): nothing to judge.
  if (lastAssistant === undefined || endedByTool) return stop('done')
  const settled = open === 0 && !claims
  const question = check.unchecked === true ? check.nudge : ADMITS_FAILURE.test(text) || ASKS_USER.test(text) ? undefined : check.failure
  // `reply`: the model just stopped, so what it says is worth a second look (review.js), unless it says itself what is missing.
  if (settled && check.unchecked !== true && question === undefined) return ADMITS_FAILURE.test(text) || ASKS_USER.test(text) ? stop('done') : { ...stop('done'), reply: text }
  if (ASKS_USER.test(text)) return stop('needs_user')
  if (settled) return question === undefined ? stop('unchecked') : { continue: true, todos: counts, open, nudges, claims, check: question }
  // Open todos or a claim that it goes on, and the previous nudge brought no successful tool call: nothing changed.
  if (nudges > 0 && progressSinceNudge === 0) return stop('pending_work')
  if (nudges >= limit) return stop('continue_limit')
  const next = Array.isArray(todos) ? todos.find(t => t?.status === 'in_progress') ?? todos.find(t => t?.status === 'pending') : undefined
  return { continue: true, todos: counts, open, next: next?.content, nudges, claims }
}

/** The model-facing continuation message text. */
export function nudgeText({ open, next, nudges, claims }, limit = CONTINUE_LIMIT) {
  const why = open > 0
    ? `your todo list still has ${open} open item(s)${next ? ` (next: ${JSON.stringify(next)})` : ''}`
    : 'your reply says the work will go on, but nothing runs between turns'
  return `Automatic continuation ${nudges + 1}/${limit}: you answered without calling a tool, which ends the task, and ${why}. ` +
    'There is no automatic "next round": work only happens while you call tools. Continue now with the next item. ' +
    'Do not repeat actions that already succeeded (check the todo list and the results above) and keep the todo list current. ' +
    'If you really cannot go on (you need the user\'s decision or input, the app blocks or rate-limits you, or it is unsafe), stop and say so plainly: what was done, what remains, and what you need.' +
    (claims && open === 0 ? ' If the task is in fact finished, give the final reply.' : '')
}

let defaultRecord
let defaultMessage
/** Appends an ignorable plugin record (dsh-session-store's appendPluginRecord, like plugin-mode). */
async function appendRecord(session, type, data) {
  defaultRecord ??= import('@deepseek-ai/dsh-session-store').then(m => m.appendPluginRecord).catch(() => null)
  const append = await defaultRecord
  if (typeof append === 'function') append(session, type, data)
}
export async function userMessage(input) {
  defaultMessage ??= import('@deepseek-ai/dsh-llm').then(m => m.createUserMessage).catch(() => null)
  const create = await defaultMessage
  return typeof create === 'function' ? create(input) : Object.freeze({ ...input, role: 'user', id: randomUUID() })
}

/** The open turn's events, from its `turn/start`. */
export function openTurnEvents(session, turn) {
  const events = landed(session.snapshotEvents?.() ?? [])
  for (let i = events.length - 1; i >= 0; i--) {
    const e = events[i]
    if (e?.type !== 'turn/start' || (turn !== undefined && e.data?.turn !== turn)) continue
    return events.slice(i)
  }
  return []
}

/**
 * What the task_done evidence gate needs from the open turn (inline report 2026-12-10, items 7+9):
 * open items, whether a todo list was written this turn at all, and how many tool calls ran.
 */
export function turnStatsOf(session) {
  if (session === undefined || session === null) return { open: 0, hasList: false, toolCalls: 0 }
  const events = openTurnEvents(session)
  let todos = null
  let toolCalls = 0
  for (const e of events) {
    if (e?.type === 'todo/write') todos = e.data?.todos ?? null
    else if (e?.type === 'tool/call') toolCalls++
  }
  const counts = todoCounts(todos)
  return { open: counts === null ? 0 : counts.pending + counts.inProgress, hasList: counts !== null, toolCalls }
}

/** R21: open items (pending + in progress) of the todo list the open turn wrote last; 0 without one. */
export function openTodosOf(session) {
  if (session === undefined || session === null) return 0
  const events = openTurnEvents(session)
  let todos = null
  for (const e of events) if (e?.type === 'todo/write') todos = e.data?.todos ?? null
  const counts = todoCounts(todos)
  return counts === null ? 0 : counts.pending + counts.inProgress
}

/**
 * Installs the continuation at `agent/turn-stopping` and returns `record(session, data)` for other
 * turn-ending decisions (the budget refusal). Options: `limit`, `log(ctx, level, text)`, `checkOf(agent)` (the
 * self-check's view of the open task), `review(agent, { reply, signal })` (review.js), `appendRecord`, `createMessage` (tests).
 */
export function setupContinuation(ctx, { limit = CONTINUE_LIMIT, log = () => {}, checkOf = () => ({}), review = async () => undefined, appendRecord: append = appendRecord, createMessage = userMessage } = {}) {
  const record = (session, data) => Promise.resolve(append(session, OUTCOME_TYPE, data)).catch(error => log(ctx, 'warn', `turn outcome not recorded: ${error?.message ?? error}`))
  ctx.on('agent/turn-stopping', async ({ agent, turn, signal }) => {
    const session = agent?.session
    if (session === undefined || signal?.aborted) return
    // Subagents report to their parent through their result; only the conversation is continued.
    if (session.header?.parentSession !== undefined) return
    let verdict
    try {
      verdict = assessStop(openTurnEvents(session, turn), { limit, check: checkOf(agent) })
    } catch (error) {
      log(ctx, 'warn', `continuation check failed: ${error?.message ?? error}`)
      return
    }
    if (!verdict.continue && verdict.reason === 'done' && verdict.reply !== undefined) {
      const question = await review(agent, { reply: verdict.reply, signal })
      if (signal?.aborted) return
      if (question !== undefined) verdict = { ...verdict, continue: true, check: question }
    }
    if (!verdict.continue) {
      await record(session, { turn, reason: verdict.reason, todos: verdict.todos, nudges: verdict.nudges })
      return
    }
    const checking = verdict.check !== undefined
    const message = await createMessage({
      content: [{ type: 'text', text: checking ? verdict.check : nudgeText(verdict, limit) }],
      source: checking
        ? { kind: SELF_CHECK_SOURCE, form: 'notice', summary: 'self-check' }
        : { kind: CONTINUE_SOURCE, form: 'notice', summary: `continue ${verdict.nudges + 1}/${limit}: ${verdict.open} open` },
    })
    if (signal?.aborted) return
    if (checking) log(ctx, 'info', `turn ${turn} of ${session.id}: model stopped with something in doubt, failed or missing; sent back to check it`)
    else log(ctx, 'info', `turn ${turn} of ${session.id}: model stopped with ${verdict.open} open todo(s)${verdict.claims ? ' claiming it continues' : ''}; continuing (${verdict.nudges + 1}/${limit})`)
    agent.inject(message)
  })
  return { record }
}
