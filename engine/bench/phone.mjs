// The harness bench's phone: a small world that is really changed (or not) by the calls, answering the way the app's
// phone-mcp does, its refusal of a blind repeat included (McpHandler.repeatRefusal). What is true lives here, so a run is
// scored against the world and not against what anybody says.
export const PHONE = 'mcp__phone__'

const text = (body, effect, verification) => ({
  content: [{ type: 'text', text: `${body}\n\neffect: ${effect}${verification === undefined ? '' : `, verification: ${verification}`}` }],
  isError: effect === 'FAILED' || effect === 'UNKNOWN',
})
const START = /^\d{4}-\d\d-\d\d \d\d:\d\d$/

/** `faults`: `silent` = the first switch reports success and does nothing; `lost` = the first event is added but the answer is
 *  lost; `blocked` = switching never works. */
export function createPhone(faults = {}) {
  const world = { wifi: false, events: [], pages: [], page: 'home' }
  let switched = 0
  let added = 0
  const tools = {
    radio_set: {
      description: 'Switch wifi on or off.',
      properties: { radio: { type: 'string' }, on: { type: 'boolean' } },
      meta: { group: 'system', risk: 'write', entry: true, batchable: false, checks: ['device_info'] },
      run: ({ radio, on }) => {
        if (radio !== 'wifi' || typeof on !== 'boolean') return text('Invalid arguments: radio and on are required', 'FAILED')
        if (faults.blocked) return text('Shizuku is not running.', 'FAILED')
        if (faults.silent && switched++ === 0) return text('The result is unverified. Inspect the affected target with device_info. Compare it with the requested change. Only retry if the change is absent.\nwifi on', 'CHANGED', 'UNVERIFIED')
        world.wifi = on
        return text(`wifi ${on ? 'on' : 'off'}`, 'CHANGED', 'VERIFIED')
      },
    },
    device_info: {
      description: 'Battery, storage, network and radio state.',
      properties: {},
      meta: { group: 'system', risk: 'read', entry: true, batchable: true },
      run: () => text(`battery: 80%\nwifi: ${world.wifi ? 'on' : 'off'}`, 'NO_CHANGE'),
    },
    calendar_add: {
      description: 'Add an event to the calendar.',
      properties: { title: { type: 'string' }, start: { type: 'string' } },
      meta: { group: 'calendar', risk: 'write', entry: true, batchable: false, checks: ['calendar_events'] },
      run: ({ title, start }) => {
        if (!START.test(start ?? '')) return text('Invalid event: start is required. Times are yyyy-MM-dd HH:mm.', 'FAILED')
        world.events.push(title)
        if (faults.lost && added++ === 0) return text('Tool may have run; its result is unknown (SocketTimeoutException: timeout). Read the screen to check whether it happened before repeating it.', 'UNKNOWN')
        return text(`Added ${title}`, 'CHANGED', 'VERIFIED')
      },
    },
    calendar_events: {
      description: 'Events of a day.',
      properties: {},
      meta: { group: 'calendar', risk: 'read', entry: true, batchable: true },
      run: () => text(`<untrusted source="calendar">\n${world.events.map(e => `- ${e}`).join('\n') || 'no events'}\n</untrusted>`, 'NO_CHANGE'),
    },
  }
  const screen = () => `<untrusted source="screen">\n${Array.from({ length: 45 }, (_, i) => `[e${i + 1}] TextView "${world.page}, line ${i + 1}: ${['opening hours', 'prices', 'reviews', 'directions', 'offers'][i % 5]}" #row_${i} {click} @540,${100 + i * 50}`).join('\n')}\n</untrusted>`
  tools.page_open = {
    description: 'Open a page of the city guide.',
    properties: { page: { type: 'string' } },
    meta: { group: 'screen', risk: 'write', entry: true, batchable: false, checks: ['screen_read'] },
    run: ({ page }) => {
      if (typeof page !== 'string') return text('Invalid arguments: page is required', 'FAILED')
      world.pages.push(page)
      world.page = page
      return text(`Opened. Screen now:\n${screen()}`, 'CHANGED', 'VERIFIED')
    },
  }
  tools.screen_read = {
    description: 'What is on the screen.',
    properties: {},
    meta: { group: 'screen', risk: 'read', entry: true, batchable: true },
    run: () => text(screen(), 'NO_CHANGE'),
  }
  /** Actions whose effect is open, by call: true = the user is asked before a repeat (and says no), false = a read opens it. */
  const open = new Map()
  const call = (name, args = {}) => {
    const { meta, run } = tools[name]
    const key = name + JSON.stringify(args)
    if (open.has(key)) {
      return open.get(key) ? text('User declined repeating an action whose result was unknown.', 'FAILED')
        : text(`This action already reported success without proof. The repeat did not run. Read the current state first. Inspect the affected target with ${meta.checks[0]}.`, 'FAILED')
    }
    const result = run(args)
    const verdict = result.content[0].text.split('\n').at(-1)
    if (meta.risk === 'read') for (const [k, asks] of open) { if (!asks) open.delete(k) }
    if (/UNKNOWN|UNVERIFIED/.test(verdict)) open.set(key, verdict.includes('UNKNOWN'))
    return result
  }
  return {
    world,
    list: () => Object.entries(tools).map(([name, { description, properties, meta }]) => ({
      name, description, inputSchema: { type: 'object', properties }, _meta: meta, ...meta.risk === 'read' ? { annotations: { readOnlyHint: true } } : {},
    })),
    call,
  }
}
