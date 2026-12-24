// Stitch 42: subagent templates (row `android-subagent-templates`, written into the app layer at
// every engine start from the user's template store). The parent model picks a template with the
// subagent tool's `agent_preset` (dsh-tool-subagent's allowedAgentPresets, the same ids); dsh then
// records it as the child's `agentPreset` session header. Per templated child this plugin:
//  - adds the template's instructions as a system-prompt section (after the mode section),
//  - restricts the child's tools to the template's allow-list (`ctx.tools.restrict` deny list,
//    re-derived on tools/change) and refuses a denied call through a `tools.guard` backstop,
//  - drops the guidance sections (`tool:<name>`) of denied tools at prompt assembly.
// A child without a preset (or with the registry default) is untouched, and an empty allow-list
// means unrestricted. `send_message`/`load_tools` always pass: a child must be able to answer its
// parent and load the tools its template allows. Tool identity matches the exact engine name or,
// for phone tools, the bare id (`budget_status` allows `mcp__phone__budget_status`).
// Stitch 33: the restriction is the intersection of the whole ancestor chain — a subagent can
// never get a tool its parent's template denies, whatever preset it was started with (and a
// preset-less child of a templated parent is restricted by the parent alone).
export const name = 'android-subagent-templates'
export const inject = ['tools']

export const MAX_TEMPLATES = 64
export const MAX_NAME = 60
export const MAX_DESCRIPTION = 240
export const MAX_INSTRUCTIONS = 8000
export const MAX_TOOLS = 64
/** After android-mode (150) and its deferred catalog (160). */
export const SECTION_ORDER = 170
export const SECTION_NAME = 'android:subagent-template'
export const BASELINE_TOOLS = Object.freeze(['send_message', 'load_tools'])

const ID = /^[a-z][a-z0-9_-]{0,39}$/
const TOOL_NAME = /^[A-Za-z][A-Za-z0-9_-]*$/
const CONTROL = /[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f]/

const text = (value, max, keepNewlines = false) => {
  if (typeof value !== 'string') return ''
  const cleaned = keepNewlines ? value.replace(CONTROL, '') : value.replace(/[\u0000-\u001f\u007f]/g, ' ')
  return cleaned.trim().slice(0, max)
}

/** Validated templates from the row config; bad entries are dropped, never fatal. */
export function normalizeTemplates(raw) {
  if (!Array.isArray(raw)) return []
  const seen = new Set()
  const out = []
  for (const t of raw) {
    if (out.length >= MAX_TEMPLATES || typeof t !== 'object' || t === null) continue
    const id = typeof t.id === 'string' ? t.id : ''
    const label = text(t.name, MAX_NAME)
    const instructions = text(t.instructions, MAX_INSTRUCTIONS, true)
    if (!ID.test(id) || seen.has(id) || label === '' || instructions === '') continue
    seen.add(id)
    const tools = []
    if (Array.isArray(t.allowedTools)) {
      for (const tool of t.allowedTools) {
        if (tools.length >= MAX_TOOLS) break
        if (typeof tool !== 'string' || tool.length > 80 || !TOOL_NAME.test(tool) || tools.includes(tool)) continue
        tools.push(tool)
      }
    }
    out.push(Object.freeze({
      id, name: label,
      description: text(t.description, MAX_DESCRIPTION),
      instructions, allowedTools: Object.freeze(tools),
    }))
  }
  return out
}

/** Whether [template] leaves [toolName] available; the baseline always passes. */
export function isAllowed(toolName, template) {
  if (template === undefined || template.allowedTools.length === 0) return true
  if (BASELINE_TOOLS.includes(toolName)) return true
  if (template.allowedTools.includes(toolName)) return true
  return template.allowedTools.includes(String(toolName).replace(/^mcp__phone__/, ''))
}

/**
 * The templates governing [agent]: its own first, then each ancestor's, walking the parentSession
 * chain through [agents] (the live agent list). [templates] is the id → template map. A subagent
 * must never end up broader than the agent that started it, so the whole chain restricts it —
 * a preset-less child of a templated parent is restricted by the parent's template alone.
 */
export function templateChainOf(agent, agents, templates) {
  const chain = []
  const seen = new Set()
  let current = agent
  while (current !== undefined && !seen.has(String(current?.session?.id))) {
    seen.add(String(current?.session?.id))
    const preset = current?.session?.header?.agentPreset
    const template = typeof preset === 'string' ? templates.get(preset) : undefined
    if (template !== undefined) chain.push(template)
    const parentId = current?.session?.header?.parentSession
    if (parentId === undefined) break
    current = (agents ?? []).find(a => String(a?.session?.id) === String(parentId))
  }
  return chain
}

