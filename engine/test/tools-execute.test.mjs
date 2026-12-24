// tools/execute retry wiring (plugin-guard/index.js): a phone read whose first attempt fails in
// transit is retried, but a Cordis waterfall `next()` may be called only once per dispatch
// (@deepseek-ai/cordis events.ts: a second call throws "next() called multiple times"). The retry
// therefore re-runs the resolved tool body, never `next()` again. Regression: on device a
// miniapp_kv_get right after a dropped first attempt surfaced "Error: next() called multiple
// times" instead of the value.
//   node --test engine/test/tools-execute.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { apply } from '../packages/plugin-guard/index.js'

const dropped = message => ({ isError: true, content: [{ type: 'text', text: `Error: ${message}` }], error: { message } })
const ok = text => ({ content: [{ type: 'text', text }] })

/** A `next` with Cordis waterfall semantics: one call per dispatch, then it throws. */
function cordisNext(answer) {
  let called = false
  let calls = 0
  return {
    calls: () => calls,
    next: async () => {
      calls++
      if (called) throw new Error('next() called multiple times')
      called = true
      return answer
    },
  }
}

function fakeCtx(definitions) {
  const handlers = new Map()
  const ctx = {
    on(name, fn) { if (!handlers.has(name)) handlers.set(name, []); handlers.get(name).push(fn) },
    get(name) {
      if (name === 'agents') return { list: () => [] }
      return undefined
    },
    tools: { get: name => definitions[name] },
    inject() {},
    effect() {},
    emit() {},
  }
  return { ctx, handlers }
}

const agent = { session: { id: 'chat', header: {} } }
const executeHandler = handlers => handlers.get('tools/execute').at(-1)

function setup(definitions) {
  const { ctx, handlers } = fakeCtx(definitions)
  apply(ctx, { ledgerPath: join(mkdtempSync(join(tmpdir(), 'exec-')), 'budget.json') })
  return executeHandler(handlers)
}

test('a read dropped in transit is retried through the tool body, with next() called once', async () => {
  let bodyCalls = 0
  const handler = setup({
    'mcp__phone__miniapp_kv_get': {
      readOnly: true,
      output: { render: (_args, value) => value.content },
      execute: async () => { bodyCalls++; return { content: [{ type: 'text', text: 'stored-value' }] } },
    },
  })
  const { next, calls } = cordisNext(dropped('fetch failed'))
  const result = await handler({ name: 'mcp__phone__miniapp_kv_get', arguments: { name: 'app', key: 'k' }, agent }, next)
  assert.equal(calls(), 1, 'next() must be called exactly once')
  assert.equal(bodyCalls, 1, 'the retry re-runs the tool body once')
  assert.notEqual(result.isError, true)
  assert.equal(result.content[0].text, 'stored-value')
})

test('a read that keeps dropping returns its own transport failure, never the next() error', async () => {
  let bodyCalls = 0
  const handler = setup({
    'mcp__phone__miniapp_kv_get': {
      readOnly: true,
      output: { render: (_args, value) => value.content },
      execute: async () => { bodyCalls++; throw new Error('fetch failed') },
    },
  })
  const { next, calls } = cordisNext(dropped('fetch failed'))
  const result = await handler({ name: 'mcp__phone__miniapp_kv_get', arguments: { name: 'app', key: 'k' }, agent }, next)
  assert.equal(calls(), 1, 'next() must be called exactly once')
  assert.equal(bodyCalls, 3, 'the body is tried again after each of the three waits')
  assert.equal(result.isError, true)
  assert.match(result.content.at(-1).text, /tried again 3 times/)
  assert.doesNotMatch(JSON.stringify(result), /next\(\) called multiple times/)
})

