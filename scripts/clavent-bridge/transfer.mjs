// The paired PC is the only writer. Receipts, ownership and revisions commit in one rename.
import { existsSync, readFileSync, renameSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { createHash, randomUUID } from 'node:crypto'

export const transferTools = [
  ['bridge_submit', 'Run a local word count on supplied text. Retry with the same request ID after disconnect.', ['id', 'text']],
  ['bridge_status', 'Get the stored receipt or workspace versions by ID.', ['id']],
  ['bridge_claim', 'Claim a new checkpoint, or transfer your current one by expected revision and owner.', ['id', 'request', 'owner', 'revision']],
  ['bridge_checkpoint', 'Append a checkpoint as current owner only. Keep request ID stable when retrying.', ['id', 'request', 'owner', 'revision', 'text']],
  ['bridge_version', 'Save a text document version. A stale base creates a conflict, never overwrites. Restore a chosen version with restore.', ['id', 'request', 'revision']],
].map(([name, description, required]) => ({
  name, description,
  inputSchema: { type: 'object', required, additionalProperties: false, properties: Object.fromEntries(
    [...new Set([...required, ...(name === 'bridge_claim' ? ['next'] : name === 'bridge_version' ? ['restore', 'text'] : [])])]
      .map(key => [key, ['revision', 'restore'].includes(key) ? { type: 'integer', minimum: 0 } : { type: 'string' }])) },
  annotations: { readOnlyHint: name === 'bridge_status' },
}))

const valid = value => typeof value === 'string' && /^[a-zA-Z0-9_-]{1,80}$/.test(value)
const check = (condition, reason) => { if (!condition) throw new Error(reason) }

export function transfer(dir, name, args) {
  const spec = transferTools.find(tool => tool.name === name)
  check(spec && valid(args.id), 'Invalid operation or ID')
  const file = join(dir, 'transfer-' + args.id + '.json')
  const state = existsSync(file) ? JSON.parse(readFileSync(file, 'utf8')) : null
  if (name === 'bridge_status') return state?.receipt ?? state ?? { status: 'pending' }
  const digest = createHash('sha256').update(JSON.stringify([name, Object.entries(args).sort(([a], [b]) => a.localeCompare(b))])).digest('hex')
  const commit = (next, result) => {
    const temp = file + '.' + randomUUID()
    writeFileSync(temp, JSON.stringify(next), { mode: 0o600, flush: true })
    renameSync(temp, file)
    return result
  }
  const text = args.text
  const validText = typeof text === 'string' && Buffer.byteLength(text) <= 16384
  if (name === 'bridge_submit') {
    check(validText && (!state || state.digest === digest), 'Invalid content or reused ID')
    if (state) return state.receipt
    const receipt = { id: args.id, status: 'completed', words: text.match(/\S+/gu)?.length ?? 0 }
    return commit({ digest, receipt }, receipt)
  }
  const kind = name === 'bridge_version' ? 'document' : 'handoff'
  check(valid(args.request) && (!state || state.kind === kind), 'Invalid request or record type')
  const record = state ?? { kind, revision: 0, head: 0, history: [] }
  const previous = record.history.find(item => item.request === args.request)
  if (previous) {
    check(previous.digest === digest, 'Request ID conflict')
    return previous.receipt
  }
  check(record.history.length < 64, 'History full. Export before starting another record.')
  check(Number.isInteger(args.revision) && args.revision >= 0 && args.revision <= record.revision, 'Invalid revision')
  const revision = record.revision + 1
  let body = text
  let conflict = false
  if (kind === 'handoff') {
    check(args.revision === record.revision && valid(args.owner), 'Stale ownership revision')
    check(record.owner === args.owner || (!state && name === 'bridge_claim'), 'Not the owner')
    if (name === 'bridge_claim') {
      check(args.next === undefined || valid(args.next), 'Invalid next owner')
      record.owner = args.next ?? args.owner
      body = undefined
    } else check(validText, 'Invalid checkpoint')
  } else {
    if (args.restore !== undefined) {
      check(args.revision === record.head && text === undefined, 'Restore needs the current head and no text')
      body = record.history.find(item => item.receipt.revision === args.restore)?.body
      check(typeof body === 'string', 'Unknown version')
    } else check(validText, 'Invalid document')
    conflict = args.revision !== record.head
  }
  if (!conflict) record.head = revision
  record.revision = revision
  const receipt = { revision, head: record.head, conflict, ...(record.owner ? { owner: record.owner } : {}) }
  record.history.push({ request: args.request, digest, base: args.revision, body, receipt })
  return commit(record, receipt)
}
