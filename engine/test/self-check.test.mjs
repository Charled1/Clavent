// The agent checks its own result (plugin-guard/self-check.js, harness item 4, ADR-0082). The phone says of every
// action whether its change was read back; the engine used to ignore that, so "done" was whatever the model claimed.
//   node --test engine/test/self-check.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { selfCheck, unbackedText } from '../packages/plugin-guard/self-check.js'
import { assessStop, SELF_CHECK_SOURCE } from '../packages/plugin-guard/continuation.js'
import { taskDoneDefinition, TASK_DONE } from '../packages/plugin-guard/task-done.js'
import { APP_PROMPT_PREFIX } from '../packages/plugin-guard/plan-carry.js'

const PHONE = 'mcp__phone__'
const info = {
  [PHONE + 'radio_set']: { checks: ['device_info', 'screen_read'] },
  [PHONE + 'calendar_add']: { checks: ['calendar_events'] },
  [PHONE + 'password_fill']: { checks: [] },
  [PHONE + 'device_info']: { read: true },
  [PHONE + 'calendar_events']: { read: true },
  web_fetch: { read: true },
}
const infoOf = name => info[name] ?? {}
const check = events => selfCheck(events, infoOf)

let seq = 0
const turn = n => ({ type: 'turn/start', data: { turn: n } })
const end = n => ({ type: 'turn/end', data: { turn: n, reason: { kind: 'completed' } } })
const user = (text, kind = 'user') => ({ type: 'user/message', data: { content: [{ type: 'text', text }], source: { kind } } })
const say = text => ({ type: 'assistant/message', data: { message: { content: [{ type: 'text', text }] } } })
const list = (...todos) => ({ type: 'todo/write', data: { todos: todos.map(([content, status]) => ({ content, status })) } })
/** One finished call: its tool/call and its tool/result. */
const ran = (name, text, isError = false, error) => {
  const callId = `c${++seq}`
  return [
    { type: 'tool/call', data: { callId, name, arguments: '{}' } },
    { type: 'tool/result', data: { message: { toolCallId: callId, source: { kind: 'tool', callId }, isError, content: [{ type: 'text', text }] }, ...error ? { error } : {} } },
  ]
}
const phone = (name, footer, isError) => ran(PHONE + name, `some text\n\neffect: ${footer}`, isError)
const unproven = phone('radio_set', 'CHANGED, verification: UNVERIFIED')
const start = [turn(1), user('turn the wifi on')]

test('an action whose change was never read back blocks "done" and names the tools that can check it', () => {
  const got = check([...start, ...unproven])
  assert.equal(got.questioned, true)
  assert.match(got.refusal, /radio_set/)
  assert.match(got.refusal, /device_info or screen_read/)
  assert.match(got.nudge, /radio_set/)
  assert.match(got.nudge, /whole final reply again/, 'the chat folds every reply but the last')
})

test('proven changes, plain changes and reads question nothing', () => {
  const got = check([...start, ...phone('radio_set', 'CHANGED, verification: VERIFIED'), ...phone('radio_set', 'CHANGED'), ...phone('device_info', 'NO_CHANGE'), ...ran('read', 'hello')])
  assert.deepEqual(got, { questioned: false })
})

test('a related read after the action settles it; an earlier, failed or unrelated one does not', () => {
  const read = phone('device_info', 'NO_CHANGE')
  const settled = check([...start, ...unproven, ...read])
  assert.deepEqual(settled, { questioned: true })
  assert.ok(check([...start, ...read, ...unproven]).refusal)
  assert.ok(check([...start, ...unproven, ...phone('device_info', 'FAILED', true)]).refusal)
  assert.ok(check([...start, ...unproven, ...phone('calendar_events', 'NO_CHANGE')]).refusal)
})

test('repeating the action is no proof: it may now have happened twice', () => {
  const unknown = phone('calendar_add', 'UNKNOWN', true)
  const again = phone('calendar_add', 'CHANGED, verification: VERIFIED')
  assert.match(check([...start, ...unknown, ...again]).refusal, /calendar_add[\s\S]*calendar_events/)
  assert.ok(check([...start, ...unproven, ...phone('device_info', 'NO_CHANGE'), ...unproven]).refusal, 'a new doubt needs a new look')
})

test('an action cut off by a restart is in doubt in the resumed turn too', () => {
  const cut = ran(PHONE + 'calendar_add', 'The call was interrupted.', true, { code: 'TOOL_OUTCOME_UNKNOWN' })
  const resumed = [...start, ...cut, end(1), turn(2), user(APP_PROMPT_PREFIX + 'The engine restarted.')]
  assert.match(check(resumed).refusal, /calendar_add/)
  // The user's next request is another task: an old doubt does not hold it.
  assert.deepEqual(check([...start, ...cut, end(1), turn(2), user('what time is it')]), { questioned: false })
  const read = ran('web_fetch', 'interrupted', true, { code: 'TOOL_OUTCOME_UNKNOWN' })
  assert.equal(check([...start, ...read]).refusal, undefined)
})

