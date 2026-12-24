// ADR-0109: the sandbox page and the two tools that come with the app, run as the real JavaScript they are.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'

const root = new URL('../../app/src/main/assets/own-tools/', import.meta.url)
const file = (name) => readFileSync(new URL(name, root), 'utf8')
const page = file('box.html')
const [head, script] = [/<script id="head"[^>]*>([\s\S]*?)<\/script>/, /<script>([\s\S]*?)<\/script>/].map((r) => r.exec(page)[1])

/** The page with a pretended window, port and worker; `phone` answers reads. Resolves to the end message and the writes. */
function box({ code, check, input, phone = {} }) {
  return new Promise((resolve) => {
    const writes = []
    let first
    const port = {
      postMessage(text) {
        const m = JSON.parse(text)
        if (m.ask === 'end') resolve({ ...m, writes })
        if (m.ask === 'write') writes.push({ tool: m.tool, args: m.args })
        if (m.ask === 'read') {
          const answer = phone[m.tool]?.(m.args)
          port.onmessage({ data: JSON.stringify(answer === undefined ? { id: m.id, why: 'closed' } : { id: m.id, text: answer }) })
        }
      },
    }
    class Worker {
      constructor(text) {
        this.self = { postMessage: (data) => queueMicrotask(() => this.onmessage({ data: structuredClone(data) })) }
        try {
          vm.runInNewContext(text, { self: this.self, structuredClone, Date: phone.Date ?? Date })
        } catch (e) {
          queueMicrotask(() => this.onerror({ message: e.message, preventDefault() {} }))
        }
      }
      postMessage(data) {
        queueMicrotask(() => this.self.onmessage?.({ data }))
      }
    }
    vm.runInNewContext(script, {
      document: { getElementById: () => ({ textContent: head }) },
      window: { addEventListener: (_, f) => (first = f), removeEventListener() {} },
      URL: { createObjectURL: (blob) => blob.text },
      Blob: class { constructor(parts) { this.text = parts.join('') } },
      Worker,
      JSON,
    })
    first({ ports: [port] })
    port.onmessage({ data: JSON.stringify({ job: { code, check, input } }) })
  })
}
const tool = (id) => ({ code: file(`${id}/run.js`), check: file(`${id}/check.js`) })
const plain = (x) => JSON.parse(JSON.stringify(x))
const YES = 'function check() { return true }'

test('the check can be asked about the result of another job', async () => {
  const { code, check } = { code: 'async function run() { return ({"sum":3}) }', check: 'function check(input, output) { return output.sum === input.a + input.b }' }
  assert.equal((await box({ code, check, input: { a: 1, b: 2 } })).ok, true)
  assert.equal((await box({ code, check, input: { a: 1, b: 1 } })).ok, false)
})

test('the page keeps the network and everything that is not a worker closed', () => {
  assert.match(page, /default-src 'none'/)
  assert.match(page, /connect-src 'none'/)
  assert.doesNotMatch(page, /unsafe-eval|https?:/)
})

test('a result comes out only when the check of the tool says true', async () => {
  const code = 'async function run(input, phone) { phone.write("budget_add", {amount: 1}); return {n: input.n} }'
  assert.deepEqual(plain(await box({ code, check: YES, input: { n: 2 } })), { ask: 'end', ok: true, output: { n: 2 }, writes: [{ tool: 'budget_add', args: { amount: 1 } }] })
  assert.equal((await box({ code, check: 'function check() { return "does not add up" }', input: {} })).why, 'does not add up')
  assert.equal((await box({ code, check: 'function check() { return 1 }', input: {} })).ok, false)
})

test('code that cannot be read, throws or returns nothing ends with a reason', async () => {
  assert.equal((await box({ code: 'async function run( {', check: YES, input: {} })).ok, false)
  assert.match((await box({ code: 'const walk = 1', check: YES, input: {} })).why, /run is not defined/)
  assert.equal((await box({ code: 'async function run() { throw new Error("no total") }', check: YES, input: {} })).why, 'no total')
  assert.match((await box({ code: 'async function run() {}', check: YES, input: {} })).why, /returned nothing/)
})

test('a read that did not happen is an error inside the code', async () => {
  const code = 'async function run(i, phone) { return {text: await phone.read("sms_read")} }'
  assert.equal((await box({ code, check: YES, input: {} })).why, 'closed')
  assert.equal((await box({ code, check: YES, input: {}, phone: { sms_read: () => 'hi' } })).output.text, 'hi')
})

const BILL = {
  total: 1260,
  items: [
    { name: 'Izgara', price: 900 },
    { name: 'Künefe', price: 180, for: ['Ece'] },
    { name: 'İçecek', price: 180 },
  ],
  people: ['Ali', 'Can', 'Ece'],
}

