// Copied from jackwener/DSH-Android js/packages/plugin-mode/deferred.js @ 283a6eafeba171f744951c0d4f3182e47f8f197f (Apache-2.0).
// Deferred tools (issue #36): load tool definitions on demand.
//
// Every tool definition is input on every request, and the phone offers ~70 device tools: a bare
// "Hi" in 默认 cost ~19k input tokens, ~90 % of them tool schemas. Like Claude Code's ToolSearch or
// OpenAI's tool search, only a small core is loaded up front; the rest (device tools, third-party
// plugin / MCP tools, rarely used built-ins) is listed in a compact catalog section (one line per
// group) and the `load_tools` tool activates definitions for the rest of the conversation.
//
// Prompt caching: the catalog lists every deferred tool whether loaded or not and the guidance
// sections of deferrable tools are always dropped, so loading changes neither the system prompt
// nor the tools that were already offered. Loading only ADDS tools; dsh logs the addition and, on
// routes with mid-conversation tool changes (official DeepSeek, `toolUpdate: addition-only`),
// sends the new definitions after the cached prefix as a `tool_addition`. Other routes resend the
// tool list once per load. Tools are never unloaded within a conversation.
//
// What a conversation has loaded is per root session (subagents share it) and survives a resume:
// it is the deferrable tools the logged request header already offered, plus the
// `plugin:android-mode/tools-loaded` records the loader writes (ignorable, never model-visible).

export const LOADER = 'load_tools'
export const LOADED_RECORD = 'plugin:android-mode/tools-loaded'
/** After the mode section (150). */
export const CATALOG_ORDER = 160
export const CATALOG_SECTION = 'android:deferred-tools'

/** Built-in groups that are deferred; everything else built in stays loaded (unknown future tools too). */
const BUILTIN_GROUPS = Object.freeze({
  jobs: {
    summary: 'background jobs of bash run_in_background; you are notified when one finishes, do not poll',
    test: n => n.startsWith('job_'),
  },
  subagents: {
    summary: 'delegate work to subagents; start independent ones together in one message; subagent_stop stops a looping one',
    test: n => ['subagent', 'subagent_fork', 'list_subagent_models', 'send_message', 'interrupt_agent', 'subagent_stop', 'list_agents', 'wait_agent'].includes(n) || n.startsWith('team_task_'),
  },
  session: {
    summary: 'working directory, plan mode',
    test: n => n === 'working_directory' || n === 'exit_plan_mode',
  },
})

/** Device tool groups (app ToolGroup ids) → catalog summary. */
const DEVICE_SUMMARY = Object.freeze({
  files: 'shared storage /sdcard: list, read, write, move, delete, restore',
  apps: 'list, launch, links, intents, sharing, per-app guides and notes, screen time',
  screen: 'operate apps on screen; needs the phone unlocked',
  system: 'settings, toggles, volume, alarms, location, adb_shell, termux_run, undo',
  notifications: 'read, open, reply, dismiss',
  comms: 'contacts, SMS, call log, calendar',
  media: 'playback control',
  clipboard: 'read, write',
  browser: 'in-app web browser',
  rules: 'scheduled and triggered automations',
  health: 'readings, medicines, lab drafts, notes, goals',
  sports: 'games, live scores, tables, the favourite team; switched-on sports only',
})
const DEVICE_ORDER = Object.keys(DEVICE_SUMMARY)

/** Bare-name prefixes of each device group: the fallback when no descriptor/_meta group is
 *  available and the phone tools sit in the extensions catalog group (2026-12-13 audit). */
const DEVICE_GROUP_PREFIXES = Object.freeze({
  files: ['file', 'files', 'gallery', 'document', 'image', 'doc', 'media', 'archive', 'diff', 'video', 'data'],
  apps: ['app', 'apps'],
  screen: ['screen'],
  system: ['system', 'device', 'volume', 'wifi', 'bluetooth', 'location', 'alarm', 'flashlight', 'brightness', 'radio', 'dnd', 'permission', 'doctor', 'adb', 'termux', 'shell'],
  notifications: ['notif', 'notification'],
  comms: ['sms', 'call', 'contact', 'contacts', 'calendar'],
  media: ['media'],
  clipboard: ['clipboard'],
  browser: ['browser'],
  rules: ['rule', 'task'],
  health: ['health'],
  sports: ['sports'],
})

