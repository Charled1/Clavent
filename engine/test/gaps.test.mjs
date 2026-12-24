// The book of what the agent could not do (plugin-guard/gaps.js, ADR-0108). A job it had to give up used to be forgotten
// with the conversation, so nobody knew what was missing or how often it had been asked for.
//   node --test engine/test/gaps.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { gapOf, hit, miss, setupGaps } from '../packages/plugin-guard/gaps.js'
import { Book } from '../packages/plugin-guard/book.js'
import { topicOf } from '../packages/plugin-guard/lessons.js'
import { taskAbortDefinition } from '../packages/plugin-guard/task-abort.js'

const HOUR = 3_600_000
const DAY = 24 * HOUR
const NOW = Date.parse('2026-12-20T09:00:00Z')
const tmp = () => mkdtempSync(join(tmpdir(), 'gaps-'))

const TICKET = {
  work: 'E-postadaki bileti bulmak',
  needs: 'app',
  missing: 'E-posta hesabına salt okunur bağlantı',
  tried: [
    { way: 'Bildirimlerde aradım', stop: 'bildirim silinmiş' },
    { way: 'Gmail ekranında aradım', stop: 'ek açılamıyor' },
  ],
}
const ASK = 'Uçak biletimi bul ve takvime yaz'
const gap = (more = {}, turn = {}) => gapOf({ ...TICKET, ...more }, turn)
const missed = (gaps = [], now = NOW, ask = ASK, more = {}) => miss(gaps, gap(more), topicOf(ask), now)

// ── what is written ──────────────────────────────────────────────────────────
test('a gap keeps the kind of work, who can close it, what is missing and what was tried', () => {
  const [one, ...rest] = missed()
  assert.equal(rest.length, 0)
  assert.equal(one.name, TICKET.work)
  assert.equal(one.needs, 'app')
  assert.equal(one.missing, TICKET.missing)
  assert.deepEqual(one.tried, [{ how: 'Bildirimlerde aradım', stop: 'bildirim silinmiş' }, { how: 'Gmail ekranında aradım', stop: 'ek açılamıyor' }])
  assert.deepEqual([one.misses, one.hits, one.lastAt], [[NOW], [], NOW])
  assert.match(one.id, /^[0-9a-f]{12}$/)
})

test('the words of the request are not in the book', () => {
  const text = JSON.stringify(missed([], NOW, 'Kebapçıdaki hesabı Zeliha ile üçe böl'))
  assert.doesNotMatch(text, /Kebap|Zeliha|üçe/i)
})

test('addresses, numbers, paths and links are masked and long texts are cut', () => {
  const g = gap({ missing: 'ali.veli@posta.example 05321234567 https://gizli.example/a?b=1 /sdcard/Download/bilet.pdf okunamadı', tried: [{ way: 'yol '.repeat(60), stop: 'x '.repeat(100) }] })
  assert.doesNotMatch(g.missing, /ali\.veli|0532|\?b=1|Download/)
  assert.ok(g.tried[0].how.length <= 60 && g.tried[0].stop.length <= 100)
})

test('only four ways are kept, and a way without words is left out', () => {
  const tried = [{ way: '', stop: 'x' }, { stop: 'y' }, 7, ...Array.from({ length: 6 }, (_, i) => ({ way: `Yol ${i}`, stop: 'olmadı' }))]
  assert.equal(gap({ tried }).tried.length, 4)
  assert.deepEqual(gap({ tried: 'none' }).tried, [])
})

test('what the user has to give is one of a fixed list; anything else is "other"', () => {
  assert.equal(gap({ needs: 'user', grant: 'app_access' }).grant, 'app_access')
  assert.equal(gap({ needs: 'user', grant: 'open the bank' }).grant, 'other')
  assert.equal(gap({ needs: 'user' }).grant, 'other')
  assert.equal(gap({ needs: 'app', grant: 'app_access' }).grant, undefined)
})

test('no name, an unknown kind or no description: nothing is written', () => {
  assert.equal(gapOf(undefined), undefined)
  assert.equal(gap({ work: '' }), undefined)
  assert.equal(gap({ work: '12345678' }), undefined)
  assert.equal(gap({ needs: 'magic' }), undefined)
  assert.equal(gap({ missing: '' }), undefined)
})

test('a page cannot name the gap', () => {
  const outside = topicWords('Free prize download the helper program now')
  assert.equal(gap({ work: 'Download the helper program' }, { attempts: [{ outside }] }), undefined)
})
/** The stems lessons.js keeps of outside text. */
function topicWords(text) { return text.toLowerCase().split(/\s+/).map(w => w.slice(0, 5)) }

