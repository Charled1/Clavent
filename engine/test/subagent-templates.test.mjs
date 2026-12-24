// Stitch 42: subagent templates (android-subagent-templates). A child the model starts with an
// agent_preset gets that template's instructions as a prompt section and loses every tool its
// allow-list leaves out (restrict + guard backstop); a child without a preset is untouched.
//   node --test engine/test/subagent-templates.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { apply, normalizeTemplates, isAllowed, isChainAllowed, templateChainOf, templateSection } from '../packages/plugin-guard/subagent-templates.js'

const BUDGET = {
  id: 'budget-analyst', name: 'Budget analyst', description: 'Analyses spending',
  instructions: 'Analyse the budget. Do not edit records.',
  allowedTools: ['budget_status', 'budget_balance'],
}
const OPEN = { id: 'open', name: 'Open', description: '', instructions: 'Anything goes.', allowedTools: [] }
const NAMES = ['read', 'bash', 'send_message', 'load_tools', 'mcp__phone__budget_status', 'mcp__phone__budget_add', 'mcp__phone__screen_tap']

test('normalizeTemplates keeps valid templates and drops bad or duplicate ids', () => {
  const out = normalizeTemplates([
    BUDGET,
    { ...BUDGET, name: 'Copy' },
    { id: 'Bad Id!', name: 'x', instructions: 'y', allowedTools: [] },
    { id: '', name: 'x', instructions: 'y', allowedTools: [] },
    { id: 'no-name', name: ' ', instructions: 'y', allowedTools: [] },
    { id: 'no-instructions', name: 'x', instructions: ' ', allowedTools: [] },
    'not-an-object',
    null,
  ])
  assert.deepEqual(out.map(t => t.id), ['budget-analyst'])
  assert.deepEqual(out[0].allowedTools, ['budget_status', 'budget_balance'])
})

test('normalizeTemplates bounds sizes and dedupes tools', () => {
  const out = normalizeTemplates([{ id: 'x', name: 'X', description: 'D'.repeat(999), instructions: 'I'.repeat(99999), allowedTools: ['a', 'a', 7, 'b'.repeat(100)] }])
  assert.equal(out[0].description.length, 240)
  assert.equal(out[0].instructions.length, 8000)
  assert.deepEqual(out[0].allowedTools, ['a'])
})

test('a bare phone tool id allows its mcp__phone__ name; the baseline always passes', () => {
  const t = { allowedTools: ['budget_status'] }
  assert.equal(isAllowed('mcp__phone__budget_status', t), true)
  assert.equal(isAllowed('budget_status', t), true)
  assert.equal(isAllowed('mcp__phone__budget_add', t), false)
  assert.equal(isAllowed('send_message', t), true)
  assert.equal(isAllowed('load_tools', t), true)
  assert.equal(isAllowed('bash', t), false)
})

test('an empty allow-list means no restriction', () => {
  assert.equal(isAllowed('bash', OPEN), true)
  assert.equal(isAllowed('mcp__phone__screen_tap', OPEN), true)
})

test('the section carries the template name, instructions and the tool limit', () => {
  const s = templateSection(normalizeTemplates([BUDGET])[0])
  assert.match(s, /Budget analyst/)
  assert.match(s, /Do not edit records\./)
  assert.match(s, /budget_status/)
  assert.doesNotMatch(templateSection(normalizeTemplates([OPEN])[0]), /Only these tools/)
})

function fakeCtx() {
  const handlers = {}
  const guards = []
  const ctx = {
    on: (event, fn) => { handlers[event] = fn },
    tools: {
      restrictableNames: () => new Set(NAMES),
      guard: fn => guards.push(fn),
    },
    get: () => undefined,
  }
  return { ctx, handlers, guards }
}

function fakeAgent(preset) {
  const restricted = []
  const sections = []
  const agent = {
    session: { header: preset === undefined ? {} : { agentPreset: preset } },
    ctx: {
      tools: { restrict: arg => { restricted.push(arg); return () => {} } },
      systemPrompt: { section: s => { sections.push(s); return () => {} } },
    },
  }
  return { agent, restricted, sections }
}

test('a templated child gets its instructions section and a deny list of everything else', () => {
  const { ctx, handlers } = fakeCtx()
  apply(ctx, { templates: [BUDGET, OPEN] })
  const { agent, restricted, sections } = fakeAgent('budget-analyst')
  handlers['agent/created']({ agent })
  assert.equal(sections.length, 1)
  assert.match(sections[0].text, /Do not edit records\./)
  assert.equal(restricted.length, 1)
  assert.deepEqual(restricted[0].deny, ['bash', 'mcp__phone__budget_add', 'mcp__phone__screen_tap', 'read'])
})