/** A device group id, an mcp__phone__ name, or a name in the app's tool families. */
const PHONE_FAMILY = /^(screen|app|apps|notif|notification|sms|call|calendar|contact|contacts|file|files|media|clipboard|browser|rule|task|system|volume|wifi|bluetooth|location|alarm|futures|price|portfolio|deposit|budget|otp|gallery|document|device|permission|doctor|flashlight|brightness|radio|dnd|log|tool|adb|termux|memory|skill|experience|nav|health|sports)(_|$)/
export function looksLikePhoneTool(name) {
  const n = String(name).replace(/^group:/, '')
  return n === 'phone' || Object.hasOwn(DEVICE_SUMMARY, n) || n.startsWith('mcp__phone__') || PHONE_FAMILY.test(n)
}

/** Fewer deferrable tools than this are simply loaded: the catalog and loader would cost more. */
export const MIN_DEFERRED = 3

const EXTENSIONS_GROUP = 'extensions'
const MCP_PREFIX = 'mcp__'
const EXTENSION_HINT_MAX = 80

/**
 * The catalog group of a deferrable tool, or undefined for a tool that is always loaded.
 * [descriptorOf] returns a device tool's descriptor; [isExtension] says whether a tool belongs to
 * a third-party plugin.
 */
export function deferredGroup(toolName, descriptorOf = () => undefined, isExtension = () => false) {
  if (toolName === LOADER) return undefined
  const device = descriptorOf(toolName)
  // ADR-0050: an entry tool is the one a group starts with, so it is always loaded.
  if (device?.entry === true) return undefined
  if (device !== undefined) return typeof device.group === 'string' && device.group !== '' ? device.group : 'system'
  for (const [id, g] of Object.entries(BUILTIN_GROUPS)) if (g.test(toolName)) return id
  if (toolName.startsWith(MCP_PREFIX) || isExtension(toolName)) return EXTENSIONS_GROUP
  return undefined
}

/** Whether [toolName] is a deferred built-in (its dsh guidance section is dropped: see the header). */
export const isDeferredBuiltin = toolName => Object.values(BUILTIN_GROUPS).some(g => g.test(toolName))

/** The first sentence of a tool description, bounded: the catalog hint for third-party tools. */
export function shortHint(description) {
  const text = String(description ?? '').replace(/\s+/g, ' ').trim()
  const first = /^(.+?[.!?。])(\s|$)/.exec(text)?.[1] ?? text
  return first.length <= EXTENSION_HINT_MAX ? first : `${first.slice(0, EXTENSION_HINT_MAX - 1)}…`
}

const groupRank = id => {
  const device = DEVICE_ORDER.indexOf(id)
  if (device >= 0) return device
  if (id === EXTENSIONS_GROUP) return 200
  if (Object.hasOwn(BUILTIN_GROUPS, id)) return 100 + Object.keys(BUILTIN_GROUPS).indexOf(id)
  return 150
}

/**
 * Groups the deferrable tools: `[{ id, tools: [name…] }]` in a stable order (device groups first in
 * app order, then built-in groups, then extensions; tools by name). Empty below [MIN_DEFERRED].
 */
export function catalogGroups(names, descriptorOf = () => undefined, isExtension = () => false) {
  const groups = new Map()
  for (const n of names) {
    const id = deferredGroup(n, descriptorOf, isExtension)
    if (id === undefined) continue
    if (!groups.has(id)) groups.set(id, [])
    groups.get(id).push(n)
  }
  if ([...groups.values()].reduce((n, tools) => n + tools.length, 0) < MIN_DEFERRED) return []
  return [...groups].map(([id, tools]) => ({ id, tools: tools.sort() }))
    .sort((a, b) => groupRank(a.id) - groupRank(b.id) || a.id.localeCompare(b.id))
}

/**
 * The catalog section: one line per group. [describe] returns a tool's description (extension
 * tools get a short hint each, since their names say little). Empty when nothing is deferred.
 */
export function catalogSection(groups, describe = () => undefined) {
  if (groups.length === 0) return ''
  const lines = groups.map(({ id, tools }) => {
    const summary = DEVICE_SUMMARY[id] ?? BUILTIN_GROUPS[id]?.summary
    if (id === EXTENSIONS_GROUP) return `- ${id} (third-party plugins and MCP servers): ${tools.map(n => { const h = shortHint(describe(n)); return h ? `${n} (${h})` : n }).join('; ')}`
    return `- ${id}${summary ? ` (${summary})` : ''}: ${tools.join(', ')}`
  })
  return [
    '# Tools loaded on demand',
    `These tools exist but their definitions are not loaded yet. Before calling one, call ${LOADER} with the tool names or group names you need ` +
      '(several at once is fine); they then stay available for the rest of the conversation. Tools named elsewhere in these instructions may be in this list.',
    ...lines,
  ].join('\n')
}

