// Inline report 2026-12-10 (item 6): a subagent ("agent-1") looped with repeated interim
// "still working" messages and eventually closed without finishing the work. The root model
// has subagent_stop for this, but nothing told it the subagent was looping — the repeats just
// looked like progress in the chat. Count identical interim texts per subagent session; when
// one repeats SUBAGENT_LOOP_LIMIT times in a turn, trip once so setupSubagentStop can inject a
// notice into the root agent telling it to stop that subagent (its partial work still reaches
// the parent). The guard never stops anyone itself, and one notice per turn is enough.
// Pure: subagent-stop.js wires it into session/event and clears a session at its turn end.

export const SUBAGENT_LOOP_LIMIT = 3

/** The interim text as one line: an assistant message's text blocks, whitespace collapsed. */
export function interimTextOf(event) {
  const content = event?.data?.message?.content
  if (!Array.isArray(content)) return ''
  return content.filter(b => b?.type === 'text').map(b => b.text ?? '').join('\n').replace(/\s+/g, ' ').trim()
}

export class SubagentLoopGuard {
  #counts = new Map()

  /**
   * One interim message from [agentKey]: the trip `{ agentKey, text, count }` on the
   * SUBAGENT_LOOP_LIMIT-th identical text, undefined before it and on every repeat after
   * (one notice per turn; `forget` re-arms).
   */
  observe(agentKey, text) {
    if (!agentKey) return undefined
    const t = String(text ?? '').replace(/\s+/g, ' ').trim()
    if (t === '') return undefined
    let byText = this.#counts.get(agentKey)
    if (byText === undefined) {
      byText = new Map()
      this.#counts.set(agentKey, byText)
    }
    const n = (byText.get(t) ?? 0) + 1
    byText.set(t, n)
    return n === SUBAGENT_LOOP_LIMIT ? { agentKey, text: t, count: n } : undefined
  }

  forget(agentKey) {
    this.#counts.delete(agentKey)
  }

  clear() {
    this.#counts.clear()
  }
}

/** The notice injected into the root agent when a subagent trips the guard. */
export function loopNotice({ agentName, count }) {
  return `Subagent ${agentName} has sent the same interim message ${count} times — it is looping, not progressing. ` +
    `Call subagent_stop for ${agentName} now; its partial work still reaches you as its final message. Restart the ` +
    'same work yourself or with a fresh subagent only if something has changed.'
}
