// Records dsh `session.event` notification lines from the real host stage engine, driven by a scripted
// fake OpenAI-compatible model, into app/src/test/resources/dsh/*.jsonl (input of DshEventMapperTest).
// Usage:  node engine/scripts/build-engine.mjs && node engine/scripts/record-fixtures.mjs
// Each line is the whole JSON-RPC notification, exactly as the app's JsonRpcPeer receives it.
// DSH_STAGE_NM overrides the stage's node_modules. Pattern of engine/test/approval-args.test.mjs.
import { spawn } from 'node:child_process'
import { createServer } from 'node:http'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { setTimeout as sleep } from 'node:timers/promises'

const REPO = resolve(fileURLToPath(new URL('../..', import.meta.url)))
const NM = resolve(process.env.DSH_STAGE_NM ?? join(REPO, 'build/dsh-engine/stage/node_modules'))
const OUT = join(REPO, 'app/src/test/resources/dsh')
const TMP = join(REPO, 'build/dsh-engine/test-tmp')

/** Per case: a queue of replies; a reply is { text }, { tools: [[name, args], ...] } or { status } (HTTP error). */
const scripts = new Map()
const toolNames = new Set()
let callSeq = 0
function sse(res, reply) {
  if (reply.status) {
    res.writeHead(reply.status, { 'content-type': 'application/json' })
    res.end(JSON.stringify({ error: { message: 'Incorrect API key provided', type: 'invalid_request_error', code: 'invalid_api_key' } }))
    return
  }
  res.writeHead(200, { 'content-type': 'text/event-stream', 'cache-control': 'no-cache' })
  const chunk = o => res.write(`data: ${JSON.stringify({ id: 'c', object: 'chat.completion.chunk', created: 1, model: 'fake-chat', ...o })}\n\n`)
  if (reply.text) chunk({ choices: [{ index: 0, delta: { role: 'assistant', content: reply.text }, finish_reason: null }] })
  const tools = reply.tools ?? []
  tools.forEach(([name, args], index) => chunk({ choices: [{ index: 0, delta: { tool_calls: [{ index, id: `call_${++callSeq}`, type: 'function', function: { name, arguments: JSON.stringify(args) } }] }, finish_reason: null }] }))
  chunk({ choices: [{ index: 0, delta: {}, finish_reason: tools.length > 0 ? 'tool_calls' : 'stop' }] })
  chunk({ choices: [], usage: { prompt_tokens: 1000, completion_tokens: 10, total_tokens: 1010 } })
  res.end('data: [DONE]\n\n')
}
const server = createServer((req, res) => {
  let body = ''
  req.on('data', d => { body += d })
  req.on('end', () => {
    if (req.method === 'GET' && req.url === '/v1/models') { res.writeHead(200, { 'content-type': 'application/json' }); res.end('{"object":"list","data":[{"id":"fake-chat"}]}'); return }
    const json = JSON.parse(body)
    for (const t of json.tools ?? []) toolNames.add(t.function?.name)
    const id = /\[case:([a-z0-9-]+)\]/.exec(JSON.stringify(json.messages ?? []))?.[1]
    if (id === undefined || !Array.isArray(json.tools) || json.tools.length === 0) { sse(res, { text: 'ok' }); return }
    sse(res, (scripts.get(id) ?? []).shift() ?? { text: 'Done.' })
  })
})

function rpcPeer(readable, writable, onRequest, onNotify) {
  let buf = ''
  let id = 0
  const pending = new Map()
  readable.setEncoding('utf8')
  readable.on('data', d => {
    buf += d
    let n
    while ((n = buf.indexOf('\n')) >= 0) {
      const line = buf.slice(0, n); buf = buf.slice(n + 1)
      if (!line.trim()) continue
      let m
      try { m = JSON.parse(line) } catch { continue }
      if (m.method !== undefined && m.id !== undefined) {
        Promise.resolve().then(() => onRequest(m.method, m.params)).then(
          result => writable.write(JSON.stringify({ jsonrpc: '2.0', id: m.id, result }) + '\n'),
          error => writable.write(JSON.stringify({ jsonrpc: '2.0', id: m.id, error: { code: -32000, message: String(error?.message ?? error) } }) + '\n'))
      } else if (m.method !== undefined) onNotify(line, m)
      else {
        const p = pending.get(m.id); pending.delete(m.id)
        if (p) m.error ? p.reject(Object.assign(new Error(m.error.message), m.error)) : p.resolve(m.result)
      }
    }
  })
  return { request: (method, params) => new Promise((resolve, reject) => { const i = ++id; pending.set(i, { resolve, reject }); writable.write(JSON.stringify({ jsonrpc: '2.0', id: i, method, params }) + '\n') }) }
}

