// claude-phone app-secret guard in plugin-guard (paths.js): the engine's own file tools never read or write the
// phone-mcp token holders. Pure; needs no built stage:  node --test engine/test/paths.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { protectedPathVerdict, protectedRoots, protectedShellVerdict } from '../packages/plugin-guard/paths.js'

const DATA = '/data/user/0/dev.clavent'
const roots = protectedRoots(`${DATA}/shared_prefs:${DATA}/files/rootfs/root/.claude.json`, p => p)
const cwd = `${DATA}/files/home`
const v = (name, args) => protectedPathVerdict(name, args, { cwd, roots, real: p => p })

test('reading proc environ, cmdline or mem of any process is refused', () => {
  for (const p of ['/proc/self/environ', '/proc/1234/environ', '/proc/1234/cmdline', '/proc/self/task/9/mem']) {
    assert.equal(v('read', { file_path: p })?.rule, 'app-secret', p)
  }
})

test('the token prefs and the CLI config are refused, by path, alias, relative path or name', () => {
  assert.ok(v('read', { file_path: `${DATA}/shared_prefs/phone_mcp.xml` }))
  assert.ok(v('read', { file_path: '/data/data/dev.clavent/shared_prefs/phone_mcp.xml' }))
  assert.ok(v('read', { file_path: '../../shared_prefs/approvals.xml' }))
  assert.ok(v('read_image', { file_path: `${DATA}/files/rootfs/root/.claude.json` }))
  assert.ok(v('write', { file_path: `${DATA}/shared_prefs/phone_mcp.xml` }))
  assert.ok(v('edit', { file_path: 'x/phone_mcp.xml' }))
})

test('a search that walks into a secret is refused; one inside HOME is not', () => {
  assert.ok(v('grep', { pattern: 'Bearer', path: DATA }))
  assert.ok(v('grep', { pattern: 'Bearer', path: '/' }))
  assert.ok(v('grep', { pattern: 'x', path: '/proc/self' }))
  assert.ok(v('glob', { pattern: '**/shared_prefs/*', path: DATA + '/files' }))
  assert.equal(v('grep', { pattern: 'environ', path: 'src' }), undefined)
  assert.equal(v('glob', { pattern: '**/*.kt' }), undefined)
  assert.equal(v('read', { file_path: 'notes/todo.md' }), undefined)
})

test('shell text naming a secret is refused', () => {
  assert.ok(protectedShellVerdict('cat /proc/self/environ', roots))
  assert.ok(protectedShellVerdict("cat '/proc/1/cmdline'", roots))
  assert.ok(protectedShellVerdict(`grep -r Bearer ${DATA}/shared_prefs`, roots))
  assert.equal(protectedShellVerdict('echo environment && ls', roots), undefined)
})

test('shell text naming an engine secret env var is refused', () => {
  assert.ok(protectedShellVerdict('echo $DSH_ANDROID_KEY_OPENAI', roots))
  assert.ok(protectedShellVerdict('echo ${DSH_MCP_PHONE_AUTHORIZATION}', roots))
  assert.ok(protectedShellVerdict('echo $MY_CUSTOM_AUTHORIZATION', roots))
  assert.ok(protectedShellVerdict("node -e 'console.log(process.env)'", roots))
  assert.ok(protectedShellVerdict("node -e 'console.log(process.env.DSH_ANDROID_KEY_OPENAI)'", roots))
  assert.equal(protectedShellVerdict("node -e 'console.log(process.env.HOME)'", roots), undefined)
  assert.equal(protectedShellVerdict('echo $HOME', roots), undefined)
})
