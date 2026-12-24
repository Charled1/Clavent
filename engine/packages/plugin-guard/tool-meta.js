// ADR-0050: each phone tool's metadata ({ group, risk, entry, batchable, verb }) arrives in tools/list `_meta`, kept on the
// tool definition as `meta` (patch 26). On the phone there is no androidBridge descriptor, so this is the only place the
// screen lease and the catalog can learn a tool's group.

export const PHONE_PREFIX = 'mcp__phone__'

/**
 * A descriptor lookup: the bridge's descriptor when there is one, else the phone tool's meta. [bridge] returns the
 * androidBridge (or undefined). Accepts a full mcp__phone__ name or the bare tool name; other MCP servers never count.
 */
export function metaDescriptor(ctx, bridge) {
  const metaOf = name => {
    try {
      const meta = ctx.tools?.get?.(name)?.meta
      return meta !== null && typeof meta === 'object' ? meta : undefined
    } catch { return undefined }
  }
  return toolName => {
    if (typeof toolName !== 'string') return undefined
    try {
      const d = bridge()?.descriptorOf?.(toolName)
      if (d !== undefined) return d
    } catch {}
    if (toolName.startsWith(PHONE_PREFIX)) return metaOf(toolName)
    if (toolName.startsWith('mcp__')) return undefined
    return metaOf(PHONE_PREFIX + toolName)
  }
}

/**
 * Runs calls that are not batchable one after another per root session (ADR-0050: one screen, ordered writes);
 * batchable calls start at once. A failed call never blocks the next.
 */
export class SerialQueue {
  #tails = new Map()

  run(root, batchable, fn) {
    if (batchable || root === undefined) return fn()
    const prev = this.#tails.get(root) ?? Promise.resolve()
    const result = prev.then(fn, fn)
    const tail = result.then(() => {}, () => {})
    this.#tails.set(root, tail)
    tail.then(() => { if (this.#tails.get(root) === tail) this.#tails.delete(root) })
    return result
  }
}