test('splitting a bill: own dishes, shared rest, and the share of the user noted', async () => {
  const r = await box({ ...tool('fis-bolen'), input: { ...BILL, me: 'Ali' } })
  assert.equal(r.ok, true, r.why)
  assert.deepEqual(plain(r.output.shares), [{ who: 'Ali', amount: 360 }, { who: 'Can', amount: 360 }, { who: 'Ece', amount: 540 }])
  assert.deepEqual(plain(r.writes), [{ tool: 'budget_add', args: { amount: 360, kind: 'değişken', category: 'Yemek', note: 'Fiş payı', source: 'receipt' } }])
})

test('splitting a bill writes nothing when nobody is named as the user', async () => {
  assert.deepEqual((await box({ ...tool('fis-bolen'), input: BILL })).writes, [])
})

test('a hundred random bills add up to the kuruş', async () => {
  let seed = 7
  const rnd = (n) => (seed = (seed * 16807) % 2147483647) % n
  for (let k = 0; k < 100; k++) {
    const people = ['A', 'B', 'C', 'D', 'E'].slice(0, 2 + rnd(4))
    const items = Array.from({ length: 1 + rnd(8) }, (_, i) => ({ name: 'x' + i, price: (1 + rnd(99999)) / 100, ...(rnd(2) ? { for: people.slice(rnd(people.length)) } : {}) }))
    if (rnd(3) === 0) items.push({ name: 'indirim', price: -0.07 })
    const total = items.reduce((s, i) => s + Math.round(i.price * 100), 0) / 100
    const r = await box({ ...tool('fis-bolen'), input: { total, items, people } })
    assert.equal(r.ok, true, r.why)
    assert.equal(r.output.shares.reduce((s, x) => s + Math.round(x.amount * 100), 0), Math.round(total * 100))
  }
})

test('a misread bill gives a reason instead of a number', async () => {
  const run = async (change) => (await box({ ...tool('fis-bolen'), input: { ...BILL, ...change } })).why
  assert.match(await run({ total: 1360 }), /add up to 1260\.00, the receipt says 1360\.00/)
  assert.match(await run({ people: ['Ali'] }), /two different names/)
  assert.match(await run({ me: 'Zeynep' }), /not among the people/)
  assert.match(await run({ people: ['Ali', 'Can'] }), /Ece is on "Künefe"/)
})

const at = (iso) => class extends Date { constructor(...a) { a.length ? super(...a) : super(iso) } }
const calendar = (days, now = '2026-12-20T08:00:00') => ({ Date: at(now), calendar_events: ({ from }) => days[from] ?? 'Bu aralıkta etkinlik yok.' })

test('free time stands between the events of a day', async () => {
  const days = { '2026-12-24': '- 24 Ara 10:00–11:30: Diş hekimi @ Kadıköy [event 7]\n- 24 Ara (tüm gün): Annemin günü [event 8]\n- 24 Ara 11:00–12:00: Arama: iş [event 9]' }
  const r = await box({ ...tool('bos-saatler'), input: { from: '2026-12-24', to: '2026-12-25', minutes: 60 }, phone: calendar(days) })
  assert.equal(r.ok, true, r.why)
  assert.deepEqual(plain(r.output.free), [
    { day: '2026-12-24', from: '09:00', to: '10:00', minutes: 60 },
    { day: '2026-12-24', from: '12:00', to: '18:00', minutes: 360 },
    { day: '2026-12-25', from: '09:00', to: '18:00', minutes: 540 },
  ])
  assert.deepEqual(plain(r.output.allDay), [{ day: '2026-12-24', title: 'Annemin günü' }])
})

test('an event through the night blocks both days, and the past is not offered', async () => {
  const trip = '- 24 Ara 16:00–10:00: Yol [event 3]'
  const days = { '2026-12-24': trip, '2026-12-25': trip }
  const r = await box({ ...tool('bos-saatler'), input: { from: '2026-12-24', to: '2026-12-25', minutes: 30 }, phone: calendar(days, '2026-12-24T14:10:00') })
  assert.deepEqual(plain(r.output.free).map((s) => `${s.day} ${s.from}-${s.to}`), ['2026-12-24 14:10-16:00', '2026-12-25 10:00-18:00'])
})

test('a calendar that answers in another form stops the tool', async () => {
  const r = await box({ ...tool('bos-saatler'), input: { from: '2026-12-24', to: '2026-12-24', minutes: 30 }, phone: calendar({ '2026-12-24': '- something new' }) })
  assert.match(r.why, /form this tool does not know/)
})
