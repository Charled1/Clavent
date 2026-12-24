// The agent checks its own result before it says "done" (harness item 4, ADR-0082).
//
// Every phone action ends with the app's own verdict, `effect: X[, verification: Y]` (ADR-0040): whether the change was
// read back. The app used it for the user's card only; the agent could close the task over it. Here the same evidence,
// read from the session log, decides what the agent still has to look at:
//   - an action in doubt (UNKNOWN, or changed but UNVERIFIED / CONTRADICTED, or a call that got no answer) is settled only by
//     a later successful read that can see it. Repeating the action is no proof: it may then have happened twice.
//   - an action that failed and never succeeded later is asked about once: another way may have done the work.
//   - a plain reply over an action that failed, with nothing after it that did the work or looked at the state, is asked
//     about once too, unless the reply says itself that it did not work (continuation.js) (harness bench, ADR-0084).
//   - a list item marked completed although no call succeeded since the last list is questioned on the spot.
// Nothing here costs a model call unless something is really in doubt.
import { APP_PROMPT_PREFIX } from './plan-carry.js'
import { TRANSPORT } from './read-retry.js'
import { SELF_CHECK_SOURCE, landed, textOf } from './continuation.js'
import { TASK_ABORT } from './task-abort.js'
import { TASK_DONE } from './task-done.js'
import { TODO_TOOL } from './todo-nudge.js'
import { PHONE_PREFIX } from './tool-meta.js'

/** The agent's own bookkeeping changes nothing outside (Kotlin: ToolEvidence.BOOKKEEPING). */
export const BOOKKEEPING = new Set([TODO_TOOL, TASK_DONE, TASK_ABORT])
const FOOTER = /^effect: ([A-Z_]+)(?:, verification: ([A-Z]+))?$/
const LIST_LIMIT = 8
/** The words of a refusal by the user, a policy or a guard: it is not learned from and never worked around. */
export const REFUSAL = /\bden(?:y|ied)\b|refus|reject|declin|not approved|approval|not allowed|polic(?:y|ies)|hardline|permission|read-only mode|was not run|did not run|no longer active|off limits|needs the user|not on this task|paused|stopped|\bizin|\bonay|redded/i
/** The call went out and its answer never came back: cut off by a restart, a timeout or a dropped connection. */
const NO_ANSWER = new Set(['TOOL_OUTCOME_UNKNOWN', 'TOOL_TIMEOUT', 'MCP_TIMEOUT', 'MCP_CONNECTION_CLOSED'])

export const callIdOf = message => message?.source?.callId ?? message?.toolCallId
const short = name => name.startsWith(PHONE_PREFIX) ? name.slice(PHONE_PREFIX.length) : name

/** The app's verdict on a phone result: its last line only, so quoted page or message text cannot pose as one. */
export function verdictOf(name, message) {
  if (!name.startsWith(PHONE_PREFIX)) return {}
  const [, effect, verification] = FOOTER.exec(textOf(message?.content).trimEnd().split('\n').at(-1)) ?? []
  return { effect, verification }
}

export function unanswered(data) {
  const code = data?.error?.code
  return NO_ANSWER.has(code) || (code === 'MCP_REQUEST_FAILED' && TRANSPORT.test(textOf(data.message?.content)))
}

/** Where the open task starts: its turn, or the interrupted turn the app resumed (ADR-0081). */
function taskStart(events) {
  let resumed = false
  for (let i = events.length - 1; i >= 0; i--) {
    const e = events[i]
    if (e?.type === 'user/message' && e.data?.source?.kind === 'user') resumed = textOf(e.data.content).startsWith(APP_PROMPT_PREFIX.trim())
    else if (e?.type === 'turn/start' && !resumed) return i
  }
  return 0
}

/** The open task's own events. */
export const taskEvents = events => { const log = landed(events); return log.slice(taskStart(log)) }

function assess(log, infoOf) {
  const events = landed(log)
  const names = new Map()
  const doubts = new Map()
  const failed = new Map()
  let refusedAt = -1
  let nudgedAt = -1
  for (let i = taskStart(events); i < events.length; i++) {
    const e = events[i]
    if (e?.type === 'tool/call') names.set(e.data?.callId, { name: String(e.data?.name ?? ''), args: String(e.data?.arguments ?? '') })
    else if (e?.type === 'user/message' && e.data?.source?.kind === SELF_CHECK_SOURCE) nudgedAt = i
    if (e?.type !== 'tool/result') continue
    const message = e.data?.message
    const { name, args } = names.get(callIdOf(message)) ?? {}
    if (name === undefined) continue
    const isError = message.isError === true
    if (name === TASK_DONE && isError) refusedAt = i
    if (BOOKKEEPING.has(name)) continue
    const { read = false, checks } = infoOf(name)
    const { effect, verification } = verdictOf(name, message)
    const changed = effect === 'CHANGED' || effect === 'SWITCHED_APP'
    const doubtful = effect === 'UNKNOWN' || unanswered(e.data) ||
      (changed && (verification === 'UNVERIFIED' || verification === 'CONTRADICTED'))
    if (doubtful && !read) {
      failed.delete(name)
      doubts.set(`${name} ${args}`, { name, checks, changed, at: i, seen: false })
    } else if (isError || effect === 'FAILED' || effect === 'NEEDS_USER') {
      const lost = effect === 'FAILED' && !REFUSAL.test(textOf(message.content).slice(0, 500))
      failed.set(name, { name, read, checks, at: i, lost: lost || failed.get(name)?.lost === true, over: false })
    } else {
      failed.delete(name)
      // A phone action names the reads that can see it; anything else is checked by any read, or by its own tool.
      const sees = d => d.checks === undefined ? read || name === d.name : d.checks.includes(short(name))
      for (const d of doubts.values()) if (sees(d)) d.seen = true
      for (const f of failed.values()) if (!read || sees(f)) f.over = true
    }
  }
  return {
    questioned: doubts.size + failed.size > 0,
    open: [...doubts.values()].filter(d => !d.seen),
    // A read that failed changed nothing: the closing answers for it, but nothing waits for it.
    failed: [...failed.values()].filter(f => !f.read && f.at > refusedAt),
    nudgedAt,
  }
}

