// The task list across turns (harness item 3, ADR-0081). dsh's todo list is turn-scoped: a new turn starts without
// one. So the plan was lost exactly where a long task needs it:
//   resumed:   the engine (or the app) died mid-task and the app sent its continue prompt. The list is written into
//              the new turn, so the task card, the reminders, the continuation and the task_done gate go on with it.
//   offered:   the agent stopped with open items (a question, a blocker, the user's Stop) and the user wrote again.
//              Only the model can tell whether that continues the task, so it is shown the list and writes it itself.
//   compacted: the turn's own list was condensed into a summary; the model gets the exact list back.
// Everything is read from the session log, so it needs no state of its own and survives the next restart too.
import { textOf, userMessage } from './continuation.js'
import { TODO_TOOL } from './todo-nudge.js'

/** `source.kind` of the injected note (the app does not show it as the user's message). */
export const PLAN_SOURCE = 'android-plan'
/**
 * The app's continue prompt after an engine or app restart starts with this (Kotlin: APP_PROMPT_PREFIX in
 * DshHistory.kt, which also keeps such a prompt out of the visible chat).
 */
export const APP_PROMPT_PREFIX = '[DSH] '

const LIST_LIMIT = 4000
const REQUEST_LIMIT = 600
/** Screen, notification and web text the app wrapped; a block without its end counts up to the end of the text. */
const UNTRUSTED = /<untrusted\b[\s\S]*?(?:<\/untrusted>|$)/gi

const isOpen = todo => todo?.status === 'pending' || todo?.status === 'in_progress'
const fromUser = message => message?.source?.kind === 'user'
const fromApp = message => fromUser(message) && textOf(message.content).startsWith(APP_PROMPT_PREFIX.trim())

/** The user's own words that started the task worked on at [end]: past the app's continue prompts, bounded. */
export function requestBefore(events, end) {
  let first
  for (let i = end; i >= 0; i--) {
    const e = events[i]
    if (e?.type === 'user/message' && fromUser(e.data) && !fromApp(e.data)) first = e.data
    else if (e?.type === 'turn/start' && first !== undefined) break
  }
  const text = textOf(first?.content).replace(UNTRUSTED, '').trim()
  return text.length > REQUEST_LIMIT ? '…' + text.slice(-REQUEST_LIMIT) : text
}

/** Index of the last list the previous turn wrote; a turn the app resumed without one counts as the turn before it. */
function previousList(events, start) {
  let resumed = false
  for (let i = start - 1; i >= 0; i--) {
    const e = events[i]
    if (e?.type === 'todo/write') return i
    if (e?.type === 'user/message' && fromApp(e.data)) resumed = true
    else if (e?.type === 'turn/start') {
      if (!resumed) return -1
      resumed = false
    }
  }
  return -1
}

/**
 * The list the model must be given before its next step, or null. `events` = the session log, `messages` = what the
 * step brings in (the turn's opening message is not in the log yet).
 */
export function planToCarry(events, messages = []) {
  let start = events.length - 1
  let list = -1
  let shown = -1
  let compacted = -1
  let stepped = false
  for (; start >= 0 && events[start]?.type !== 'turn/start'; start--) {
    const e = events[start]
    if (e?.type === 'todo/write') list = Math.max(list, start)
    else if (e?.type === 'compaction/summary') compacted = Math.max(compacted, start)
    else if (e?.type === 'user/message' && e.data?.source?.kind === PLAN_SOURCE) shown = Math.max(shown, start)
    else if (e?.type === 'step/start') stepped = true
  }
  if (start < 0) return null
  let kind = 'compacted'
  if (list >= 0) {
    if (compacted < Math.max(list, shown)) return null
  } else {
    if (stepped || messages.length === 0) return null
    list = previousList(events, start)
    kind = messages.some(fromApp) ? 'resumed' : 'offered'
  }
  const todos = events[list]?.data?.todos
  if (!Array.isArray(todos) || !todos.some(isOpen)) return null
  return { kind, todos: todos.map(({ content, status }) => ({ content, status })), request: requestBefore(events, list) }
}

/** The numbered list; a long one folds its completed items, then its tail. */
function listText(todos) {
  const lines = todos.map((todo, i) => `${i + 1}. [${todo.status}] ${JSON.stringify(todo.content)}`)
  const full = lines.join('\n')
  if (full.length <= LIST_LIMIT) return full
  const open = lines.filter((_, i) => isOpen(todos[i]))
  const kept = []
  let size = 0
  for (const line of open) {
    size += line.length + 1
    if (size > LIST_LIMIT) break
    kept.push(line)
  }
  const rest = open.length - kept.length
  return [`(${todos.length - open.length} completed item(s) not shown)`, ...kept, ...rest > 0 ? [`(${rest} more open item(s) not shown)`] : []].join('\n')
}

const INTRO = {
  resumed: 'The work was interrupted and goes on in this turn. Its task list was carried over and is this turn\'s list now (the user follows it):',
  offered: 'The previous turn stopped with open items in its task list:',
  compacted: 'Earlier messages were condensed into a summary. This is your task list exactly as you last wrote it:',
}
const OUTRO = {
  resumed: 'Completed items already took effect: do not redo them. An in_progress item may have partly happened before the interruption: ' +
    `check the real state first, then finish it. Go on with the open items and keep the list current with ${TODO_TOOL}.`,
  offered: `If the user's message continues that task (an answer you asked for, "continue", a follow-up), first call ${TODO_TOOL} with the ` +
    'complete list, completed items still completed, then go on with the open items. An in_progress item may have partly happened: check the ' +
    'real state first. If the message is about something else, ignore this note and do not mention it.',
  compacted: `If later results finished more of it, update it with ${TODO_TOOL} first. Do not redo completed items; go on with the open ones.`,
}

/** The model-facing note. */
export function planText({ kind, todos, request }) {
  return [
    'Note from the app, not from the user. ' + INTRO[kind],
    listText(todos),
    ...request ? [`The request it belongs to: ${JSON.stringify(request)}`] : [],
    OUTRO[kind],
  ].join('\n')
}

/** Installs the note at `agent/pre-step`. Options: `log(ctx, level, text)`, `createMessage` (tests). */
export function setupPlanCarry(ctx, { log = () => {}, createMessage = userMessage } = {}) {
  // Outermost, after the compaction and the other steps' own messages are settled.
  ctx.on('agent/pre-step', async (input, next) => {
    const decision = await next()
    const agent = input.agent
    const session = agent?.session
    // Subagents work from their parent's prompt; only the conversation carries a list over.
    if (decision?.kind === 'reject' || input.signal?.aborted || session === undefined || session.header?.parentSession !== undefined) return decision
    try {
      const messages = decision?.messages ?? []
      const plan = planToCarry(session.snapshotEvents?.() ?? [], messages)
      if (plan === null || ctx.tools.get?.(TODO_TOOL, agent) === undefined) return decision
      const open = plan.todos.filter(isOpen).length
      const message = await createMessage({
        content: [{ type: 'text', text: planText(plan) }],
        source: { kind: PLAN_SOURCE, form: 'notice', summary: `task list ${plan.kind}: ${open} open` },
      })
      if (plan.kind === 'resumed') session.append('todo/write', { todos: plan.todos })
      log(ctx, 'info', `task list ${plan.kind} in ${session.id}: ${open} of ${plan.todos.length} open`)
      return { ...decision, messages: [...messages, message] }
    } catch (error) {
      log(ctx, 'warn', `task list not carried over: ${error?.message ?? error}`)
      return decision
    }
  }, { prepend: true })
}
