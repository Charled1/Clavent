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
  assert.deepEqual(handle({ jsonrpc: '2.0', id: 2, method: 'tools/list' }).result.tools.map(t => t.name), ['bridge_tasks', 'bridge_report', 'bridge_submit', 'bridge_status', 'bridge_claim', 'bridge_checkpoint', 'bridge_version'])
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
const result = (name, args) => JSON.parse(call(name,args).content[0].text)
test('receipt survives retry and rejects changed content', () => {
  const id = 'word'
  assert.equal(result('bridge_status',{id}).status,'pending')
  const receipt = result('bridge_submit',{id,text:'one two'})
  assert.equal(receipt.words,2)
  assert.deepEqual(result('bridge_submit',{id,text:'one two'}),receipt)
  assert.deepEqual(result('bridge_status',{id}),receipt)
  assert.ok(call('bridge_submit',{id,text:'other'}).isError)
})
test('transfer fences stale owner and deduplicates writes', () => {
  const id='handoff', owner='phone'
  result('bridge_claim',{id,owner,revision:0,request:'start'})
  const move={id,owner,next:'pc',revision:1,request:'move'}
  assert.equal(result('bridge_claim',move).owner,'pc')
  assert.equal(result('bridge_claim',move).revision,2)
  const save={id,owner,revision:2,request:'save',text:'done'}
  assert.ok(call('bridge_checkpoint',save).isError)
  save.owner='pc'
  for(let i=0;i<2;i++) assert.equal(result('bridge_checkpoint',save).revision,3)
  assert.equal(result('bridge_status',{id}).history.length,3)
})
test('offline versions survive conflict and restore', () => {
  const id='doc'
  result('bridge_version',{id,revision:0,text:'one',request:'a'})
  assert.deepEqual(result('bridge_version',{id,revision:0,text:'two',request:'b'}),{head:1,revision:2,conflict:true})
  assert.equal(result('bridge_version',{id,revision:1,restore:2,request:'c'}).head,3)
  assert.deepEqual(result('bridge_status',{id}).history.map(v=>v.body),['one','two','two'])
})
