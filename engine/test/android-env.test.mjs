// claude-phone finding F1 (preload half): engine secrets (DSH_ANDROID_KEY_*, *_AUTHORIZATION) live in the
// engine process environment, but children the engine spawns (the bash tool's shell, scripts the model
// runs) must not inherit them. android-env.cjs strips secret-named variables from every spawned child's
// environment while in-process reads keep working (the LLM/MCP clients read process.env themselves).
//   node --test engine/test/android-env.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { createRequire } from 'node:module'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'

// Capture the real spawn before requiring the preload (requiring it patches this process too).
const realSpawnSync = spawnSync
const require = createRequire(import.meta.url)
const preload = join(fileURLToPath(new URL('../packages/bundle-android', import.meta.url)), 'android-env.cjs')
const { isSecretEnvName, sanitizeEnv } = require(preload)

test('secret env names are recognised', () => {
  assert.equal(isSecretEnvName('DSH_ANDROID_KEY_OPENAI'), true)
  assert.equal(isSecretEnvName('DSH_ANDROID_KEY'), true)
  assert.equal(isSecretEnvName('DSH_MCP_PHONE_AUTHORIZATION'), true)
  assert.equal(isSecretEnvName('DSH_MCP_DOCS_AUTHORIZATION'), true)
  assert.equal(isSecretEnvName('MY_CUSTOM_AUTHORIZATION'), true)
  assert.equal(isSecretEnvName('HOME'), false)
  assert.equal(isSecretEnvName('DSH_HOME'), false)
  assert.equal(isSecretEnvName('DSH_ANDROID_TZ'), false)
  assert.equal(isSecretEnvName('PATH'), false)
})

test('sanitizeEnv drops secrets and keeps the rest', () => {
  const out = sanitizeEnv({ HOME: '/home/user', DSH_ANDROID_KEY_OPENAI: 'sekret', DSH_MCP_PHONE_AUTHORIZATION: 'Bearer x', KEEP_ME: 'yes' })
  assert.deepEqual(out, { HOME: '/home/user', KEEP_ME: 'yes' })
})

test('spawned children do not inherit secrets but the engine process still reads them', () => {
  // Fresh node with the preload, like the app starts the engine: secrets set in its environment.
  const script = `
    process.env.DSH_ANDROID_KEY_TEST = 'sekret'
    process.env.DSH_MCP_PHONE_AUTHORIZATION = 'Bearer tok'
    process.env.KEEP_ME = 'yes'
    const cp = require('node:child_process')
    const grandchild = 'console.log(JSON.stringify([process.env.DSH_ANDROID_KEY_TEST ?? null, process.env.DSH_MCP_PHONE_AUTHORIZATION ?? null, process.env.KEEP_ME ?? null]))'
    const viaSpawn = cp.spawnSync(process.execPath, ['-e', grandchild], { encoding: 'utf8' }).stdout.trim()
    const viaExecFile = cp.execFileSync(process.execPath, ['-e', grandchild], { encoding: 'utf8' }).trim()
    const viaExecFileNoOpts = cp.execFileSync(process.execPath, ['-e', grandchild], { encoding: 'utf8' }).trim()
    console.log(JSON.stringify({
      inProcess: process.env.DSH_ANDROID_KEY_TEST,
      viaSpawn: JSON.parse(viaSpawn),
      viaExecFile: JSON.parse(viaExecFile),
      viaExecFileNoOpts: JSON.parse(viaExecFileNoOpts),
    }))
  `
  const r = realSpawnSync(process.execPath, ['--require', preload, '-e', script], { encoding: 'utf8' })
  assert.equal(r.status, 0, r.stderr)
  const { inProcess, viaSpawn, viaExecFile, viaExecFileNoOpts } = JSON.parse(r.stdout.trim())
  assert.equal(inProcess, 'sekret')
  assert.deepEqual(viaSpawn, [null, null, 'yes'])
  assert.deepEqual(viaExecFile, [null, null, 'yes'])
  assert.deepEqual(viaExecFileNoOpts, [null, null, 'yes'])
})