test('a read that answers first time is returned untouched, body not re-run', async () => {
  let bodyCalls = 0
  const handler = setup({
    'mcp__phone__miniapp_kv_get': {
      readOnly: true,
      output: { render: (_args, value) => value.content },
      execute: async () => { bodyCalls++; return { content: [{ type: 'text', text: 'other' }] } },
    },
  })
  const answer = ok('stored-value')
  const { next, calls } = cordisNext(answer)
  const result = await handler({ name: 'mcp__phone__miniapp_kv_get', arguments: { name: 'app', key: 'k' }, agent }, next)
  assert.equal(result, answer)
  assert.equal(calls(), 1)
  assert.equal(bodyCalls, 0)
})

test('a read with no re-runnable body keeps its first result', async () => {
  const handler = setup({ 'mcp__phone__miniapp_kv_get': { readOnly: true } })
  const answer = dropped('fetch failed')
  const { next, calls } = cordisNext(answer)
  const result = await handler({ name: 'mcp__phone__miniapp_kv_get', arguments: { name: 'app', key: 'k' }, agent }, next)
  assert.equal(result, answer)
  assert.equal(calls(), 1)
})

test('a Cloudflare-blocked web_fetch still becomes CLOUDFLARE_BLOCKED through the single next()', async () => {
  let bodyCalls = 0
  const handler = setup({
    web_fetch: {
      output: { render: (_args, value) => value.content },
      execute: async () => { bodyCalls++; return { content: [{ type: 'text', text: 'other' }] } },
    },
  })
  const answer = { content: [{ type: 'text', text: 'Fetched https://example.com/x (HTTP 403)\nJust a moment...' }] }
  const { next, calls } = cordisNext(answer)
  const result = await handler({ name: 'web_fetch', arguments: { url: 'https://example.com/x' }, agent }, next)
  assert.equal(calls(), 1)
  assert.equal(bodyCalls, 0)
  assert.equal(result.isError, true)
  assert.match(result.content[0].text, /CLOUDFLARE_BLOCKED/)
})

test('a write is never retried, even when the connection drops', async () => {
  let bodyCalls = 0
  const handler = setup({
    'mcp__phone__miniapp_kv_set': {
      readOnly: false,
      output: { render: (_args, value) => value.content },
      execute: async () => { bodyCalls++; return { content: [{ type: 'text', text: 'other' }] } },
    },
  })
  const answer = dropped('fetch failed')
  const { next, calls } = cordisNext(answer)
  const result = await handler({ name: 'mcp__phone__miniapp_kv_set', arguments: { name: 'app', key: 'k', value: 'v' }, agent }, next)
  assert.equal(result, answer)
  assert.equal(calls(), 1)
  assert.equal(bodyCalls, 0)
})

test('cancelling a queued screen action skips its body without blocking the following action', async () => {
  const name = 'mcp__phone__screen_tap'
  const handler = setup({ [name]: { meta: { batchable: false } } })
  const held = Promise.withResolvers()
  const first = handler({ name, agent }, () => held.promise)
  const controller = new AbortController()
  const skipped = cordisNext(ok('stale tap'))
  const pending = handler({ name, agent, signal: controller.signal }, skipped.next)
  const last = handler({ name, agent }, async () => ok('new tap'))
  controller.abort()
  held.resolve(ok('first'))
  await first
  const result = await pending
  assert.equal(skipped.calls(), 0)
  assert.equal(result.isError, true)
  assert.match(result.content[0].text, /cancelled/i)
  assert.deepEqual(await last, ok('new tap'))
})

test('a retry returning a phone error preserves the error and never retries a tool-level failure', async () => {
  const name = 'mcp__phone__screen_read'
  let attempts = 0
  const failure = { ...dropped('network error'), _meta: { effect: 'NEEDS_USER' } }
  const handler = setup({ [name]: { readOnly: true, execute: async () => { attempts++; return failure } } })
  const result = await handler({ name, agent }, async () => dropped('fetch failed'))
  assert.equal(result.isError, true)
  assert.deepEqual(result.content, failure.content)
  assert.equal(result._meta.effect, 'NEEDS_USER')
  assert.equal(attempts, 1)
})
