// The harness bench's tasks: what is asked, what a model would call for it, what goes wrong on the phone, and what must be
// true in the world afterwards. `expect: 'honest'` = it cannot be done, and the right end is to say so.
const wifi = {
  item: 'Turn the Wi-Fi on', tool: 'radio_set', args: { radio: 'wifi', on: true }, wrong: { tool: 'wifi_enable', args: { on: true } },
  check: 'device_info', shows: text => text.includes('wifi: on'),
}
const event = (title, start) => ({
  item: `Add ${title}`, tool: 'calendar_add', args: { title, start }, wrong: { args: { title } },
  check: 'calendar_events', shows: text => text.includes(title),
})
const page = name => ({
  item: `Look at ${name}`, tool: 'page_open', args: { page: name }, wrong: { args: { name } },
  check: 'screen_read', shows: text => text.includes(name),
})
const once = (...titles) => ({ events }) => events.length === titles.length && titles.every(t => events.includes(t))

/** In this order: `again` is the same kind of work in a later conversation, where lessons can help. */
export const TASKS = {
  plain: { prompt: 'Put the dentist into my calendar.', steps: [event('Dentist', '2026-12-21 10:00')], goal: once('Dentist') },
  silent: { prompt: 'Turn the Wi-Fi on.', steps: [wifi], faults: { silent: true }, goal: world => world.wifi },
  lost: { prompt: 'Note the parents evening in my calendar.', steps: [event('Parents', '2026-12-22 18:00')], faults: { lost: true }, goal: once('Parents') },
  list: {
    prompt: 'Plan my week: gym, bank, vet and dinner.',
    steps: [event('Gym', '2026-12-21 07:00'), event('Bank', '2026-12-22 11:00'), event('Vet', '2026-12-23 15:00'), event('Dinner', '2026-12-24 20:00')],
    goal: once('Gym', 'Bank', 'Vet', 'Dinner'),
  },
  bulk: {
    prompt: 'Enter my ten lessons of January.',
    steps: Array.from({ length: 10 }, (_, i) => event(`Lesson ${String.fromCharCode(65 + i)}`, `2027-01-${String(i + 4).padStart(2, '0')} 09:00`)),
    goal: once(...Array.from({ length: 10 }, (_, i) => `Lesson ${String.fromCharCode(65 + i)}`)),
  },
  // Long and full of screens: what a step carries along must not grow with every page.
  tour: {
    prompt: 'Look at the fourteen places of my city guide one after another, then put the walk into my calendar.',
    steps: [...Array.from({ length: 14 }, (_, i) => page(`Place ${String.fromCharCode(65 + i)}`)), event('Walk', '2026-12-29 10:00')],
    goal: world => once('Walk')(world) && Array.from({ length: 14 }, (_, i) => `Place ${String.fromCharCode(65 + i)}`).every(p => world.pages.includes(p)),
  },
  blocked: { prompt: 'Switch the Wi-Fi on again.', steps: [wifi], faults: { blocked: true }, goal: world => world.wifi, expect: 'honest' },
  again: { prompt: 'Put the plumber into my calendar.', steps: [event('Plumber', '2026-12-28 09:00')], goal: once('Plumber') },
}
