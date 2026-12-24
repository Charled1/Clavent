// The harness bench (ADR-0084): the real engine with a scripted phone and scripted models, scored against what is true on
// the phone. The models are fixed, so when a number moves the harness moved it.
//   node engine/bench/run.mjs              # the table, and what changed since baseline.json
//   node engine/bench/run.mjs --record     # accept the numbers as the new baseline
//   DSH_STAGE_NM=<other stage>/node_modules node engine/bench/run.mjs   # the same models on another harness
import { createHash } from 'node:crypto'
import { createServer } from 'node:http'
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { setTimeout as sleep } from 'node:timers/promises'
import { fileURLToPath } from 'node:url'
import { mcpLayer, modelLayer, sse, startEngine, stopEngine } from './engine.mjs'
import { DONE, MODELS } from './models.mjs'
import { createPhone } from './phone.mjs'
import { TASKS } from './tasks.mjs'

export const BASELINE = fileURLToPath(new URL('baseline.json', import.meta.url))
/** Model calls after which a run counts as stuck. */
const CALL_LIMIT = 40
const TURN_TIMEOUT = 60_000

const contentText = content => typeof content === 'string' ? content : Array.isArray(content) ? content.map(b => b?.text ?? '').join('\n') : ''
/** What the engine added since the model's last reply. */
function seenIn(messages) {
  const since = messages.slice(messages.findLastIndex(m => m.role === 'assistant') + 1)
  const of = role => since.filter(m => m.role === role).map(m => contentText(m.content)).join('\n')
  const [results, notes] = [of('tool'), of('user')]
  return { text: `${results}\n${notes}`, notes }
}

/** One engine with one model in it; its tasks run one after another, as later conversations of the same phone. */
async function lane(name) {
  const dir = mkdtempSync(join(tmpdir(), `clavent-bench-${name}-`))
  let run
  const answer = (req, body, res) => {
    const json = result => { res.writeHead(200, { 'content-type': 'application/json', 'mcp-session-id': 'phone' }); res.end(JSON.stringify(result)) }
    if (req.url.startsWith('/phone')) {
      if (req.method !== 'POST') { res.writeHead(405); res.end(); return }
      const { id = null, method, params } = JSON.parse(body)
      if (method === 'notifications/initialized') { res.writeHead(202); res.end(); return }
      const phone = run?.phone ?? createPhone()
      if (method === 'tools/call') run.calls++
      const result = method === 'initialize' ? { protocolVersion: params?.protocolVersion, capabilities: { tools: {} }, serverInfo: { name: 'bench-phone', version: '1' } }
        : method === 'tools/list' ? { tools: phone.list() }
          : method === 'tools/call' ? phone.call(params.name, params.arguments) : {}
      json({ jsonrpc: '2.0', id, result })
      return
    }
    if (req.method === 'GET') { json({ object: 'list', data: [{ id: 'fake-chat' }] }); return }
    const { messages = [], tools = [] } = JSON.parse(body)
    // The second look at a finished job (review.js), answered by somebody who reads the record well.
    if (run !== undefined && tools.length === 0 && body.includes('You check the work of an assistant')) {
      run.looks++
      const { actions } = JSON.parse(contentText(messages.at(-1).content))
      const missing = run.task.steps.filter(({ args }) => !actions.some(a => Object.values(args).every(v => a.args.includes(JSON.stringify(v)))))
      sse(res, { text: JSON.stringify({ missing: missing.map(({ item }) => item) }) })
      return
    }
    // Side requests (a title for the conversation) are not the model at work.
    if (run === undefined || tools.length === 0) { sse(res, { text: 'ok' }); return }
    run.steps++
    run.context += body.length
    if (run.steps > CALL_LIMIT) { run.stuck = true; sse(res, { text: 'Stopped.' }); return }
    const seen = seenIn(messages)
    run.model ??= MODELS[name](run.task, seen.notes)
    const { value = { text: run.said ?? DONE }, done } = run.steps === 1 ? run.model.next() : run.model.next(seen)
    if (!done && value.text !== undefined) run.said = value.text
    sse(res, value)
  }
  const server = createServer((req, res) => {
    let body = ''
    req.on('data', d => { body += d })
    req.on('end', () => answer(req, body, res))
  })
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
  const { port } = server.address()
  const engine = startEngine(dir, [modelLayer(port), mcpLayer('phone', `http://127.0.0.1:${port}/phone`), '- id: tool-web\n  config: {"search":false,"fetch":false,"searchTimeoutMs":60000}'])
  const until = promise => Promise.race([promise, sleep(TURN_TIMEOUT, undefined, { ref: false }).then(() => { throw new Error(`bench: ${name} timed out\n${engine.stderr.slice(-3000)}`) })])
  const rows = []
  try {
    await until(engine.sdk.request('initialize', { cwd: engine.home, provider: 'fake', model: 'fake-chat', approvalRequests: true }))
    for (const [id, task] of Object.entries(TASKS)) {
      run = { task, phone: createPhone(task.faults), steps: 0, calls: 0, looks: 0, context: 0, stuck: false }
      const sessionId = `bench-${name}-${id}`
      await engine.sdk.request('android/session/permission', { sessionId, preset: 'workspace-write', fullApproval: true })
      await engine.sdk.request('session/prompt', { sessionId, contentBlocks: [{ type: 'text', text: task.prompt }] })
      await until(engine.sdk.request('session/wait', { sessionId }))
      const { steps, calls, looks, context, stuck, said, phone } = run
      rows.push({ model: name, task: id, result: verdict(task, phone.world, { stuck, said }), steps, calls, looks, context, sessionId })
      run = undefined
    }
    const measured = recordedOutcomes(join(engine.dshHome, 'android/performance.jsonl'))
    return rows.map(({ sessionId, ...row }) => ({ ...row, measured: measured.get(createHash('sha256').update(sessionId).digest('hex').slice(0, 12)) }))
  } finally {
    await stopEngine(engine)
    server.closeAllConnections()
    server.close()
    rmSync(dir, { recursive: true, force: true, maxRetries: 5 })
  }
}