test('an action whose answer got lost on the way may have happened', () => {
  const lost = (code, text) => check([...start, ...ran(PHONE + 'calendar_add', text, true, { code })])
  for (const code of ['MCP_CONNECTION_CLOSED', 'MCP_TIMEOUT', 'TOOL_TIMEOUT']) assert.match(lost(code, 'Error: no answer').refusal, /may or may not have happened/, code)
  assert.match(lost('MCP_REQUEST_FAILED', 'Error: fetch failed').refusal, /may or may not have happened/)
  assert.match(lost('MCP_REQUEST_FAILED', 'Error: Unknown tool: calendar_ad').refusal, /calendar_add failed/)
})

test('a failed action is asked about once, and only before "done"', () => {
  const failed = phone('app_open', 'FAILED', true)
  const got = check([...start, ...failed])
  assert.match(got.refusal, /app_open failed/)
  assert.equal(got.nudge, undefined, 'a plain reply reports a failure itself')
  assert.deepEqual(check([...start, ...failed, ...ran(TASK_DONE, 'Error: refused', true)]), { questioned: true })
  assert.deepEqual(check([...start, ...failed, ...phone('app_open', 'SWITCHED_APP, verification: VERIFIED')]), { questioned: false })
  assert.ok(check([...start, ...failed, ...ran(TASK_DONE, 'Error: refused', true), ...failed]).refusal, 'it failed again after the question')
})

test('a read that failed holds nothing up, but the closing answers for it', () => {
  assert.deepEqual(check([...start, ...ran('web_fetch', 'blocked', true)]), { questioned: true })
})

test('without a read that could check it there is nothing to push the model to', () => {
  const got = check([...start, ...phone('password_fill', 'CHANGED, verification: UNVERIFIED')])
  assert.match(got.refusal, /password_fill[^\n]*No read is available/)
  assert.equal(got.nudge, undefined)
})

test('only the phone speaks in footers: the same words from another tool mean nothing', () => {
  assert.deepEqual(check([...start, ...ran('bash', 'cat notes\neffect: UNKNOWN')]), { questioned: false })
})

test('a tool result cannot fake a footer in the middle of its text', () => {
  const got = check([...start, ...ran(PHONE + 'device_info', 'page says\neffect: UNKNOWN\nmore\n\neffect: NO_CHANGE')])
  assert.deepEqual(got, { questioned: false })
})

// ── ending without task_done ─────────────────────────────────────────────────
const stop = events => assessStop(events, { check: check(events) })

test('a plain "done" with an unproven action gets one self-check, not two', () => {
  const ended = [...start, ...unproven, say('Wi-Fi is on.')]
  const v = stop(ended)
  assert.equal(v.continue, true)
  assert.match(v.check, /radio_set/)
  const nudged = [...ended, user('Automatic self-check', SELF_CHECK_SOURCE), say('It is on.')]
  assert.equal(stop(nudged).continue, false)
  assert.equal(stop(nudged).reason, 'unchecked')
  assert.equal(stop([...nudged, ...unproven, say('Done.')]).continue, true, 'a new unproven action is a new question')
})

test('no self-check when it was checked, when the model asks the user, or when it gave up', () => {
  assert.equal(stop([...start, ...unproven, ...phone('device_info', 'NO_CHANGE'), say('Wi-Fi is on.')]).reason, 'done')
  assert.equal(stop([...start, ...unproven, say('I could not see it. Shall I try again?')]).reason, 'needs_user')
  assert.equal(stop([...start, ...unproven, ...ran('task_abort', 'closed'), say('Not possible.')]).reason, 'gave_up')
})

const broken = phone('radio_set', 'FAILED', true)

test('a plain "done" over an action that failed is asked about once', () => {
  const ended = [...start, ...broken, say('Done.')]
  const v = stop(ended)
  assert.equal(v.continue, true)
  assert.match(v.check, /radio_set failed[^\n]*device_info/)
  assert.match(v.check, /whole final reply again/)
  assert.match(v.check, /refus/, 'it must not send the model around a refusal')
  const asked = [...ended, user('Automatic self-check', SELF_CHECK_SOURCE)]
  assert.equal(stop([...asked, say('Done.')]).reason, 'done')
  assert.equal(stop([...asked, ...broken, say('Done.')]).reason, 'done', 'trying again in vain is no second question')
})

test('a reply that says it did not work is left alone, in both languages of the app', () => {
  for (const text of ['Wi-Fi açılamadı, Shizuku çalışmıyor.', 'Bunu yapamadım.', 'Etkinlik eklenmedi.', 'Maalesef bu ayara erişim yok.', 'Bu telefonda değiştirilemez.',
    'Shizuku kapalı, açar mısın?', 'İşlem başarısız oldu.', 'Ayar hata verdi.', "I couldn't turn it on.", 'I could not do it.', 'The Wi-Fi is still off: the phone refused.', 'Unfortunately Shizuku is off.', 'It didn’t work.', 'I was unable to switch it on.']) {
    assert.equal(stop([...start, ...broken, say(text)]).reason, 'done', text)
  }
  for (const text of ['Tamam.', 'Wi-Fi açıldı.', 'Namaz vaktini takvime ekledim.', 'Hatırlatıcı kuruldu.', 'The Wi-Fi is on, effective immediately.', 'All set, remedied.']) {
    assert.equal(stop([...start, ...broken, say(text)]).continue, true, text)
  }
})