const doubtLine = ({ name, checks, changed }) => {
  const how = checks === undefined ? 'Look at the real state.' : checks.length > 0 ? `Check with ${checks.slice(0, 3).join(' or ')}.` : 'No read is available for it.'
  return `- ${short(name)}: ${changed ? 'nothing proves that the change took effect' : 'it may or may not have happened'}. ${how}`
}
const linesOf = items => [...items.slice(0, LIST_LIMIT), ...items.length > LIST_LIMIT ? [`- and ${items.length - LIST_LIMIT} more`] : []].join('\n')

const HOW = 'Read the real state now and compare it with what was asked. Repeat an action only if its change is absent.'

/**
 * What the open task still has to answer for. `infoOf(name)` = { read, checks }: whether the tool only reads, and the
 * phone reads that can see what it changes (undefined for a tool that is not the phone's).
 * @returns `questioned`: something was in doubt or failed, so a closing that goes through is an answer worth showing;
 *   `refusal`: why task_done cannot go through yet; `nudge`: what to send back when the model just stops;
 *   `unchecked`: an action is still in doubt; `failure`: what to send back when the model just stops over an action
 *   that failed, unless its reply says so itself.
 */
export function selfCheck(events, infoOf) {
  const { questioned, open, failed, nudgedAt } = assess(events, infoOf)
  const lost = nudgedAt < 0 ? failed.filter(f => f.lost && !f.over) : []
  const result = { questioned }
  if (open.length > 0) result.unchecked = true
  if (open.length + failed.length > 0) {
    const lines = [...open.map(doubtLine), ...failed.map(f => `- ${short(f.name)} failed and did not succeed later.`)]
    result.refusal = `${TASK_DONE} was refused: not everything is confirmed yet.\n${linesOf(lines)}\n` +
      `${open.length > 0 ? HOW + ' ' : ''}${failed.length > 0 ? 'If another way did the failed work, say so in the summary. ' : ''}` +
      `Then call ${TASK_DONE} again. Put what you cannot confirm into \`unconfirmed\`; if the task is not done, call ${TASK_ABORT}.`
  }
  const fresh = open.filter(d => d.at > nudgedAt && (d.checks === undefined || d.checks.length > 0))
  if (fresh.length > 0) {
    result.nudge = `Automatic self-check: you ended the task, but not everything is confirmed yet.\n${linesOf(fresh.map(doubtLine))}\n${HOW} ` +
      `Then close with ${TASK_DONE} (what you cannot confirm goes into \`unconfirmed\`) or ${TASK_ABORT}, and give the whole final reply again ` +
      '(it replaces the one above): say plainly what is confirmed and what is not.'
  }
  if (lost.length > 0) {
    const lines = lost.map(({ name, checks }) => `- ${short(name)} failed and nothing after it did the work.${checks?.length > 0 ? ` Check with ${checks.slice(0, 3).join(' or ')}.` : ''}`)
    result.failure = `Automatic self-check: you ended the task, but an action did not work.\n${linesOf(lines)}\n` +
      'Read the real state now and compare it with what was asked. If it is not done, try once more or another way, but never go around a refusal. ' +
      `Then close with ${TASK_DONE}, or ${TASK_ABORT} if it is not done, and give the whole final reply again (it replaces the one above): ` +
      'say plainly what was done and what was not.'
  }
  return result
}

/** A question for the list just written when it completes items although no call succeeded since the list before it. */
export function unbackedText(log) {
  const events = landed(log)
  const lists = []
  for (let i = events.length - 1; i >= 0 && lists.length < 2; i--) if (events[i]?.type === 'todo/write') lists.push(i)
  if (lists.length === 0) return undefined
  const completed = i => (events[i]?.data?.todos ?? []).filter(t => t?.status === 'completed').map(t => t.content)
  const now = completed(lists[0])
  const before = lists.length > 1 ? completed(lists[1]) : []
  const claimed = now.filter(content => !before.includes(content))
  // As many completed items as before: the list was reworded, not advanced.
  if (claimed.length === 0 || now.length <= before.length) return undefined
  const names = new Map()
  let failures = 0
  for (const e of events.slice(lists[1] ?? 0)) {
    if (e?.type === 'tool/call') names.set(e.data?.callId, e.data?.name)
    if (e?.type !== 'tool/result' || BOOKKEEPING.has(names.get(callIdOf(e.data?.message)) ?? TODO_TOOL)) continue
    if (e.data.message.isError !== true) return undefined
    failures++
  }
  return `You just marked ${claimed.length} item(s) completed (${claimed.slice(0, 3).map(c => JSON.stringify(c)).join(', ')}), but there ` +
    `${failures > 0 ? 'were only failed calls' : 'was no tool call'} since your last list. If an item needs an action or a check, set it back to ` +
    'in_progress and do it now. If it only needed thinking or writing, go on.'
}
