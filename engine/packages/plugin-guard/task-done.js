// R21 (Mika report 2026-12-04, loop guard): the model had no explicit way to say a task is finished; a plain reply
// with open todos was pushed on, and a finished task was told nothing. task_done closes the turn as done with a
// short summary: it is refused while the turn's todo list has open items (finish them, or use task_abort), further
// tool calls in that turn are refused (repeat-guard.js) and continuation.js records the turn as `done`.
//
// Inline report 2026-12-10 (items 7+9): task_done was declared repeatedly while research was still running, and the
// open-todo check is vacuous on turns that never wrote a list. Evidence gate: a multi-step turn (TODO_REQUIRED_AFTER
// tool calls) that never wrote a todo list cannot close as done, and an empty summary never closes either — the model
// writes the list, marks the work, and says what was done and how it was checked.
//
// Self-check 2026-12-20 (ADR-0082): it is also refused while an action is in doubt (self-check.js). The last line of the
// result tells the app how the closing answered that: `self-check: confirmed` or `self-check: unconfirmed: <what>`
// (Kotlin: ToolEvidence).

import { TODO_REQUIRED_AFTER } from './todo-nudge.js'

export const TASK_DONE = 'task_done'

/** What a result repeats of the model's words; the app keeps 4000 characters of it and needs its last line. */
const SUMMARY_LIMIT = 500
const UNCONFIRMED_LIMIT = 300
/** Models fill an optional field with these when they mean "nothing". */
const NOTHING = /^(none|nothing|no|n\/?a|null|yok|hiçbiri|hicbiri|-+)[.!]?$/i

const oneLine = text => String(text ?? '').replace(/\s+/g, ' ').trim()

/**
 * The model-facing tool. `statsOf(exec)` = { open, hasList, toolCalls, check } of the current turn (index.js reads them
 * from the session via continuation.js turnStatsOf and self-check.js); without it, `openTodos(exec)` alone gates, as before.
 * `review(exec, summary)` = why a second look sends it back (review.js), if it does. `onDone(exec, args)` marks the turn closed. A refusal is thrown: dsh records a returned value as a success, whatever
 * it contains, and the continuation then read the refused call as "done" and ended the turn with open items.
 */
export function taskDoneDefinition({ openTodos = () => 0, statsOf, review = async () => undefined, onDone = () => {} } = {}) {
  return {
    name: TASK_DONE,
    description: 'Close the current task as DONE once everything asked is finished and checked. Give a one-sentence ' +
      'summary of what was done and how it was checked. Refused while todo items are still open, on a multi-step turn ' +
      'that never wrote a todo list, while an action\'s result is in doubt, or with an empty summary. After it, no more tools run in this turn: give the final reply.',
    parameters: {
      type: 'object',
      properties: {
        summary: { type: 'string', description: 'What was done, in one sentence.' },
        unconfirmed: { type: 'string', description: 'Only when you could not confirm a result: what, in one sentence in the user\'s language. The user sees it.' },
        lesson: { type: 'string', description: 'Only when something failed first and another way then worked: what to do next time, in one general sentence that names the tool or app. No personal data.' },
      },
      required: ['summary'],
      additionalProperties: false,
    },
    output: {
      schema: {},
      render: (_args, value) => Array.isArray(value?.content) ? value.content : [{ type: 'text', text: String(value ?? '') }],
    },
    async execute(args, exec) {
      const stats = statsOf !== undefined
        ? (await statsOf(exec) ?? {})
        : { open: Number(await openTodos(exec)) || 0, hasList: true, toolCalls: 0 }
      const open = Number(stats.open) || 0
      if (open > 0) {
        throw new Error(`task_done was refused: ${open} todo item(s) are still open. Finish them and mark them completed, ` +
          'or, if they cannot be done, call task_abort with the reason.')
      }
      const summary = String(args?.summary ?? '').trim()
      if (stats.hasList === false && (Number(stats.toolCalls) || 0) >= TODO_REQUIRED_AFTER) {
        throw new Error('task_done was refused: this multi-step turn never wrote a todo list, so there is no checked ' +
          'progress to close on. Call todo_write now with the steps taken marked completed (and anything ' +
          'remaining still open), then call task_done again — or task_abort if the task is not actually finished.')
      }
      if (summary === '') {
        throw new Error('task_done was refused: give a one-sentence summary of what was done and how it was checked, ' +
          'or call task_abort with the reason if it is not finished.')
      }
      const said = oneLine(args?.unconfirmed)
      const unconfirmed = NOTHING.test(said) ? '' : said.slice(0, UNCONFIRMED_LIMIT)
      const check = stats.check ?? {}
      if (unconfirmed === '' && check.refusal !== undefined) throw new Error(check.refusal)
      // Last, because it costs a model call. What the closing already admits needs no second look.
      const question = unconfirmed === '' ? await review(exec, summary) : undefined
      if (question !== undefined) throw new Error(question)
      await onDone(exec, { ...args, summary })
      const answer = unconfirmed !== '' ? `\n\nself-check: unconfirmed: ${unconfirmed}` : check.questioned === true ? '\n\nself-check: confirmed' : ''
      return {
        content: [{
          type: 'text',
          text: `Task closed as done (${summary.slice(0, SUMMARY_LIMIT)}). Do not call more tools in this turn. Give the final reply now` +
            `${unconfirmed !== '' ? ' and say plainly what is not confirmed' : ''}.${answer}`,
        }],
      }
    },
  }
}
