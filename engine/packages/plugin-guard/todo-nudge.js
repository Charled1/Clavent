// User report 2026-12-05: the app's task card stayed at "1/12" while the agent kept working — the model wrote its todo
// list once and never marked items done, so the card, the turn summary and the continuation guard all saw 11 open items.
// While a root session's list has open items, every TODO_NUDGE_EVERY tool steps without a todo_write add a one-line
// reminder to the tool result (an additional context, like the loop warning). It never blocks anything.
//
// Inline report 2026-12-10 (item 9): multi-step turns often never wrote a list at all, so that reminder never fired
// (and task_done had nothing to check against). A root turn with no todo_write yet is reminded at TODO_REQUIRED_AFTER
// tool steps and every TODO_NUDGE_EVERY steps after; a list that was written (even completed) opts out for the turn.

export const TODO_NUDGE_EVERY = 5
export const TODO_TOOL = 'todo_write'
/** Non-todo tool steps in a turn before a never-written list is called out; short turns stay exempt. */
export const TODO_REQUIRED_AFTER = 6

export class TodoNudge {
  #since = new Map()
  #missing = new Map()

  /**
   * One finished tool call in [root]: 'open' when a written list is stale, 'missing' when a multi-step
   * turn never wrote one, else false. `forget(root)` at turn end resets both counters.
   */
  step(root, toolName, openTodos) {
    if (toolName === TODO_TOOL) {
      this.#since.set(root, 0)
      this.#missing.set(root, { steps: 0, sawTodo: true })
      return false
    }
    if (openTodos > 0) {
      this.#missing.set(root, { steps: 0, sawTodo: true })
      const n = (this.#since.get(root) ?? 0) + 1
      this.#since.set(root, n)
      return n % TODO_NUDGE_EVERY === 0 ? 'open' : false
    }
    this.#since.delete(root)
    const m = this.#missing.get(root) ?? { steps: 0, sawTodo: false }
    m.steps++
    this.#missing.set(root, m)
    if (m.sawTodo) return false
    return m.steps >= TODO_REQUIRED_AFTER && (m.steps - TODO_REQUIRED_AFTER) % TODO_NUDGE_EVERY === 0 ? 'missing' : false
  }

  forget(root) {
    this.#since.delete(root)
    this.#missing.delete(root)
  }
}

export const todoNudgeText = open =>
  `Your todo list still shows ${open} open item(s). If any of them is finished, call ${TODO_TOOL} now and mark it ` +
  'completed (the user follows your progress on that list); keep the rest as they are.'

export const missingTodoText = () =>
  `This multi-step turn has no todo list yet: call ${TODO_TOOL} now with the remaining steps as items and keep it ` +
  'current (the user follows that list). A turn that never wrote a list cannot close with task_done.'
