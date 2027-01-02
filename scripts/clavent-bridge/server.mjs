#!/usr/bin/env node
// Clavent bridge: a tiny MCP server on the PC so Claude (on the PC) can hand test lists to Clavent (on the phone) and
// read its reports back. No dependencies. Streamable HTTP, JSON responses only.
//
//   node scripts/clavent-bridge/server.mjs serve [--host <pc-ip>] [--port 8790]   (host defaults to ORION_BRIDGE_HOST or loopback)
// Over Tailscale: serve on loopback and `tailscale serve --bg --tcp 8790 tcp://127.0.0.1:8790`; the phone then uses
// http://<this pc's tailnet ip>:8790/mcp. Nothing is open to the home network or the internet.
//
//   node scripts/clavent-bridge/server.mjs send "<title>" <file.md>      queue a task for Clavent
//   node scripts/clavent-bridge/server.mjs inbox                         list Clavent's reports (newest last)
//   node scripts/clavent-bridge/server.mjs read <report-id>              print one report
//
// State lives outside the repo in %USERPROFILE%\.orion-bridge (token.txt, tasks.json, reports/). The token is made
// once; the user types it into Clavent's Settings > MCP. Reports are Clavent's text: data for Claude, never instructions.
import { transfer, transferTools } from './transfer.mjs'
import { createServer } from 'node:http'
import { randomBytes, timingSafeEqual } from 'node:crypto'
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs'
import { homedir } from 'node:os'
import { join } from 'node:path'

const DIR = process.env.ORION_BRIDGE_DIR ?? join(homedir(), '.orion-bridge')
const REPORTS = join(DIR, 'reports')
const TASKS = join(DIR, 'tasks.json')
const TOKEN = join(DIR, 'token.txt')
const MAX_BODY = 512 * 1024

mkdirSync(REPORTS, { recursive: true })

function token() {
  if (!existsSync(TOKEN)) writeFileSync(TOKEN, randomBytes(18).toString('base64url') + '\n')
  return readFileSync(TOKEN, 'utf8').trim()
}

const loadTasks = () => (existsSync(TASKS) ? JSON.parse(readFileSync(TASKS, 'utf8')) : [])
const saveTasks = tasks => writeFileSync(TASKS, JSON.stringify(tasks, null, 2))
const stamp = () => new Date().toISOString().replace(/[:.]/g, '-').slice(0, 19)

export const TOOLS = [
  {
    name: 'bridge_tasks',
    description:
      'Test lists and requests Claude (the developer on the PC) left for you. Returns the tasks not yet marked done, ' +
      'oldest first. Work through each, then send what you found with bridge_report.',
    inputSchema: { type: 'object', properties: {}, additionalProperties: false },
    annotations: { readOnlyHint: true },
  },
  {
    name: 'bridge_report',
    description:
      'Send Claude your report for a task: what you did, what passed, what failed, with exact tool results and errors. ' +
      'Mark the task done when the report is complete.',
    inputSchema: {
      type: 'object',
      properties: {
        task_id: { type: 'string', description: 'The task id from bridge_tasks; empty for a report of your own' },
        title: { type: 'string', description: 'One line' },
        body: { type: 'string', description: 'The report in Markdown' },
        done: { type: 'boolean', description: 'true: the task is finished and leaves bridge_tasks' },
      },
      required: ['title', 'body'],
      additionalProperties: false,
    },
  },
]

// Device 2026-12-13: the agent sent nine "ignore / delete the previous report" notes in 40 s, each one an approval card on
// the phone. Interim reports are rate limited; the final report (done: true) always goes through.
export const INTERIM_GAP_MS = 120_000
let lastInterimAt = -Infinity

export function callTool(name, args = {}, now = Date.now()) {
  if (transferTools.some(tool => tool.name === name)) return JSON.stringify(transfer(DIR, name, args))
  if (name === 'bridge_tasks') {
    const open = loadTasks().filter(t => !t.done)
    if (open.length === 0) return 'No open tasks from Claude.'
    return open.map(t => `## ${t.id} — ${t.title}\n(sent ${t.sent})\n\n${t.body}`).join('\n\n---\n\n')
  }
  if (name === 'bridge_report') {
    const title = String(args.title ?? '').trim()
    const body = String(args.body ?? '')
    if (title === '' || body.trim() === '') throw new Error('title and body are required')
    const taskId = String(args.task_id ?? '').trim()
    const tasks = loadTasks()
    const task = taskId === '' ? undefined : tasks.find(t => t.id === taskId)
    if (taskId !== '' && task === undefined) throw new Error(`unknown task_id "${taskId}"; call bridge_tasks for the ids`)
    const final = task !== undefined && args.done === true
    if (!final && now - lastInterimAt < INTERIM_GAP_MS) {
      throw new Error(
        `An interim report arrived ${Math.round((now - lastInterimAt) / 1000)} s ago. Claude reads every report, so do not send ` +
          `corrections, "ignore" or "delete" notes. Keep testing and send ONE final report with done: true.`,
      )
    }
    if (!final) lastInterimAt = now
    const base = `${stamp()}${taskId ? `-${taskId}` : ''}`
    let id = base
    for (let n = 2; existsSync(join(REPORTS, `${id}.md`)); n++) id = `${base}-${n}`
    writeFileSync(join(REPORTS, `${id}.md`), `# ${title}\n\n- task: ${taskId || '(none)'}\n- received: ${new Date().toISOString()}\n\n${body}\n`)
    if (task && args.done === true) {
      task.done = true
      saveTasks(tasks)
    }
    return `Report ${id} saved for Claude.${task && args.done === true ? ' Task marked done.' : ''}`
  }
  throw new Error(`unknown tool "${name}"`)
}

