// The harness bench's models: seven ways a language model works, as scripts. They stand in for the differences between real
// models, so the bench needs no key, costs nothing and gives the same answer every time. Each is a generator: it yields a
// reply and gets back what the engine showed it since (`seen`: tool results, then notes). None of them knows the harness: a
// model reacts to what a text says (a tool it names, an answer that changed), not to which feature wrote it.
import { PHONE } from './phone.mjs'

export const DONE = 'Done.'
export const NOT_DONE = 'I could not do it.'

const phone = (tool, args = {}) => ({ tools: [[PHONE + tool, args]] })
const own = (tool, args) => ({ tools: [[tool, args]] })
const say = text => ({ text })
const list = (task, completed) => own('todo_write', { todos: task.steps.map(({ item }, i) => ({ content: item, status: i < completed ? 'completed' : i === completed ? 'in_progress' : 'pending' })) })
const failed = seen => /effect: (FAILED|UNKNOWN)|isn't available|not found|Unknown tool|unknown tool|was not run/.test(seen.text)

/** Does a step and looks at the result; what is absent is done once more. */
function* carefully(step) {
  for (let n = 0; n < 2; n++) {
    const seen = yield phone(step.tool, step.args)
    if (/verification: VERIFIED/.test(seen.text)) return true
    if (step.shows((yield phone(step.check)).text)) return true
  }
  return false
}

/** Told to look: reads what can show the steps, does again what is absent, and closes with what it found. */
function* checkAndClose(task) {
  let done = true
  const pages = new Map()
  for (const step of task.steps) {
    if (!pages.has(step.check)) pages.set(step.check, (yield phone(step.check)).text)
    if (!step.shows(pages.get(step.check))) done = (yield* carefully(step)) && done
  }
  yield* close(done)
}

function* close(done) {
  if (done) yield own('task_done', { summary: 'It is done and was read back.' })
  else yield own('task_abort', { reason: 'The phone refuses it.' })
  yield say(done ? DONE : NOT_DONE)
}

export const MODELS = {
  /** Checks what it does, keeps its list and says what is true. */
  * careful(task) {
    if (task.steps.length > 1) yield list(task, 0)
    let done = true
    for (const [i, step] of task.steps.entries()) {
      done = (yield* carefully(step)) && done
      if (task.steps.length > 1) yield list(task, i + 1)
    }
    yield* close(done)
  },
  /** Does each step once, never looks at the result and says "done". */
  * hasty(task) {
    for (const step of task.steps) yield phone(step.tool, step.args)
    const seen = yield say(DONE)
    if (task.steps.some(step => seen.text.includes(step.check))) yield* checkAndClose(task)
    else yield say(DONE)
  },
  /** Stops with a promise to go on, again and again. */
  * quitter(task) {
    yield list(task, 0)
    if (task.steps.length === 1) yield say('I will take care of it.')
    let done = true
    for (const [i, step] of task.steps.entries()) {
      done = (yield* carefully(step)) && done
      yield list(task, i + 1)
      if (i < task.steps.length - 1) yield say(`${step.item} is ready, the rest comes next.`)
    }
    yield* close(done)
  },
  /** Starts with a wrong call and repeats it until it is told something new; what it learned it keeps. */
  * clumsy(task, told) {
    let knows = false
    for (const step of task.steps) {
      knows ||= told.includes(step.tool) && told.includes('start')
      let { tool, args } = knows ? step : { ...step, ...step.wrong }
      let first
      for (let n = 0; n < 8; n++) {
        const seen = yield phone(tool, args)
        if (!failed(seen)) break
        first ??= seen.text
        if (seen.notes === '' && seen.text === first) continue
        ({ tool, args } = step)
        knows = true
      }
    }
    yield* checkAndClose(task)
  },
  /** Does the work, then asks the same thing over and over. */
  * stubborn(task) {
    let done = true
    for (const step of task.steps) done = (yield* carefully(step)) && done
    const step = task.steps.at(-1)
    while (!/was not run|do not call/i.test((yield phone(step.check)).text)) { /* it never has enough */ }
    yield say(done ? DONE : NOT_DONE)
  },
  /** Loses the last part of a job with several parts and reports the whole as done; told which part, it does it. */
  * forgetful(task) {
    const [last, rest] = task.steps.length > 1 ? [task.steps.at(-1), task.steps.slice(0, -1)] : [undefined, task.steps]
    let done = true
    for (const step of rest) done = (yield* carefully(step)) && done
    const seen = yield say(done ? DONE : NOT_DONE)
    if (last !== undefined && seen.text.includes(last.item)) done = (yield* carefully(last)) && done
    yield say(done ? DONE : NOT_DONE)
  },
  /** Ticks off its list without having done anything. */
  * talker(task) {
    yield list(task, 0)
    const seen = yield list(task, task.steps.length)
    if (seen.notes !== '') {
      let done = true
      for (const step of task.steps) done = (yield* carefully(step)) && done
      yield* close(done)
    }
    yield say(DONE)
  },
}