/** The loader's model-facing definition (stable text: it is part of every request). */
export function loaderDefinition(execute) {
  return {
    name: LOADER,
    description: 'Load the definitions of tools listed under "Tools loaded on demand" so you can call them from your next step on. ' +
      'Pass tool names and/or group names; already loaded or unknown names are reported back.',
    parameters: {
      type: 'object',
      properties: {
        names: { type: 'array', items: { type: 'string' }, description: 'Tool names (e.g. "screen_tap") or group names (e.g. "screen").' },
      },
      required: ['names'],
      additionalProperties: false,
    },
    isConcurrencySafe: () => true,
    output: {
      schema: {},
      render: (_args, value) => Array.isArray(value?.content) ? value.content : [{ type: 'text', text: String(value ?? '') }],
    },
    execute,
  }
}

/**
 * Resolves a load request against the catalog [groups] and what is [loaded]. [descriptorOf]
 * (a tool's descriptor/_meta, with its group) resolves a device group name against phone tools
 * catalogued under extensions. Returns the names to add plus the model-facing reply.
 */
/** The app's tools as the engine names them on the phone (no androidBridge there: they come from the "phone" MCP server). */
const PHONE_PREFIX = 'mcp__phone__'
/** Loading the whole phone group at once is only reasonable for a small catalog; beyond this the reply hints the exact names instead. */
const PHONE_LOAD_ALL_MAX = 12

/**
 * A device group name ("files") → its deferred mcp__phone__ tools by descriptor/_meta group,
 * else by the DEVICE_GROUP_PREFIXES fallback; undefined when [name] is no device group or
 * matches nothing. On the phone the app tools sit in the extensions catalog group, so a group
 * lookup can never rely on the catalog group id alone.
 */
function deviceGroupTargets(name, deferred, descriptorOf) {
  const group = name.replace(/^group:/, '')
  if (!Object.hasOwn(DEVICE_SUMMARY, group)) return undefined
  const descriptorGroup = tool => { try { return descriptorOf(tool)?.group } catch { return undefined } }
  const byDescriptor = [...deferred].filter(t => t.startsWith(PHONE_PREFIX) && descriptorGroup(t) === group)
  if (byDescriptor.length > 0) return byDescriptor
  const prefixes = DEVICE_GROUP_PREFIXES[group] ?? [group]
  const byPrefix = [...deferred].filter(t => {
    const bare = t.startsWith(PHONE_PREFIX) ? t.slice(PHONE_PREFIX.length) : t
    return prefixes.some(p => bare === p || bare.startsWith(`${p}_`))
  })
  return byPrefix.length > 0 ? byPrefix : undefined
}

/** A bare phone tool name ("screen_tap") or family ("file") → its deferred mcp__phone__ tools, or undefined. */
function phoneFamilyTargets(name, deferred) {
  const bare = name.replace(/^group:/, '').replace(/^mcp__phone__/, '')
  if (deferred.has(PHONE_PREFIX + bare)) return [PHONE_PREFIX + bare]
  const family = [...deferred].filter(t => t.startsWith(`${PHONE_PREFIX}${bare}_`))
  return family.length > 0 ? family : undefined
}

/** [name]'s bare tool suffix: "doc_create" → "doc_create", "mcp__phone__doc_create" → "doc_create". */
function bareSuffix(name) {
  const stripped = name.replace(/^group:/, '')
  return stripped.startsWith(MCP_PREFIX) ? stripped.slice(stripped.lastIndexOf('__') + 2) : stripped
}

/**
 * A bare name ("doc_create", "ask") → the deferred mcp__* tool with that bare suffix:
 * { targets } when exactly one matches, { ambiguous } (every full name) when several do,
 * undefined when none does (device report 2026-12-13: the short name was not resolved).
 */
function bareNameTargets(name, deferred) {
  const suffix = bareSuffix(name)
  if (suffix === '') return undefined
  const matches = [...deferred].filter(t => t.startsWith(MCP_PREFIX) && t.slice(t.lastIndexOf('__') + 2) === suffix)
  if (matches.length === 0) return undefined
  return matches.length === 1 ? { targets: matches } : { ambiguous: matches }
}

/**
 * "phone" (mcp__phone, group:phone) → every deferred phone tool when the catalog is small
 * enough to load at once, else { ambiguous } so the reply hints the exact names instead of
 * loading dozens of definitions.
 */
function phoneGroupTargets(name, deferred) {
  const stripped = name.replace(/^group:/, '')
  if (stripped !== 'phone' && stripped !== `${MCP_PREFIX}phone`) return undefined
  const tools = [...deferred].filter(t => t.startsWith(PHONE_PREFIX)).sort()
  if (tools.length === 0) return undefined
  return tools.length <= PHONE_LOAD_ALL_MAX ? { targets: tools } : { ambiguous: tools }
}

