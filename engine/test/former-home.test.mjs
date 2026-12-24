// Chats of the old package name open under the new one (former-home.mjs), read back by dsh's own storage.
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join, resolve } from 'node:path'
import test from 'node:test'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { zstdCompressSync, zstdDecompressSync } from 'node:zlib'
import { moveFormerSessions } from '../packages/bundle-android/former-home.mjs'

const OLD = '--data-user-0-dev.claudephone-files-home--', NEW = '--data-user-0-dev.clavent-files-home--'
const header = '{"id":"s1","cwd":"/data/user/0/dev.claudephone/files/home"}\n'
const rows = ['{"text":"İşte /data/data/dev.claudephone/files/home/a.txt"}\n', '{"text":"dev.claudephone kaldırıldı"}\n']

function home(t, id = 's1') {
  const dir = mkdtempSync(join(tmpdir(), 'former-home-'))
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  mkdirSync(join(dir, 'sessions', OLD, id), { recursive: true })
  return dir
}

test('a compressed chat of several frames moves with its folder and its paths', t => {
  const dir = home(t)
  writeFileSync(join(dir, 'sessions', OLD, 's1', 'session.jsonl.zstd'), Buffer.concat([header, ...rows].map(x => zstdCompressSync(Buffer.from(x)))))
  assert.equal(moveFormerSessions(dir, 'dev.clavent'), 1)
  assert.ok(!existsSync(join(dir, 'sessions', OLD)))
  const text = zstdDecompressSync(readFileSync(join(dir, 'sessions', NEW, 's1', 'session.jsonl.zstd'))).toString()
  assert.equal(text, header.replace('claudephone', 'clavent') + rows[0].replace('claudephone', 'clavent') + rows[1])
  assert.deepEqual(readdirSync(join(dir, 'sessions', NEW, 's1')), ['session.jsonl.zstd'])
  assert.equal(moveFormerSessions(dir, 'dev.clavent'), 0)
})

test('a broken chat stays where it is and the others move; a chat already there is not overwritten', t => {
  const dir = home(t, 'bad')
  writeFileSync(join(dir, 'sessions', OLD, 'bad', 'session.jsonl.zstd'), 'not zstd')
  for (const id of ['good', 'taken']) {
    mkdirSync(join(dir, 'sessions', OLD, id))
    writeFileSync(join(dir, 'sessions', OLD, id, 'session.jsonl'), header)
  }
  mkdirSync(join(dir, 'sessions', NEW, 'taken'), { recursive: true })
  const said = []
  assert.equal(moveFormerSessions(dir, 'dev.clavent', line => said.push(line)), 1)
  assert.deepEqual(readdirSync(join(dir, 'sessions', OLD)).sort(), ['bad', 'taken'])
  assert.equal(said.length, 1)
  assert.match(readFileSync(join(dir, 'sessions', NEW, 'good', 'session.jsonl'), 'utf8'), /dev\.clavent/)
})

test('the old app itself and a home without chats are left alone', t => {
  const dir = home(t)
  assert.equal(moveFormerSessions(dir, 'dev.claudephone'), 0)
  assert.equal(moveFormerSessions(join(dir, 'none'), 'dev.clavent'), 0)
  assert.equal(moveFormerSessions(dir), 0)
  assert.ok(existsSync(join(dir, 'sessions', OLD, 's1')))
})

// The staged engine itself decides whether a moved chat is sound: it refuses a log whose folder and header disagree.
const nm = resolve(process.env.DSH_STAGE_NM ?? fileURLToPath(new URL('../../build/dsh-engine/stage/node_modules/', import.meta.url)))
test('dsh opens a moved chat and reads its events', { skip: !existsSync(nm) && 'no staged engine' }, async t => {
  const load = file => import(pathToFileURL(join(nm, '@deepseek-ai', file)).href)
  const { Context } = await load('cordis/lib/index.js')
  const { JsonlSessionPersistence } = await load('dsh-session-persistence-jsonl/lib/index.js')
  const dir = home(t), root = join(dir, 'sessions')
  rmSync(root, { recursive: true })
  const old = await new JsonlSessionPersistence(new Context(), { root }).create({ id: 's-1', cwd: '/data/user/0/dev.claudephone/files/home', version: 4, createdAt: 1, isSeeded: false, delegationDepth: 0 }, {})
  const title = seq => ({ seq, time: 2, type: 'session/title', data: { title: `${seq} /data/user/0/dev.claudephone/files`, source: { kind: 'user' }, messageSeqs: [] } })
  await old.append([title(0)])
  await old.flush()
  await old.append([title(1)])
  await old.close()
  assert.equal(moveFormerSessions(dir, 'dev.clavent'), 1)
  const moved = await new JsonlSessionPersistence(new Context(), { root }).open('s-1', 'read', {})
  assert.equal(moved.header.cwd, '/data/user/0/dev.clavent/files/home')
  const read = await moved.read()
  assert.deepEqual((read.events ?? read).map(e => e.data.title), ['0 /data/user/0/dev.clavent/files', '1 /data/user/0/dev.clavent/files'])
  await moved.close()
})
