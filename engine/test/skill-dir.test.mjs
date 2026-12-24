// E9 skill lifecycle (plugin-guard/paths.js): the engine's file tools never write a skill straight into a skill
// folder; the model proposes it (phone skill_propose) and the user activates it.  node --test engine/test/skill-dir.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { skillDirVerdict, skillRoots } from '../packages/plugin-guard/paths.js'

const DATA = '/data/user/0/dev.clavent'
const roots = skillRoots({ HOME: `${DATA}/files/home`, DSH_HOME: `${DATA}/files/dsh-home` }, p => p)
const cwd = `${DATA}/files/home`
const v = (name, args) => skillDirVerdict(name, args, { cwd, roots, real: p => p })

test('writing or editing inside any skill folder is refused, by path, alias or relative path', () => {
  for (const p of [
    `${DATA}/files/home/.dsh/skills/x/SKILL.md`,
    `${DATA}/files/home/.agents/skills/x/SKILL.md`,
    `${DATA}/files/dsh-home/skills/x/SKILL.md`,
    `${DATA}/files/dsh-home/skills-disabled/x/SKILL.md`,
    '/data/data/dev.clavent/files/home/.dsh/skills/x/run.sh',
    '.dsh/skills/x/SKILL.md',
  ]) {
    assert.equal(v('write', { file_path: p })?.rule, 'skill-dir', p)
    assert.equal(v('edit', { file_path: p })?.rule, 'skill-dir', p)
  }
})

test('the refusal points the model at skill_propose', () => {
  assert.match(v('write', { file_path: '.dsh/skills/x/SKILL.md' }).instead, /skill_propose/)
})

test('reading skills and writing elsewhere in HOME stay allowed', () => {
  assert.equal(v('read', { file_path: '.dsh/skills/x/SKILL.md' }), undefined)
  assert.equal(v('write', { file_path: 'notes/skills.md' }), undefined)
  assert.equal(v('write', { file_path: `${DATA}/files/home/.dsh/skillset/x` }), undefined)
})

test('plugin-guard refuses the write as skill-dir and tells the model to propose instead, not to give up', async () => {
  const { apply } = await import('../packages/plugin-guard/index.js')
  const { mkdtempSync } = await import('node:fs')
  const { tmpdir } = await import('node:os')
  const { join } = await import('node:path')
  const tmp = mkdtempSync(join(tmpdir(), 'skillhome-'))
  const home = `${DATA}/files/home`
  const saved = process.env.HOME
  process.env.HOME = home
  const handlers = new Map()
  const ctx = {
    on(name, fn) { if (!handlers.has(name)) handlers.set(name, []); handlers.get(name).push(fn) },
    get(name) { return name === 'agents' ? { list: () => [] } : undefined },
    tools: {}, inject() {}, effect() {}, emit() {},
  }
  try {
    apply(ctx, { ledgerPath: join(tmp, 'budget.json') })
  } finally {
    process.env.HOME = saved
  }
  const pre = handlers.get('tools/pre-execute').at(-1)
  const r = await pre({ name: 'write', arguments: { file_path: `${home}/.dsh/skills/x/SKILL.md`, content: 'x' }, agent: { session: { id: 's', header: {} } } }, async () => ({ kind: 'allow' }))
  assert.equal(r.kind, 'deny')
  assert.match(r.reason, /rule: skill-dir/)
  assert.match(r.reason, /skill_propose/)
  assert.doesNotMatch(r.reason, /work around it with another command or tool/)
})