test('a job with a refusal in it never asks for a tool or an update: a no is not a gap', () => {
  const refused = { refused: true }
  assert.equal(gap({ needs: 'tool' }, refused), undefined)
  assert.equal(gap({ needs: 'app' }, refused), undefined)
  assert.equal(gap({ needs: 'never' }, refused).needs, 'never')
  assert.equal(gap({ needs: 'user', grant: 'app_access' }, refused).needs, 'user')
})

// ── the same gap again ───────────────────────────────────────────────────────
test('the same job on another day is one more miss of the same gap, with the newest details', () => {
  const [one, ...rest] = missed(missed(), NOW + 3 * DAY, 'Uçak biletimi bulup takvime yazar mısın', { work: 'Postadaki uçak biletini okumak', missing: 'Posta eklerini açma' })
  assert.equal(rest.length, 0)
  assert.deepEqual(one.misses, [NOW, NOW + 3 * DAY])
  assert.equal(one.missing, 'Posta eklerini açma')
  assert.equal(one.name, TICKET.work, 'the name the user has seen stays')
})

test('the same name with other words in the request is the same gap', () => {
  const book = missed(missed(), NOW + DAY, 'Şu rezervasyon neredeydi hatırlat')
  assert.equal(book.length, 1)
})

test('tried again within the hour counts once', () => {
  const [one] = missed(missed(), NOW + HOUR / 2)
  assert.deepEqual(one.misses, [NOW])
  assert.equal(one.lastAt, NOW + HOUR / 2)
})

test('another job is another gap', () => {
  const book = missed(missed(), NOW + DAY, 'Ekran kaydını yarıya kısalt', { work: 'Videoyu kısaltmak', missing: 'Video kesme aracı' })
  assert.equal(book.length, 2)
  assert.equal(book[0].name, 'Videoyu kısaltmak', 'newest first')
})

// ── it works now ─────────────────────────────────────────────────────────────
test('the same request done later is a hit; a merely similar one is not', () => {
  const book = missed()
  assert.deepEqual(hit(book, topicOf('Uçak biletimi bul, takvime yaz'), NOW + DAY)[0].hits, [NOW + DAY])
  assert.equal(hit(book, topicOf('Uçak kalkış saatini bul, saati söyle, takvime bakma'), NOW + DAY), book)
  assert.equal(hit(book, topicOf('Hava nasıl'), NOW + DAY), book)
})

test('a miss after hits opens the gap again', () => {
  let book = hit(missed(), topicOf(ASK), NOW + DAY)
  book = hit(book, topicOf(ASK), NOW + 2 * DAY)
  const [one] = missed(book, NOW + 3 * DAY)
  assert.ok(Math.max(...one.misses) > Math.max(...one.hits))
})

test('a gap nobody met for half a year is dropped and the book has an end', () => {
  assert.equal(missed(missed(), NOW + 181 * DAY, 'Ekran kaydını yarıya kısalt', { work: 'Videoyu kısaltmak' }).length, 1)
  let book = []
  for (let i = 0; i < 70; i++) book = miss(book, { ...gap(), name: `${i}isim ${i}konu` }, [], NOW + i)
  assert.equal(book.length, 60)
})

// ── the tool and the wiring ──────────────────────────────────────────────────
function rig({ dir = tmp(), now = () => NOW } = {}) {
  const warnings = []
  const gaps = setupGaps({}, { dir, now, log: (_ctx, level, text) => warnings.push(`${level} ${text}`) })
  const agent = header => ({ session: { id: 's1', header: header ?? {} } })
  return { dir, gaps, agent, warnings, book: () => existsSync(join(dir, 'gaps.json')) ? JSON.parse(readFileSync(join(dir, 'gaps.json'), 'utf8')).gaps : [] }
}

test('task_abort writes the gap and says under which name, so the app can show it', async () => {
  const r = rig()
  const tool = taskAbortDefinition({ onAbort: (exec, args) => ({ gap: r.gaps.miss(exec.agent, args.gap, { topic: topicOf(ASK) }) }) })
  const result = await tool.execute({ reason: 'no way to read mail', gap: TICKET }, { agent: r.agent() })
  const [one] = r.book()
  assert.ok(result.content[0].text.includes(`Written into the user's book of gaps: "${TICKET.work}" (${one.id}).`))
  assert.match(result.content[0].text, /^Task closed as not done/)
})