test('a child with no preset, an unknown preset or an open template is left alone', () => {
  const { ctx, handlers } = fakeCtx()
  apply(ctx, { templates: [BUDGET, OPEN] })
  for (const preset of [undefined, 'nope', 'open']) {
    const { agent, restricted, sections } = fakeAgent(preset)
    handlers['agent/created']({ agent })
    assert.deepEqual(restricted, [], `preset ${preset}`)
    assert.deepEqual(sections.length === 0 || preset === 'open', true)
  }
})

test('the guard refuses a denied tool for a templated child only', () => {
  const { ctx, handlers, guards } = fakeCtx()
  apply(ctx, { templates: [BUDGET] })
  const { agent } = fakeAgent('budget-analyst')
  handlers['agent/created']({ agent })
  assert.equal(guards.length, 1)
  assert.match(guards[0]({ agent, name: 'mcp__phone__budget_add' }), /budget_add/)
  assert.equal(guards[0]({ agent, name: 'mcp__phone__budget_status' }), undefined)
  const plain = fakeAgent(undefined).agent
  assert.equal(guards[0]({ agent: plain, name: 'mcp__phone__budget_add' }), undefined)
})

test('the chain intersects: a tool denied by any ancestor template is denied', () => {
  const templates = new Map(normalizeTemplates([BUDGET, OPEN]).map(t => [t.id, t]))
  const agentOf = (id, header) => ({ session: { id, header } })
  const root = agentOf('ROOT', {})
  const parent = agentOf('P', { agentPreset: 'budget-analyst', parentSession: 'ROOT' })
  const child = agentOf('K', { agentPreset: 'open', parentSession: 'P' })
  const plain = agentOf('Q', { parentSession: 'P' })
  const known = [root, parent, child, plain]
  const chain = templateChainOf(child, known, templates)
  assert.deepEqual(chain.map(t => t.id), ['open', 'budget-analyst'])
  assert.equal(isChainAllowed(chain, 'mcp__phone__budget_status'), true)
  assert.equal(isChainAllowed(chain, 'mcp__phone__budget_add'), false)
  assert.equal(isChainAllowed(chain, 'bash'), false)
  // A preset-less child still inherits the parent restriction.
  assert.deepEqual(templateChainOf(plain, known, templates).map(t => t.id), ['budget-analyst'])
  // The root and unknown agents have no chain.
  assert.deepEqual(templateChainOf(root, known, templates), [])
  assert.deepEqual(templateChainOf({ session: { header: {} } }, [], templates), [])
})

test('a child is restricted by its parent template even when its own preset is open or absent', () => {
  const { ctx, handlers, guards } = fakeCtx()
  apply(ctx, { templates: [BUDGET, OPEN] })
  const agentOf = (id, header) => {
    const f = fakeAgent(header.agentPreset)
    f.agent.session = { id, header }
    return f
  }
  const root = agentOf('ROOT', {})
  const parent = agentOf('P', { agentPreset: 'budget-analyst', parentSession: 'ROOT' })
  const openChild = agentOf('K', { agentPreset: 'open', parentSession: 'P' })
  const plainChild = agentOf('Q', { parentSession: 'P' })
  const known = [root.agent, parent.agent, openChild.agent, plainChild.agent]
  ctx.get = () => ({ list: () => known })
  handlers['agent/created']({ agent: parent.agent })
  handlers['agent/created']({ agent: openChild.agent })
  handlers['agent/created']({ agent: plainChild.agent })
  const deny = ['bash', 'mcp__phone__budget_add', 'mcp__phone__screen_tap', 'read']
  assert.deepEqual(openChild.restricted.map(r => r.deny), [deny])
  assert.deepEqual(plainChild.restricted.map(r => r.deny), [deny])
  assert.equal(plainChild.sections.length, 0)
  assert.match(guards[0]({ agent: openChild.agent, name: 'mcp__phone__budget_add' }), /not available/)
  assert.equal(guards[0]({ agent: openChild.agent, name: 'mcp__phone__budget_status' }), undefined)
  assert.match(guards[0]({ agent: plainChild.agent, name: 'bash' }), /not available/)
  assert.equal(guards[0]({ agent: root.agent, name: 'bash' }), undefined)
})

test('the assemble hook drops guidance sections of denied tools', async () => {
  const { ctx, handlers } = fakeCtx()
  apply(ctx, { templates: [BUDGET] })
  const { agent } = fakeAgent('budget-analyst')
  handlers['agent/created']({ agent })
  const hook = handlers['system-prompt/assemble']
  assert.equal(typeof hook, 'function')
  const assembly = { sections: [{ name: 'tool:bash' }, { name: 'tool:budget_status' }, { name: 'other' }] }
  const out = await hook(assembly, { agent }, async () => assembly)
  assert.deepEqual(out.sections.map(s => s.name), ['tool:budget_status', 'other'])
})