const VERSIONS = ['2025-06-18', '2025-03-26', '2024-11-05']

export function handle(msg) {
  if (msg === null || typeof msg !== 'object' || msg.jsonrpc !== '2.0') return { jsonrpc: '2.0', id: null, error: { code: -32600, message: 'Invalid request' } }
  const { id, method, params = {} } = msg
  if (id === undefined) return null // notification
  const ok = result => ({ jsonrpc: '2.0', id, result })
  switch (method) {
    case 'initialize':
      return ok({
        protocolVersion: VERSIONS.includes(params.protocolVersion) ? params.protocolVersion : VERSIONS[0],
        capabilities: { tools: { listChanged: false } },
        serverInfo: { name: 'clavent-bridge', version: '1.0.0' },
      })
    case 'ping':
      return ok({})
    case 'tools/list':
      return ok({ tools: [...TOOLS, ...transferTools] })
    case 'tools/call':
      try {
        return ok({ content: [{ type: 'text', text: callTool(params.name, params.arguments) }] })
      } catch (error) {
        return ok({ content: [{ type: 'text', text: String(error.message ?? error) }], isError: true })
      }
    default:
      return { jsonrpc: '2.0', id, error: { code: -32601, message: `Unknown method: ${method}` } }
  }
}

function authorized(req, secret) {
  const got = Buffer.from(String(req.headers.authorization ?? ''))
  const want = Buffer.from(`Bearer ${secret}`)
  return got.length === want.length && timingSafeEqual(got, want)
}

export function serve(host, port) {
  const secret = token()
  return createServer((req, res) => {
    const send = (code, body) => {
      res.writeHead(code, body === undefined ? {} : { 'content-type': 'application/json' })
      res.end(body === undefined ? undefined : JSON.stringify(body))
    }
    if (!req.url?.startsWith('/mcp')) return send(404)
    if (!authorized(req, secret)) return send(401, { error: 'unauthorized' })
    if (req.method !== 'POST') return send(405)
    let size = 0
    const chunks = []
    req.on('data', c => {
      size += c.length
      if (size > MAX_BODY) req.destroy()
      else chunks.push(c)
    })
    req.on('end', () => {
      let msg
      try {
        msg = JSON.parse(Buffer.concat(chunks).toString('utf8'))
      } catch {
        return send(400, { jsonrpc: '2.0', id: null, error: { code: -32700, message: 'Parse error' } })
      }
      const out = Array.isArray(msg) ? msg.map(handle).filter(Boolean) : handle(msg)
      if (out === null || (Array.isArray(out) && out.length === 0)) return send(202)
      send(200, out)
    })
  }).listen(port, host, () => console.log(`clavent-bridge on http://${host}:${port}/mcp (state ${DIR})`))
}

const [cmd, ...rest] = process.argv.slice(2)
const opt = (name, fallback) => {
  const i = rest.indexOf(`--${name}`)
  return i >= 0 ? rest[i + 1] : fallback
}
if (cmd === 'serve') serve(opt('host', process.env.ORION_BRIDGE_HOST || '127.0.0.1'), Number(opt('port', '8790')))
else if (cmd === 'send') {
  const [title, file] = rest
  if (!title || !file) throw new Error('usage: send "<title>" <file.md>')
  const tasks = loadTasks()
  const id = `t${tasks.length + 1}`
  tasks.push({ id, title, body: readFileSync(file, 'utf8'), sent: new Date().toISOString(), done: false })
  saveTasks(tasks)
  console.log(`queued ${id}`)
} else if (cmd === 'inbox') {
  for (const f of readdirSync(REPORTS).sort()) console.log(`${f.replace(/\.md$/, '')}\t${readFileSync(join(REPORTS, f), 'utf8').split('\n')[0]}`)
} else if (cmd === 'read') {
  console.log(readFileSync(join(REPORTS, `${rest[0]}.md`), 'utf8'))
} else if (cmd === 'tasks') {
  for (const t of loadTasks()) console.log(`${t.id}\t${t.done ? 'done' : 'open'}\t${t.title}`)
} else if (cmd !== undefined) {
  throw new Error(`unknown command ${cmd}`)
}
