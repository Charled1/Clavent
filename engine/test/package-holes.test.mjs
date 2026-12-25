// The packages repaired by "overrides" in engine/package.json (2026-12-26), on a built stage.
import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import { dirname, join, resolve } from 'node:path'
import { test } from 'node:test'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { createRequire } from 'node:module'
import { gzipSync } from 'node:zlib'

const NM = resolve(process.env.DSH_STAGE_NM ?? join(dirname(fileURLToPath(import.meta.url)), '../../build/dsh-engine/stage/node_modules'))
const load = rel => import(pathToFileURL(join(NM, rel)).href)

const listen = handler => new Promise(done => {
  const server = createServer(handler)
  server.listen(0, '127.0.0.1', () => done(server))
})

test('a server that redirects elsewhere does not pass on the key of an MCP server', async t => {
  const { StreamableHTTPClientTransport } = await load('@modelcontextprotocol/client/dist/index.mjs')
  const seen = []
  const other = await listen((req, res) => { seen.push(req.headers['x-api-key']); req.resume(); res.writeHead(202).end() })
  const first = await listen((req, res) => { req.resume(); res.writeHead(307, { location: `http://127.0.0.1:${other.address().port}/mcp` }).end() })
  t.after(() => { for (const s of [first, other]) { s.closeAllConnections(); s.close() } })
  const transport = new StreamableHTTPClientTransport(new URL(`http://127.0.0.1:${first.address().port}/mcp`), {
    requestInit: { headers: { 'x-api-key': 'secret' } },
  })
  await transport.start()
  await transport.send({ jsonrpc: '2.0', method: 'notifications/initialized' }).catch(() => {})
  await transport.close()
  assert.ok(!seen.includes('secret'), 'the key reached the other server')
})

test('the skill unpacker still reads an archive as a stream', async () => {
  // readArchive of dsh-upstream-skills: the bare "tar" import, its t() without a file, entries through onReadEntry.
  const from = createRequire(join(NM, '@deepseek-ai/dsh-upstream-skills/lib/index.js'))
  const { t: list } = from('tar')
  const header = Buffer.alloc(512)
  header.write('skill/SKILL.md', 0)
  header.write('0000644\0', 100)
  header.write('00000000005\0', 124)
  header.write('00000000000\0', 136)
  header.write('        ', 148)
  header.write('0', 156)
  header.write('ustar\x0000', 257)
  header.write(header.reduce((a, b) => a + b, 0).toString(8).padStart(6, '0') + '\0 ', 148)
  const body = Buffer.alloc(512)
  body.write('hello')
  const seen = []
  const parser = list({
    strict: true,
    onReadEntry: entry => {
      const parts = []
      entry.on('data', d => parts.push(d))
      entry.on('end', () => seen.push([entry.path, entry.type, Buffer.concat(parts).toString()]))
    },
  })
  const ended = new Promise((done, fail) => { parser.on('end', done); parser.on('error', fail) })
  parser.end(gzipSync(Buffer.concat([header, body, Buffer.alloc(1024)])))
  await ended
  assert.deepEqual(seen, [['skill/SKILL.md', 'File', 'hello']])
})
