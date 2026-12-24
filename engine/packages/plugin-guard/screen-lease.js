// claude-phone E5 — screen lease (spec docs/superpowers/specs/2026-11-28-screen-lease-design.md, ADR-0012 note).
// The phone has one screen the agent drives (the user's, or the background virtual display). Two jobs at
// once (a chat turn and a scheduled task) would tap into each other's flow, so one root session holds the
// screen at a time; others wait in arrival order. The owner keeps it until its turn ends or it makes no
// screen call for IDLE_MS. A wait over MAX_WAIT_MS is refused so no job hangs. Pure: clock and timers injected.

export const IDLE_MS = 90_000
export const MAX_WAIT_MS = 600_000
/** Model-facing refusal when the wait runs out. */
export const SCREEN_BUSY = 'The phone screen is busy with another job; try again later.'

/** Tools that put an app on the screen without being in the screen group. */
const OPENERS = new Set(['app_open', 'app_launch', 'app_open_link'])
/** Screen-group tools that never touch the live screen (an image file). */
const NOT_LIVE = new Set(['image_ocr'])
const PHONE_PREFIX = 'mcp__phone__'

/** Whether [name] drives or reads the live screen. [descriptorOf] returns the device tool's descriptor. */
export function isScreenTool(name, descriptorOf = () => undefined) {
  if (typeof name !== 'string') return false
  let tool = name
  if (tool.startsWith(PHONE_PREFIX)) tool = tool.slice(PHONE_PREFIX.length)
  else if (tool.startsWith('mcp__')) return false
  if (OPENERS.has(tool)) return true
  if (NOT_LIVE.has(tool)) return false
  let d
  try { d = descriptorOf(tool) ?? descriptorOf(name) } catch { return false }
  return d?.group === 'screen'
}

export class ScreenLease {
  constructor({ now = Date.now, idleMs = IDLE_MS, maxWaitMs = MAX_WAIT_MS, setTimer = setTimeout, clearTimer = clearTimeout } = {}) {
    this.now = now
    this.idleMs = idleMs
    this.maxWaitMs = maxWaitMs
    this.setTimer = setTimer
    this.clearTimer = clearTimer
    this.holder = undefined
    this.idle = undefined
    /** [{ owner, resolve, timer, cleanup }] in arrival order. */
    this.queue = []
  }

  get owner() { return this.holder }

  /** Resolves 'ok' once [owner] holds the screen, 'timeout' after maxWaitMs, 'aborted' if [signal] fires or its wait is dropped. */
  acquire(owner, { signal, onWait } = {}) {
    if (this.holder === undefined || this.holder === owner) {
      this.take(owner)
      return Promise.resolve('ok')
    }
    if (signal?.aborted) return Promise.resolve('aborted')
    return new Promise(resolve => {
      const entry = { owner, resolve: undefined, timer: undefined, cleanup: () => {} }
      const finish = result => {
        if (entry.resolve === undefined) return
        const r = entry.resolve
        entry.resolve = undefined
        this.clearTimer(entry.timer)
        entry.cleanup()
        this.queue = this.queue.filter(e => e !== entry)
        r(result)
      }
      entry.resolve = resolve
      entry.finish = finish
      entry.timer = this.setTimer(() => finish('timeout'), this.maxWaitMs)
      if (signal !== undefined) {
        const onAbort = () => finish('aborted')
        signal.addEventListener('abort', onAbort, { once: true })
        entry.cleanup = () => signal.removeEventListener('abort', onAbort)
      }
      this.queue.push(entry)
      onWait?.(this.queue.length)
    })
  }

  /** A screen call by the owner finished or started: the idle clock restarts. */
  touch(owner) {
    if (this.holder === owner) this.arm()
  }

  /** [owner]'s turn ended: it lets go of the screen and drops any wait of its own. */
  release(owner) {
    for (const e of this.queue.filter(e => e.owner === owner)) e.finish('aborted')
    if (this.holder !== owner) return
    this.clearTimer(this.idle)
    this.idle = undefined
    this.holder = undefined
    this.handOver()
  }

  take(owner) {
    this.holder = owner
    this.arm()
  }

  arm() {
    this.clearTimer(this.idle)
    const owner = this.holder
    this.idle = this.setTimer(() => { if (this.holder === owner) this.release(owner) }, this.idleMs)
  }

  handOver() {
    const next = this.queue[0]
    if (next === undefined) return
    this.take(next.owner)
    // Waits of the same owner behind it are satisfied too.
    for (const e of this.queue.filter(e => e.owner === next.owner)) e.finish('ok')
  }
}