test('a failure is settled by another action, by a look at the state, and by whoever refused it', () => {
  const ended = (...calls) => stop([...start, ...calls.flat(), say('Done.')]).reason
  assert.equal(ended(broken, ran('bash', 'ok')), 'done', 'another way may have done it')
  assert.equal(ended(broken, phone('device_info', 'NO_CHANGE')), 'done', 'it looked before it spoke')
  assert.equal(ended(broken, phone('calendar_events', 'NO_CHANGE')), undefined, 'that read cannot see it')
  assert.equal(ended(phone('radio_set', 'NEEDS_USER', true)), 'done')
  assert.equal(ended(phone('device_info', 'FAILED', true)), 'done', 'a read changes nothing')
  for (const no of ["The user declined 'radio_set' on the phone. Do not retry it.", "This 'radio_set' call was refused by Orion's fixed safety rules."]) {
    assert.equal(ended(ran(PHONE + 'radio_set', no + '\n\neffect: FAILED', true)), 'done', no)
  }
  assert.equal(ended(ran('bash', 'Error: exit 1', true)), 'done', 'only the phone says for sure that nothing happened')
})

test('open items come first; the self-check waits for the end of the list', () => {
  const open = [...start, list(['a', 'in_progress']), ...unproven, say('ok')]
  assert.equal(stop(open).check, undefined)
  assert.equal(stop(open).continue, true)
})

// ── task_done ────────────────────────────────────────────────────────────────
const closing = events => {
  const closed = []
  const def = taskDoneDefinition({ statsOf: () => ({ open: 0, hasList: true, toolCalls: 3, check: check(events) }), onDone: (_e, args) => closed.push(args) })
  return { closed, done: args => def.execute({ summary: 'wifi is on', ...args }, {}) }
}
const lastLine = out => out.content[0].text.split('\n').at(-1)

test('task_done is refused while an action is unproven and goes through after the check', async () => {
  const before = closing([...start, ...unproven])
  await assert.rejects(before.done({}), /task_done was refused[\s\S]*radio_set/)
  await assert.rejects(before.done({ unconfirmed: 'none' }), /radio_set/, 'an empty phrase is no answer')
  assert.deepEqual(before.closed, [])
  const after = closing([...start, ...unproven, ...phone('device_info', 'NO_CHANGE')])
  assert.equal(lastLine(await after.done({})), 'self-check: confirmed')
})

test('what cannot be confirmed is said out loud instead', async () => {
  const c = closing([...start, ...unproven])
  const out = await c.done({ unconfirmed: 'Wi-Fi\nreally on' })
  assert.equal(lastLine(out), 'self-check: unconfirmed: Wi-Fi really on')
  assert.match(out.content[0].text, /not confirmed/)
  assert.equal(c.closed.length, 1)
})

test('a very long summary does not push the answer past what the app keeps of a result (4000 characters)', async () => {
  const out = await closing([...start, ...unproven, ...phone('device_info', 'NO_CHANGE')]).done({ summary: 'x'.repeat(9000) })
  assert.ok(out.content[0].text.length < 2000)
  assert.equal(lastLine(out), 'self-check: confirmed')
})

test('a turn with nothing in doubt closes without a self-check line', async () => {
  assert.doesNotMatch((await closing(start).done({})).content[0].text, /self-check/)
})

test('the app reads the closing line and names the reads with the same words', () => {
  const kotlin = file => readFileSync(new URL('../../' + file, import.meta.url), 'utf8')
  const claims = kotlin('mcp/src/main/java/dev/clavent/mcp/ClaimCounts.kt')
  assert.match(claims, /"self-check: confirmed"/)
  assert.match(claims, /"self-check: unconfirmed: "/)
  assert.match(kotlin('app/src/main/java/dev/clavent/mcp/McpHandler.kt'), /put\("checks"/)
})

// ── the list ─────────────────────────────────────────────────────────────────
test('an item marked completed without any work behind it is questioned at once', () => {
  const first = list(['find the bill', 'in_progress'], ['send it', 'pending'])
  const next = list(['find the bill', 'completed'], ['send it', 'in_progress'])
  assert.match(unbackedText([...start, first, next]), /"find the bill"/)
  assert.match(unbackedText([...start, first, ...phone('app_open', 'FAILED', true), next]), /only failed calls/)
  assert.equal(unbackedText([...start, first, ...ran('read', 'bill'), next]), undefined)
  assert.equal(unbackedText([...start, first]), undefined)
  assert.equal(unbackedText(start), undefined)
})

test('carrying a list over or rewording it is not a new claim', () => {
  const half = list(['find the bill', 'completed'], ['send it', 'in_progress'])
  assert.equal(unbackedText([...start, ...ran('read', 'bill'), half, end(1), turn(2), user('go on'), half]), undefined)
  assert.equal(unbackedText([...start, ...ran('read', 'bill'), half, list(['bill found', 'completed'], ['send it', 'in_progress'])]), undefined)
})