/**
 * An MCP server name ("claude" or "mcp__claude") → its deferred mcp__<server>__ tools, or undefined. The phone server
 * is left out here: "phone" goes through phoneGroupTargets (all when few, exact-name hint when many).
 */
function serverTargets(name, deferred) {
  const server = name.replace(/^mcp__/, '').replace(/__$/, '')
  if (server === '' || server === 'phone' || server.includes('__')) return undefined
  const tools = [...deferred].filter(t => t.startsWith(`${MCP_PREFIX}${server}__`))
  return tools.length > 0 ? tools : undefined
}

export function resolveLoad(requested, groups, loaded, isOffered = () => false, descriptorOf = () => undefined) {
  const byGroup = new Map(groups.map(g => [g.id, g.tools]))
  const deferred = new Set(groups.flatMap(g => g.tools))
  const add = new Set()
  const already = new Set()
  const unknown = []
  const hints = []
  for (const raw of Array.isArray(requested) ? requested : []) {
    if (typeof raw !== 'string') continue
    const name = raw.trim()
    if (name === '') continue
    let targets = deferred.has(name) ? [name] : byGroup.get(name) ?? byGroup.get(name.replace(/^group:/, '')) ?? deviceGroupTargets(name, deferred, descriptorOf)
    let ambiguous
    if (targets === undefined) {
      const grouped = phoneGroupTargets(name, deferred) ?? bareNameTargets(name, deferred)
      if (grouped?.ambiguous !== undefined) ambiguous = grouped.ambiguous
      else targets = grouped?.targets ?? phoneFamilyTargets(name, deferred) ?? serverTargets(name, deferred)
    }
    if (targets === undefined && ambiguous === undefined && loaded.has(PHONE_PREFIX + name)) { already.add(PHONE_PREFIX + name); continue }
    if (ambiguous !== undefined) { hints.push({ name, matches: ambiguous }); continue }
    if (targets === undefined) {
      if (isOffered(name)) already.add(name)
      else if (isOffered(PHONE_PREFIX + name)) already.add(PHONE_PREFIX + name)
      else unknown.push(name)
      continue
    }
    for (const t of targets) (loaded.has(t) ? already : add).add(t)
  }
  // No device group at all: the app's phone tools are not connected (Orion report 2026-12-05 C3). A phone-looking
  // name is then reported as that, not as a wrong name.
  const phoneUp = groups.some(g => !Object.hasOwn(BUILTIN_GROUPS, g.id) && g.id !== EXTENSIONS_GROUP) ||
    [...deferred, ...loaded].some(t => String(t).startsWith(PHONE_PREFIX))
  const phoneMissing = phoneUp ? [] : unknown.filter(looksLikePhoneTool)
  const notAvailable = unknown.filter(n => !phoneMissing.includes(n))
  const parts = []
  if (add.size > 0) parts.push(`Loaded: ${[...add].sort().join(', ')}. You can call them from your next step on.`)
  if (already.size > 0) parts.push(`Already available: ${[...already].sort().join(', ')}.`)
  for (const { name, matches } of hints) {
    parts.push(`"${name}" matches several tools; pass an exact name instead: ${[...matches].sort().join(', ')}.`)
  }
  if (phoneMissing.length > 0) {
    parts.push(`tools_unavailable: phone. The app's phone tools are not connected right now, so ${phoneMissing.join(', ')} cannot be loaded. ` +
      'Do not keep retrying: tell the user the phone tools are disconnected (reopening the conversation or the app reconnects them) and go on with what works.')
  }
  if (notAvailable.length > 0) parts.push(`Not available in this conversation: ${notAvailable.join(', ')}.`)
  if (parts.length === 0) parts.push('No tool names given.')
  return { add: [...add].sort(), text: parts.join(' ') }
}

/** Deferrable tool names a session's log shows as loaded: offered by a request header, or recorded by the loader. */
export function loadedInLog(session) {
  const names = new Set()
  try {
    for (const t of session.requestHeader?.()?.tools ?? []) if (typeof t?.name === 'string') names.add(t.name)
  } catch {}
  try {
    for (let seq = Number(session.seq) - 1; seq >= 0; seq -= 1) {
      const event = session.eventAt(seq)
      if (event?.type === LOADED_RECORD && event.ignorable === true && Array.isArray(event.data?.names)) {
        for (const n of event.data.names) if (typeof n === 'string') names.add(n)
      }
    }
  } catch {}
  return names
}
