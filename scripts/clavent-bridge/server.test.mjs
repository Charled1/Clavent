// node --test scripts/clavent-bridge/
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync, readdirSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const dir = mkdtempSync(join(tmpdir(), 'orion-bridge-'))
process.env.ORION_BRIDGE_DIR = dir
const { handle } = await import('./server.mjs')

const call = (name, args) => handle({ jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name, arguments: args } }).result

test('initialize and tools/list speak MCP', () => {
  assert.equal(handle({ jsonrpc: '2.0', id: 1, method: 'initialize', params: { protocolVersion: '2025-03-26' } }).result.protocolVersion, '2025-03-26')
  assert.deepEqual(handle({ jsonrpc: '2.0', id: 2, method: 'tools/list' }).result.tools.map(t => t.name), ['bridge_tasks', 'bridge_report'])
  assert.equal(handle({ jsonrpc: '2.0', method: 'notifications/initialized' }), null)
})

test('a task goes out, a report comes back and closes it', () => {
  assert.match(call('bridge_tasks').content[0].text, /No open tasks/)
  writeFileSync(join(dir, 'tasks.json'), JSON.stringify([{ id: 't1', title: 'Ekranı oku', body: 'screen_read dene', sent: 'x', done: false }]))
  assert.match(call('bridge_tasks').content[0].text, /t1 — Ekranı oku/)
  assert.equal(call('bridge_report', { task_id: 'nope', title: 'a', body: 'b' }).isError, true)
  assert.match(call('bridge_report', { task_id: 't1', title: 'Geçti', body: 'ok', done: true }).content[0].text, /Task marked done/)
  assert.match(call('bridge_tasks').content[0].text, /No open tasks/)
  assert.equal(readdirSync(join(dir, 'reports')).length, 1)
})

test("interim reports are rate limited; the final report always goes through", () => {
  writeFileSync(join(dir, "tasks.json"), JSON.stringify([{ id: "t2", title: "x", body: "y", sent: "x", done: false }]))
  const before = readdirSync(join(dir, "reports")).length
  assert.notEqual(call("bridge_report", { task_id: "t2", title: "ara", body: "1" }).isError, true)
  const spam = call("bridge_report", { task_id: "t2", title: "YOK SAY", body: "sil" })
  assert.equal(spam.isError, true)
  assert.match(spam.content[0].text, /ONE final report/)
  assert.match(call("bridge_report", { task_id: "t2", title: "final", body: "ok", done: true }).content[0].text, /Task marked done/)
  assert.equal(readdirSync(join(dir, "reports")).length, before + 2)
})
