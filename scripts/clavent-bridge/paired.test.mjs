import { test } from 'node:test'
import assert from 'node:assert/strict'
import { once } from 'node:events'
import { mkdtempSync, readFileSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const dir = mkdtempSync(join(tmpdir(), 'paired-test-'))
process.env.ORION_BRIDGE_DIR = dir
const { serve } = await import('./server.mjs')

test('two clients reconnect after lost ownership response and offline edits', async t => {
  let server, url
  async function start() {
    server = serve('127.0.0.1', 0)
    await once(server, 'listening')
    url = 'http://127.0.0.1:' + server.address().port + '/mcp'
  }
  await start()
  t.after(() => server.close())
  const auth = 'Bearer ' + readFileSync(join(dir,'token.txt'),'utf8').trim()
  const client = device => async (name, args) => {
    const res = await fetch(url, {
      method:'POST', headers:{authorization:auth,'content-type':'application/json'},
      body: JSON.stringify({jsonrpc:'2.0',id:device,method:'tools/call',params:{name,arguments:args}}),
    })
    assert.equal(res.status,200)
    const {result} = await res.json()
    if (result.isError) throw new Error(result.content[0].text)
    return JSON.parse(result.content[0].text)
  }
  const a=client('a'), b=client('b')
  const id='handoff'
  await a('bridge_claim',{id,owner:'a',request:'start',revision:0})
  const move={id,owner:'a',next:'b',request:'transfer',revision:1}
  await a('bridge_claim', move) // simulate losing the receipt after commit
  await new Promise(resolve => server.close(resolve))
  await assert.rejects(b('bridge_status',{id}))
  for (const device of ['a','b']) {
    writeFileSync(join(dir, device), JSON.stringify({id:'shared',request:device,revision:0,text:device}))
  }
  await start()
  assert.equal((await a('bridge_claim',move)).revision,2)
  const save={id,owner:'a',request:'save',revision:2,text:'ok'}
  await assert.rejects(a('bridge_checkpoint', save))
  save.owner='b'
  await Promise.all([b('bridge_checkpoint',save),b('bridge_checkpoint',save)])
  assert.equal((await a('bridge_status',{id})).history.length,3)
  for (const [key, send] of [['a',a],['b',b]]) {
    await send('bridge_version',JSON.parse(readFileSync(join(dir,key),'utf8')))
  }
  const state=await b('bridge_status',{id:'shared'})
  assert.deepEqual(state.history.map(v=>v.body),['a','b'])
  assert.equal(state.history[1].receipt.conflict,true)
  await b('bridge_version',{id:'shared',request:'restore',revision:state.head,restore:2})
  assert.equal((await a('bridge_status',{id:'shared'})).history[2].body,'b')
})
