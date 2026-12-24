import assert from 'node:assert/strict'
import { mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join, posix, resolve } from 'node:path'
import { test } from 'node:test'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { runInNewContext } from 'node:vm'

const nm = resolve(process.env.DSH_STAGE_NM ?? fileURLToPath(new URL('../../build/dsh-engine/stage/node_modules/', import.meta.url)))
const entry = name => join(nm, name, 'lib/index.js')
const load = name => import(pathToFileURL(entry(name)))

test('tool and command owners follow layer disposal, including shadowed registrations', async () => {
  const { ToolsService } = await load('@deepseek-ai/dsh-tools')
  const { CommandRuntime } = await load('@deepseek-ai/dsh-commands')
  for (const Service of [ToolsService, CommandRuntime]) {
    const cleanups = []
    let removed = 0
    const entries = { insert: () => () => { removed++ } }
    const registry = {
      read: fn => fn(), ownLayer: () => undefined,
      // Dispose the underlying scoped effect directly, as a loader unloading the plugin does.
      layers: { effect: (_, apply) => { cleanups.push(apply({ tools: entries, commands: entries })) } },
    }
    for (const id of ['base', 'child']) {
      registry.ctx = { fiber: { entry: { id } } }
      Service.prototype.register.call(registry, {
        name: 'sample', description: 'sample', handler() {},
        output: { schema: { type: 'object' }, render() {} },
      })
    }
    const owner = () => Service.prototype.ownerOf.call(registry, 'sample')?.entryId
    assert.equal(owner(), 'child')
    cleanups.pop()()
    assert.equal(owner(), 'base')
    cleanups.pop()()
    assert.equal(owner(), undefined)
    assert.equal(removed, 2)
  }
})

test('SQLite persistence creates and reopens a session with the host Node runtime', async t => {
  const { Context } = await load('@deepseek-ai/cordis')
  const persistence = await load('@deepseek-ai/dsh-session-persistence-sqlite')
  const { buildSessionHeader } = await load('@deepseek-ai/dsh-session')
  const root = mkdtempSync(join(tmpdir(), 'dsh-sqlite-'))
  t.after(() => rmSync(root, { recursive: true, force: true, maxRetries: 5 }))
  const ctx = new Context()
  const plugin = ctx.plugin(persistence, { root })
  try {
    await plugin.await()
    const store = ctx.get('sessionPersistence')
    const handle = await store.create(buildSessionHeader('android-smoke'))
    try { await handle.flush() } finally { await handle.close() }
    const reader = await store.open('android-smoke', 'read')
    try {
      assert.equal(reader.header.id, 'android-smoke')
      assert.deepEqual((await reader.read()).events, [])
    } finally { await reader.close() }
  } finally { await plugin.dispose() }
})

test('attachment durability stops at the app directory, tolerates unsupported fsync and retries real failures', async () => {
  // Run the staged private helpers against a simulated Android filesystem, even on Windows.
  const source = readFileSync(entry('@deepseek-ai/dsh-attachment-local'), 'utf8')
  const start = source.indexOf('async function syncDirectory(')
  const end = source.indexOf('\n}', source.indexOf('async function ensureDurableHome(')) + 2
  assert.ok(start >= 0 && end > start)
  const opened = []
  let code
  let closed = 0
  const ensure = runInNewContext(source.slice(start, end) + '\nensureDurableHome', {
    process: { platform: 'android', getuid: () => 12345 },
    ...posix, constants: { O_RDONLY: 0 }, durableHomes: new Set(),
    mkdir: async () => {}, chmod: async () => {},
    stat: async path => ({ uid: path.startsWith('/data/app') ? 12345 : 1000 }),
    open: async path => {
      opened.push(path)
      return {
        sync: async () => { if (code) throw Object.assign(new Error(code), { code }) },
        close: async () => { closed++ },
      }
    },
  })
  for (code of ['EINVAL', 'EROFS', 'ENOTSUP', 'EOPNOTSUPP']) await ensure('/data/app/files/' + code)
  code = 'EIO'
  await assert.rejects(ensure('/data/app/files/retry'), { code })
  code = undefined
  await ensure('/data/app/files/retry')
  assert.deepEqual(opened, [...Array(4).fill(['/data/app/files', '/data/app']).flat(), '/data/app/files', '/data/app/files', '/data/app'])
  assert.equal(closed, opened.length)
})

test('lite image targets pass the installed attachment validator with default and custom limits', () => {
  const lite = readFileSync(entry('@snnh/dsh-llm-service-lite'), 'utf8')
  const local = readFileSync(entry('@deepseek-ai/dsh-attachment-local'), 'utf8')
  const target = runInNewContext('(' + lite.match(/function requestImageTarget\(model, source\) \{[\s\S]*?\n\}/)[0] + ')')
  const validate = runInNewContext(local.slice(local.indexOf('function checkedInteger('), local.indexOf('function descriptor(')) +
    '\nvalidateTarget', { AttachmentError: Error })
  for (const imageMaxBytes of [undefined, 131072]) {
    const request = target({ imageMaxBytes }, { width: 1080, height: 2400 })
    validate(request)
    assert.equal(request.maxImageBytes, imageMaxBytes ?? 2097152)
    assert.equal(request.imageTargetBytes, request.maxImageBytes)
    assert.throws(() => validate({ ...request, maxImageBytes: undefined }), /positive integer/)
  }
})

test('Responses replay requires encrypted reasoning, including for older history', () => {
  const source = readFileSync(entry('@snnh/dsh-llm-service-lite'), 'utf8')
  const fn = source.match(/function encryptedReasoningItem\(entry\) \{[\s\S]*?\n\}/)[0]
  const replay = runInNewContext('(' + fn + ')')
  const entryFor = encrypted => ({ type: 'reasoning', item: JSON.stringify({ type: 'reasoning', id: 'rs_old', encrypted_content: encrypted }) })
  for (const value of [undefined, null, '', 1]) assert.equal(replay(entryFor(value)), undefined)
  assert.equal(replay(entryFor('ciphertext')).id, 'rs_old')
})

test('proxy failures distinguish loopback targets and unrelated IPv6 proxies', async t => {
  const { describeTransportCause } = await load('@snnh/dsh-llm-service-lite')
  for (const key of ['HTTP_PROXY', 'HTTPS_PROXY']) {
    const saved = process.env[key]
    t.after(() => { if (saved === undefined) delete process.env[key]; else process.env[key] = saved })
  }
  process.env.HTTP_PROXY = 'http://127.0.0.1:9000'
  process.env.HTTPS_PROXY = 'http://[2001:db8::1]:9000'
  const refused = address => new TypeError('fetch failed', { cause: Object.assign(new Error('refused'), { code: 'ECONNREFUSED', address, port: 9000 }) })
  assert.match(describeTransportCause(refused('127.0.0.1'), 'http://localhost:9000/v1'), /localhost:9000 at 127\.0\.0\.1:9000/)
  assert.match(describeTransportCause(refused('10.0.0.2'), 'https://example.org/v1'), /example\.org:443 at 10\.0\.0\.2:9000/)
})