// Kept out of the fixtures: prompt/header dumps (large, carry host paths); the mapper ignores them anyway.
const NOISE = new Set(['system/message', 'request/header', 'request/context', 'session/title-llm-request'])
const isNoise = ev => NOISE.has(ev.type) || (ev.type === 'user/message' && ev.data?.source?.kind !== 'user')
const lines = [] // raw notification lines, in wire order
function startEngine(dir, layer) {
  const dshHome = join(dir, 'dsh-home'); const engineHome = join(dir, 'home'); const tmp = join(dir, 'tmp')
  for (const d of [join(dshHome, 'android'), engineHome, tmp]) mkdirSync(d, { recursive: true })
  writeFileSync(join(dshHome, 'android/app-layer.patch.yml'), [...layer, ''].join('\n'))
  const env = { PATH: process.env.PATH, SystemRoot: process.env.SystemRoot, LANG: 'C.UTF-8', DSH_HOME: dshHome, HOME: engineHome, USERPROFILE: engineHome, TMPDIR: tmp, TEMP: tmp, TMP: tmp, DSH_ANDROID_LOCALE: 'en-US', DSH_TELEMETRY_DISABLED: '1', DSH_ANDROID_KEY_FAKE: 'sk-fake' }
  const preload = join(NM, '@dsh-android/bundle-android/android-env.cjs')
  const child = spawn(process.execPath, ['--expose-internals', '--require', preload, join(NM, '@dsh-android/bundle-android/main.mjs')], { cwd: engineHome, env, stdio: ['pipe', 'pipe', 'pipe'] })
  const engine = { child, stderr: '', home: engineHome }
  child.stderr.setEncoding('utf8')
  child.stderr.on('data', d => { engine.stderr += d })
  engine.sdk = rpcPeer(child.stdout, child.stdin, async (method) => {
    // Recording only: approvals are allowed once so the tool actually runs and yields a result.
    if (method === 'approval/request') return { outcome: 'allowed-once' }
    throw new Error(`unexpected ${method}`)
  }, (line, m) => { if (m.method === 'session.event' && !isNoise(m.params.event)) lines.push(line) })
  return engine
}

const fakeModelLayer = () => [
  `- id: llm-service-lite\n  config: ${JSON.stringify({ providers: { fake: { displayName: 'Fake', interfaceType: 'openai-chat-completions', baseURL: `http://127.0.0.1:${server.address().port}/v1`, apiKeyEnv: 'DSH_ANDROID_KEY_FAKE', includeUsage: true, models: [{ id: 'fake-chat', contextWindow: 131072, defaults: { maxTokens: 8192 } }] } } })}`,
  '- id: tool-web\n  config: {"search":false,"fetch":false,"searchTimeoutMs":60000}',
]

const until = (what, engine, ms = 90_000) => Promise.race([what, sleep(ms, undefined, { ref: false }).then(() => { throw new Error(`timeout\n${engine.stderr.slice(-3000)}`) })])

async function record(engine, id, prompt, file, script) {
  scripts.set(id, script)
  const sessionId = `rec-${id}`
  lines.length = 0
  await engine.sdk.request('android/session/permission', { sessionId, preset: 'workspace-write' })
  await engine.sdk.request('session/prompt', { sessionId, contentBlocks: [{ type: 'text', text: `[case:${id}] ${prompt}` }] })
  await until(engine.sdk.request('session/wait', { sessionId }), engine)
  await sleep(300) // trailing notifications
  // The host path of the engine home is replaced so the fixtures carry no machine-specific data.
  const hostHome = JSON.stringify(engine.home).slice(1, -1)
  writeFileSync(join(OUT, file), lines.map(l => l.split(hostHome).join('/data/home')).join('\n') + '\n')
  console.log(`${file}: ${lines.length} events`)
}

await new Promise(r => server.listen(0, '127.0.0.1', r))
mkdirSync(TMP, { recursive: true }); mkdirSync(OUT, { recursive: true })
const root = mkdtempSync(join(TMP, 'record-'))
const engine = startEngine(join(root, 'main'), fakeModelLayer())
try {
  writeFileSync(join(engine.home, 'a.txt'), 'hello\n')
  await until(engine.sdk.request('initialize', { cwd: engine.home, provider: 'fake', model: 'fake-chat', approvalRequests: true }), engine)
  await record(engine, 'basic', 'Say hi.', 'turn-basic.jsonl', [{ text: 'Hello from the fake model.' }])
  await record(engine, 'tool', 'Show a.txt.', 'turn-tool.jsonl', [{ tools: [['read', { file_path: 'a.txt' }], ['bash', { description: 'show', command: 'echo hi' }]] }, { text: 'It said hello.' }])
  await record(engine, 'error', 'Fail.', 'turn-error.jsonl', Array.from({ length: 8 }, () => ({ status: 401 })))
  if (process.env.RECORD_TOOLS) console.log([...toolNames].join(' '))
} finally {
  if (engine.child.exitCode === null) await Promise.race([engine.sdk.request('shutdown', {}).catch(() => {}), sleep(5000)])
  engine.child.kill('SIGKILL')
  server.closeAllConnections(); server.close()
  rmSync(root, { recursive: true, force: true, maxRetries: 5 })
}
