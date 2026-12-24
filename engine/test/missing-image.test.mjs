import assert from 'node:assert/strict'
import { test } from 'node:test'
import { pathToFileURL } from 'node:url'
import { resolve } from 'node:path'

const nm = process.env.DSH_STAGE_NM ?? 'build/dsh-engine/stage/node_modules'
const { ConcurrencyLimiter, OwcProfilesAdapter, resolveProfiles } = await import(
  pathToFileURL(resolve(nm, '@snnh/dsh-llm-service-lite/lib/index.js')))

const id = (digit) => `sha256:${digit.repeat(64)}`
const image = (digit, name) => ({
  type: 'image',
  attachment: { attachmentId: id(digit), name, mediaType: 'image/png', width: 8, height: 8, bytes: 3 },
})

/** The store after a move that brought the chats but not the pictures: only `kept` is there. */
const store = (kept, failure) => ({
  async readImageRequest(ref) {
    if (ref.attachmentId === kept) return { data: new Uint8Array([1, 2, 3]), bytes: 3, mediaType: 'image/png', width: 8, height: 8 }
    throw Object.assign(new Error('Attachment object is missing.'), { code: failure })
  },
})

async function bodySent(t, interfaceType, failure = 'ATTACHMENT_NOT_FOUND') {
  const bodies = []
  t.mock.method(globalThis, 'fetch', async (_url, init) => {
    bodies.push(String(init.body))
    return Response.json({ error: { message: 'stop here' } }, { status: 400 })
  })
  const profiles = resolveProfiles({
    p: { interfaceType, baseURL: 'https://example.org/v1', models: [{ id: 'm', capabilities: { modalities: ['text', 'image'] }, modalities: ['text', 'image'] }] },
  })
  const adapter = new OwcProfilesAdapter({
    profiles: () => profiles,
    limiter: () => new ConcurrencyLimiter(1),
    resolveApiKey: async () => 'k'.repeat(24),
    resolveAttachments: () => store(id('b'), failure),
  })
  const messages = [
    { id: '1', role: 'user', content: [{ type: 'text', text: 'old question' }, image('a', 'old.png'), image('b', 'here.png')], source: { type: 'user' } },
    { id: '2', role: 'user', content: [{ type: 'text', text: 'new question' }], source: { type: 'user' } },
  ]
  let error
  try {
    for await (const _ of adapter.stream({ provider: 'p', model: 'm', messages, tools: [] })) { /* the reply is not the point */ }
  } catch (e) {
    error = e
  }
  return { bodies, error }
}

for (const type of ['openai-chat-completions', 'anthropic-messages', 'openai-responses']) {
  test(`${type}: a picture that is gone does not lock the chat`, async t => {
    const { bodies, error } = await bodySent(t, type)
    assert.equal(bodies.length, 1, error?.message)
    assert.match(bodies[0], /new question/)
    assert.match(bodies[0], /no longer on this device; aaaaaaaa/)
    assert.match(bodies[0], /AQID/, 'the picture that is still there goes as before')
  })
}

test('any other trouble with a picture still stops the request', async t => {
  const { bodies, error } = await bodySent(t, 'openai-chat-completions', 'ATTACHMENT_CORRUPT')
  assert.equal(bodies.length, 0)
  assert.match(error.message, /missing|failed/)
})
