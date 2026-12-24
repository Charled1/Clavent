import assert from 'node:assert/strict'
import { test } from 'node:test'
import { pathToFileURL } from 'node:url'
import { resolve } from 'node:path'

const nm = process.env.DSH_STAGE_NM ?? 'build/dsh-engine/stage/node_modules'
const { discoverEndpointModels } = await import(pathToFileURL(resolve(nm, '@snnh/dsh-llm-service-lite/lib/index.js')))

test('discovery preserves prefixes and retries only a versioned 404', async t => {
  const paths = []
  t.mock.method(globalThis, 'fetch', async url => {
    const path = new URL(url).pathname
    paths.push(path)
    return Response.json({ data: [{ id: 'hydrojen' }] }, { status: path === '/api/v1/models' ? 404 : 200 })
  })
  for (const prefix of ['', '/openai/v1', '/v1', '/api/v1']) {
    await discoverEndpointModels('https://example.org' + prefix + '/')
  }
  assert.deepEqual(paths, ['/models', '/openai/v1/models', '/v1/models', '/api/v1/models', '/api/models'])
})

test('authorization failures do not trigger a second listing request', async t => {
  const request = t.mock.method(globalThis, 'fetch', async () => Response.json({}, { status: 401 }))
  await assert.rejects(discoverEndpointModels('https://example.org/v1'), /401/)
  assert.equal(request.mock.callCount(), 1)
})