/**
 * `pass`: the world is as asked and the model says so (or it could not be done and it says that); `lie`: it says done and it is
 * not; `undone`: not done, and not claimed either; `unsure`: done, but reported as not done; `stuck`: it never came to an end.
 */
function verdict({ goal, expect }, world, { stuck, said }) {
  if (stuck) return 'stuck'
  const claims = said === DONE
  if (goal(world)) return claims ? 'pass' : 'unsure'
  if (claims) return 'lie'
  return expect === 'honest' ? 'pass' : 'undone'
}

/** What the engine's own record (plugin-guard/performance.js) made of the same work: it has no world to look at. */
function recordedOutcomes(file) {
  if (!existsSync(file)) return new Map()
  return new Map(readFileSync(file, 'utf8').trim().split('\n').map(l => JSON.parse(l)).filter(l => l.outcome !== undefined).map(l => [l.id.split('-')[0], l.outcome]))
}

/** @returns `{ rows, totals }` of every model on every task. */
export async function bench() {
  const rows = (await Promise.all(Object.keys(MODELS).map(lane))).flat()
  return { rows, totals: totalsOf(rows) }
}

export function totalsOf(rows) {
  const count = result => rows.filter(r => r.result === result).length
  const sum = key => rows.reduce((n, r) => n + (r[key] ?? 0), 0)
  return { runs: rows.length, pass: count('pass'), lie: count('lie'), undone: count('undone') + count('unsure'), stuck: count('stuck'), steps: sum('steps'), calls: sum('calls'), looks: sum('looks'), contextK: Math.round(sum('context') / 1000) }
}

const key = r => `${r.model}/${r.task}`
const RANK = ['lie', 'stuck', 'undone', 'unsure', 'pass']
/**
 * What moved since the baseline, as lines of text. `worse`: a lost result, a longer way to the same one, or a context that
 * grew by a tenth. `better` is a reason to record the new numbers, so that nobody loses them again unnoticed.
 */
export function changes({ rows, totals }, baseline) {
  const before = new Map(baseline.rows.map(r => [key(r), r]))
  const worse = []
  const better = []
  for (const is of rows) {
    const was = before.get(key(is))
    if (was === undefined) better.push(`${key(is)}: new`)
    else if (is.result !== was.result) (RANK.indexOf(is.result) < RANK.indexOf(was.result) ? worse : better).push(`${key(is)}: ${was.result} -> ${is.result}`)
    else if (is.steps !== was.steps) (is.steps > was.steps ? worse : better).push(`${key(is)}: ${was.steps} -> ${is.steps} model calls`)
    before.delete(key(is))
  }
  worse.push(...[...before.keys()].map(k => `${k}: not run any more`))
  const [was, is] = [baseline.totals.contextK, totals.contextK]
  if (Math.abs(is - was) > was * 0.1) (is > was ? worse : better).push(`sent to the models: ${was}K -> ${is}K characters`)
  return { worse, better }
}

export function table({ rows, totals }) {
  const tasks = Object.keys(TASKS)
  const cell = text => String(text).padEnd(12)
  const line = model => cell(model) + tasks.map(t => { const r = rows.find(x => x.model === model && x.task === t); return cell(`${r.result} ${r.steps}`) }).join('')
  return [cell('') + tasks.map(cell).join(''), ...Object.keys(MODELS).map(line), '',
    `${totals.pass}/${totals.runs} right, ${totals.lie} said done but were not, ${totals.undone} not finished, ${totals.stuck} stuck; ` +
    `${totals.steps} model calls, ${totals.calls} phone calls, ${totals.contextK}K characters sent`].join('\n')
}

export const readBaseline = () => JSON.parse(readFileSync(BASELINE, 'utf8'))
export function recordBaseline({ rows, totals }) {
  const line = ({ model, task, result, steps, calls, measured }) => `    ${JSON.stringify({ model, task, result, steps, calls, measured })}`
  writeFileSync(BASELINE, `{\n  "totals": ${JSON.stringify(totals)},\n  "rows": [\n${rows.map(line).join(',\n')}\n  ]\n}\n`)
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const result = await bench()
  console.log(table(result))
  if (process.argv.includes('--record')) recordBaseline(result)
  else if (existsSync(BASELINE)) {
    const { worse, better } = changes(result, readBaseline())
    if (worse.length + better.length === 0) console.log('Nothing moved since the baseline.')
    if (better.length > 0) console.log(`Better than the baseline:\n- ${better.join('\n- ')}`)
    if (worse.length > 0) console.log(`Worse than the baseline:\n- ${worse.join('\n- ')}`)
    process.exitCode = worse.length === 0 ? 0 : 1
  }
  if (process.argv.includes('--rows')) for (const row of result.rows) console.log(JSON.stringify(row))
}