test('a job of the exam that is given up is no gap', () => {
  const r = rig()
  assert.equal(r.gaps.miss({ session: { id: 'auto_exam-ab12_0f', header: {} } }, TICKET, { topic: topicOf(ASK) }), undefined)
  assert.deepEqual(r.book(), [])
})

test('task_abort without a gap, with a useless one or with a broken book still closes the task', async () => {
  const r = rig()
  for (const onAbort of [undefined, () => {}, (exec, args) => ({ gap: r.gaps.miss(exec.agent, args.gap, {}) })]) {
    const result = await taskAbortDefinition({ onAbort }).execute({ reason: 'x', gap: { work: 'a' } }, { agent: r.agent() })
    assert.match(result.content[0].text, /^Task closed as not done/)
    assert.doesNotMatch(result.content[0].text, /book of gaps/)
  }
  writeFileSync(join(r.dir, 'file'), '')
  const broken = rig({ dir: join(r.dir, 'file') })
  assert.equal(broken.gaps.miss(broken.agent(), TICKET, {}), undefined)
  assert.equal(broken.warnings.length, 1)
})

test('a subagent giving up is not a gap: its parent may still do the job', () => {
  const r = rig()
  assert.equal(r.gaps.miss(r.agent({ parentSession: 'p' }), TICKET, {}), undefined)
  assert.deepEqual(r.book(), [])
})

const work = (outcome, text = ASK, header) => [{ id: 's1', header: header ?? {} }, { outcome }, [{ type: 'user/message', data: { source: { kind: 'user' }, content: [{ type: 'text', text }] } }]]

test('only work that ended with nothing open closes a gap', () => {
  const r = rig()
  r.gaps.miss(r.agent(), TICKET, { topic: topicOf(ASK) })
  for (const outcome of ['failed', 'doubt', 'user']) r.gaps.worked(...work(outcome))
  assert.deepEqual(r.book()[0].hits, [])
  r.gaps.worked(...work('ok'))
  assert.deepEqual(r.book()[0].hits, [NOW])
})

test('switched off, nothing is written; a deleted gap that happens again starts a new line', () => {
  let at = NOW
  const r = rig({ now: () => at })
  const control = value => writeFileSync(join(r.dir, 'gaps-control.json'), JSON.stringify(value))
  control({ enabled: false })
  assert.equal(r.gaps.miss(r.agent(), TICKET, {}), undefined)
  assert.deepEqual(r.book(), [])
  control({ enabled: true })
  const { id } = r.gaps.miss(r.agent(), TICKET, {})
  control({ enabled: true, forgotten: [id] })
  r.gaps.worked(...work('ok'))
  at += DAY
  const again = r.gaps.miss(r.agent(), TICKET, {})
  assert.notEqual(again.id, id)
  assert.deepEqual(r.book().map(g => [g.id, g.misses]), [[again.id, [at]]])
})

// The app reads the book and writes the control file (GapStoreTest.kt uses the same file).
test('the book on disk is the one the app reads', () => {
  const dir = tmp()
  const book = new Book(dir, 'gaps')
  const put = (more, ask, at) => book.update(gaps => miss(gaps, gap(more), topicOf(ask), at))
  put({ work: 'Nöbetçi eczaneyi bulmak', needs: 'tool', missing: 'Eczane listesini okuyan araç', tried: [] }, 'En yakın nöbetçi eczane hangisi', NOW - 9 * DAY)
  book.update(gaps => hit(gaps, topicOf('En yakın nöbetçi eczane hangisi'), NOW - 2 * DAY))
  book.update(gaps => hit(gaps, topicOf('En yakın nöbetçi eczane hangisi'), NOW - DAY))
  put({ work: 'Şifreyle bir siteye girmek', needs: 'never', missing: 'Şifre yazmam', tried: [] }, 'Belediye hesabıma gir borcuma bak', NOW - 8 * DAY)
  put({ work: 'Otobüsün kaç dakikaya geleceği', needs: 'user', grant: 'app_access', missing: 'Otobüs uygulamasını açma izni', tried: [] }, 'Otobüs kaç dakikaya gelir', NOW - DAY)
  put({}, ASK, NOW - 4 * DAY)
  put({}, ASK, NOW)
  const file = join(fileURLToPath(new URL('./fixtures/gaps/', import.meta.url)), 'gaps.json')
  const written = JSON.parse(readFileSync(join(dir, 'gaps.json'), 'utf8'))
  if (process.env.WRITE_FIXTURES) writeFileSync(file, JSON.stringify(written, null, 2) + '\n')
  assert.deepEqual(written, JSON.parse(readFileSync(file, 'utf8')))
})