/** Whether every template in the chain leaves [toolName] available (an empty allow-list restricts nothing). */
export function isChainAllowed(chain, toolName) {
  return (chain ?? []).every(t => isAllowed(toolName, t))
}

/** The model-facing section for one template child. */
export function templateSection(template) {
  const parts = [`# Subagent template: ${template.name}`, template.instructions]
  if (template.allowedTools.length > 0) {
    parts.push(
      `Only these tools are available to you in this template: ${template.allowedTools.join(', ')}. ` +
      'Tools outside the list are refused without running; do not retry them. If the task needs one, ' +
      'say so in your reply so the delegating agent can handle it.',
    )
  }
  return parts.join('\n\n')
}

export function refusalText(toolName, template) {
  return `"${toolName}" is not available in the "${template.name}" subagent template, so the call was not run. ` +
    'Do not retry it or work around it with another tool; state the limitation in your reply so the delegating agent can handle it.'
}

function log(level, message) {
  process.stderr.write(`[android-subagent-templates] ${level} ${message}\n`)
}

export function apply(ctx, config = {}) {
  const templates = new Map(normalizeTemplates(config.templates).map(t => [t.id, t]))
  /** agent → { template, disposers } installed on its scope. */
  const installed = new WeakMap()

  const templateOf = agent => {
    const id = agent?.session?.header?.agentPreset
    return typeof id === 'string' ? templates.get(id) : undefined
  }
  const agents = () => { try { return ctx.get('agents')?.list?.() ?? [] } catch { return [] } }
  const restrictable = agent => [...ctx.tools.restrictableNames(agent)]

  const uninstall = agent => {
    const prev = installed.get(agent)
    if (prev === undefined) return
    installed.delete(agent)
    for (const dispose of prev.disposers.reverse()) { try { dispose() } catch {} }
  }

  const applyTo = agent => {
    if (agent?.ctx === undefined) return
    // The whole ancestor chain restricts the agent (never broader than its parent); only its own
    // template contributes the instructions section.
    const chain = templateChainOf(agent, agents(), templates)
    const own = templateOf(agent)
    const restricted = chain.some(t => t.allowedTools.length > 0)
    if (!restricted && own === undefined) { uninstall(agent); return }
    const deny = restricted ? restrictable(agent).filter(n => !isChainAllowed(chain, n)).sort() : []
    const key = JSON.stringify([own?.id ?? '', deny])
    if (installed.get(agent)?.key === key) return
    uninstall(agent)
    const disposers = []
    try {
      if (deny.length > 0) disposers.push(agent.ctx.tools.restrict({ deny }))
      if (own !== undefined) {
        disposers.push(agent.ctx.systemPrompt.section({
          name: SECTION_NAME, order: SECTION_ORDER, interpolate: false, text: templateSection(own),
        }))
      }
    } catch (error) {
      log('warn', `cannot apply template ${own?.id ?? chain[0]?.id} to ${agent.session?.id}: ${error?.message ?? error}`)
      return
    }
    installed.set(agent, { template: own ?? chain[0], key, disposers })
  }

  const applyAll = () => { for (const agent of agents()) applyTo(agent) }

  if (templates.size > 0) {
    ctx.on('agent/created', ({ agent }) => { applyTo(agent) })

    let pending = false
    ctx.on('tools/change', () => {
      if (pending) return
      pending = true
      setImmediate(() => { pending = false; applyAll() })
    })

    // Guidance for denied tools must not reach the prompt either (denied by the whole chain).
    ctx.on('system-prompt/assemble', async (_assembly, context, next) => {
      const assembly = await next()
      if (context?.agent === undefined || !Array.isArray(assembly?.sections)) return assembly
      const chain = templateChainOf(context.agent, agents(), templates)
      if (!chain.some(t => t.allowedTools.length > 0)) return assembly
      const sections = assembly.sections.filter(section => {
        const m = /^tool:([^:]+)/.exec(String(section?.name ?? ''))
        return m === null || isChainAllowed(chain, m[1])
      })
      return sections === assembly.sections ? assembly : { ...assembly, sections }
    })

    // Backstop: refuse a denied call even if a tool appeared after the last restriction.
    if (typeof ctx.tools.guard === 'function') {
      ctx.tools.guard(exec => {
        const chain = templateChainOf(exec.agent, agents(), templates)
        if (chain.length === 0 || isChainAllowed(chain, exec.name)) return undefined
        const denier = chain.find(t => !isAllowed(exec.name, t)) ?? chain[0]
        return refusalText(exec.name, denier)
      })
    }
  }
}
