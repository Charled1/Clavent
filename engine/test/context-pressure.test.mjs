import assert from 'node:assert/strict'
import { test } from 'node:test'
import { resolve } from 'node:path'
import { pathToFileURL } from 'node:url'

const nm = process.env.DSH_STAGE_NM ?? 'build/dsh-engine/stage/node_modules'
const { BasicCompactionEngine } = await import(pathToFileURL(resolve(nm, '@deepseek-ai/dsh-compaction-basic/lib/index.js')))

// Same two routes as ContextBudgetTest. Exercise the shipped SDK's pressure check and pruning order
// with synthetic measurements. A successful prune must avoid a paid summarization call.
function fixture() {
  const routes = {
    a: { contextWindow: 131072, reply: 16384, headroomTokens: 16384 },
    b: { contextWindow: 8192, reply: 512, headroomTokens: 1024 },
  }
  let tokens = 0
  let prunes = 0
  const pruner = { pruneSession() { prunes++; tokens = 0 } }
  const ctx = {
    reflect: { provide() {} },
    sessionProjections: { register() {} },
    tokenMeter: { measure: () => ({ totalTokens: tokens }) },
    get: name => name === 'toolResultPruner' ? pruner : undefined,
    llm: {
      resolveModelInfo: async provider => ({
        context: { contextWindow: routes[provider].contextWindow },
        defaultMaxTokens: routes[provider].reply,
      }),
    },
  }
  const engine = new BasicCompactionEngine(ctx, {
    auto: false,
    modelPolicies: Object.entries(routes).map(([provider, route]) => ({
      provider, model: 'chat', headroomTokens: route.headroomTokens, maxTokens: Math.min(route.reply, route.headroomTokens),
    })),
  })
  return async (provider, used) => {
    tokens = used
    const header = { config: { provider, model: 'chat' } }
    await engine.compactPressure({ session: { seq: 0 } }, header, new AbortController().signal, true)
    return prunes
  }
}

test('switching to a smaller route re-prices the same history before the next step', async () => {
  const check = fixture()
  assert.equal(await check('a', 7000), 0)
  assert.equal(await check('b', 7000), 1)
  assert.equal(await check('a', 7000), 1)
})

test('the first step reaching the SDK pressure threshold prunes old tool output', async () => {
  const check = fixture()
  assert.equal(await check('b', 6552), 0)
  assert.equal(await check('b', 6553), 1)
  assert.equal(await check('a', 98303), 1)
  assert.equal(await check('a', 98304), 2)
})
