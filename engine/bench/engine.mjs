// The real engine on the PC, for the end-to-end tests and the harness bench: the built stage (profile android, main.mjs)
// as a child process, its SDK connection, and the wire format of an OpenAI-compatible model.
//   ./gradlew :app:buildDshEngine   # builds build/dsh-engine/stage
// DSH_STAGE_NM overrides the stage's node_modules.
import { spawn } from 'node:child_process'
import { mkdirSync, writeFileSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { setTimeout as sleep } from 'node:timers/promises'

export const REPO = resolve(fileURLToPath(new URL('../..', import.meta.url)))
export const NM = resolve(process.env.DSH_STAGE_NM ?? join(REPO, 'build/dsh-engine/stage/node_modules'))
export const TMP = join(REPO, 'build/dsh-engine/test-tmp')

let callSeq = 0
/** Streams one model reply, `{ text }` and / or `{ tools: [[name, args], …] }`; `tokens` = the prompt size it reports. */
export function sse(res, reply) {
  res.writeHead(200, { 'content-type': 'text/event-stream', 'cache-control': 'no-cache' })
  const chunk = o => res.write(`data: ${JSON.stringify({ id: 'c', object: 'chat.completion.chunk', created: 1, model: 'fake-chat', ...o })}\n\n`)
  if (reply.text) chunk({ choices: [{ index: 0, delta: { role: 'assistant', content: reply.text }, finish_reason: null }] })
  const tools = reply.tools ?? []
  tools.forEach(([name, args], index) => chunk({ choices: [{ index: 0, delta: { tool_calls: [{ index, id: `call_${++callSeq}`, type: 'function', function: { name, arguments: JSON.stringify(args) } }] }, finish_reason: null }] }))
  chunk({ choices: [{ index: 0, delta: {}, finish_reason: tools.length > 0 ? 'tool_calls' : 'stop' }] })
  chunk({ choices: [], usage: { prompt_tokens: reply.tokens ?? 1000, completion_tokens: 10, total_tokens: (reply.tokens ?? 1000) + 10 } })
  res.end('data: [DONE]\n\n')
}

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
      } else if (m.method !== undefined) onNotify?.(m.method, m.params)
      else {
        const p = pending.get(m.id); pending.delete(m.id)
        if (p) m.error ? p.reject(Object.assign(new Error(m.error.message), m.error)) : p.resolve(m.result)
      }
    }
  })
  return {
    request: (method, params) => new Promise((resolve, reject) => { const i = ++id; pending.set(i, { resolve, reject }); writable.write(JSON.stringify({ jsonrpc: '2.0', id: i, method, params }) + '\n') }),
  }
}

/**
 * Starts the engine with DSH_HOME/HOME/TMPDIR under `dir` and `layer` (YAML rows) as the app's settings layer.
 * `approve(params)` answers dsh's `approval/request`; `notify(method, params)` gets every notification.
 */
export function startEngine(dir, layer, { approve, notify, env: more = {} } = {}) {
  const dshHome = join(dir, 'dsh-home'); const engineHome = join(dir, 'home'); const tmp = join(dir, 'tmp')
  for (const d of [join(dshHome, 'android'), engineHome, tmp]) mkdirSync(d, { recursive: true })
  writeFileSync(join(dshHome, 'android/app-layer.patch.yml'), [...layer, ''].join('\n'))
  const env = {
    PATH: process.env.PATH, SystemRoot: process.env.SystemRoot, LANG: 'C.UTF-8', DSH_HOME: dshHome, HOME: engineHome, USERPROFILE: engineHome, TMPDIR: tmp, TEMP: tmp, TMP: tmp,
    DSH_ANDROID_LOCALE: 'en-US', DSH_TELEMETRY_DISABLED: '1', DSH_ANDROID_KEY_FAKE: 'sk-fake', ...more,
  }
  const preload = join(NM, '@dsh-android/bundle-android/android-env.cjs')
  const child = spawn(process.execPath, ['--expose-internals', '--require', preload, join(NM, '@dsh-android/bundle-android/main.mjs')], { cwd: engineHome, env, stdio: ['pipe', 'pipe', 'pipe'] })
  const engine = { child, stderr: '', home: engineHome, dshHome }
  child.stderr.setEncoding('utf8')
  child.stderr.on('data', d => { engine.stderr += d })
  engine.sdk = rpcPeer(child.stdout, child.stdin, async (method, params) => {
    if (method === 'approval/request' && approve !== undefined) return approve(params)
    throw new Error(`unexpected ${method}`)
  }, notify)
  return engine
}

export async function stopEngine(engine) {
  if (engine?.child.exitCode === null && engine.child.signalCode === null) await Promise.race([engine.sdk.request('shutdown', {}).catch(() => {}), sleep(5000)])
  engine?.child.kill('SIGKILL')
}

/** The app-layer row that makes a local HTTP server the engine's only model. */
export const modelLayer = port => `- id: llm-service-lite\n  config: ${JSON.stringify({ providers: { fake: { displayName: 'Fake', interfaceType: 'openai-chat-completions', baseURL: `http://127.0.0.1:${port}/v1`, apiKeyEnv: 'DSH_ANDROID_KEY_FAKE', includeUsage: true, models: [{ id: 'fake-chat', contextWindow: 131072, defaults: { maxTokens: 8192 } }] } } })}`

/** The app-layer row that mounts a streamable-HTTP MCP server. */
export const mcpLayer = (name, url) => `- insert:\n    - id: mcp-${name}\n      name: '@deepseek-ai/dsh-mcp-client'\n      config:\n        serverName: ${name}\n        transport: streamable-http\n        url: ${url}\n        failOnStartupError: false`
