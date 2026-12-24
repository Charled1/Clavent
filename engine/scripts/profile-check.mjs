// claude-phone: checks on the composed `android` profile (dsh --dump-config) that keep every writer
// gated. Used by build-engine.mjs (verify step) and engine/test/approval-args.test.mjs.
//  - android-guard (@dsh-android/plugin-guard: hardline, approvals) is mounted and not disabled;
//  - tool-fs keeps `applyPatch: false` (apply_patch is a writer plugin-guard does not name by default);
//  - no terminal_* (dsh-tool-terminal) or str_replace_editor row is mounted, so a dsh upgrade cannot
//    silently add an ungated writer. A row counts as mounted unless it is `disabled: true` (a `!!js`
//    condition may be false at runtime).
import { execFileSync } from 'node:child_process'
import { mkdirSync } from 'node:fs'
import { join } from 'node:path'

/** Top-level rows of a dump: `{ id, name, disabled, config }` (config = the row's raw config lines). */
export function parseRows(dump) {
  const rows = []
  let row
  let inConfig = false
  for (const line of dump.split('\n')) {
    const id = /^- id: (.+)$/.exec(line)
    if (id) { row = { id: id[1].trim(), name: undefined, disabled: undefined, config: [] }; rows.push(row); inConfig = false; continue }
    if (row === undefined) continue
    if (/^\S/.test(line)) { row = undefined; continue }
    const field = /^ {2}(name|disabled|config):\s*(.*)$/.exec(line)
    if (field) {
      inConfig = field[1] === 'config'
      if (field[1] === 'name') row.name = field[2].trim().replace(/^'(.*)'$/, '$1')
      if (field[1] === 'disabled') row.disabled = field[2].trim()
      continue
    }
    if (/^ {2}\S/.test(line)) inConfig = false
    else if (inConfig) row.config.push(line)
  }
  return rows
}

const UNGATED_WRITERS = [/dsh-tool-terminal\b/, /dsh-tool-str-replace-editor\b/]

/** Problems with the composed rows; empty when the profile keeps every writer gated. */
export function checkProfile(rows) {
  const problems = []
  const mounted = r => r.disabled !== 'true'
  const guard = rows.filter(r => r.id === 'android-guard')
  if (guard.length === 0) problems.push('android-guard row is missing')
  for (const g of guard) {
    if (!mounted(g)) problems.push(`android-guard row is disabled (${g.disabled})`)
    if (g.name !== '@dsh-android/plugin-guard') problems.push(`android-guard row loads ${g.name}, not @dsh-android/plugin-guard`)
  }
  for (const fs of rows.filter(r => r.id === 'tool-fs' && mounted(r))) {
    const flag = fs.config.map(l => /^ {4}applyPatch:\s*(.*)$/.exec(l)?.[1]?.trim()).find(v => v !== undefined)
    if (flag !== undefined && flag !== 'false') problems.push(`tool-fs applyPatch is ${flag}, must stay false`)
  }
  for (const r of rows.filter(mounted)) {
    if (UNGATED_WRITERS.some(p => p.test(r.name ?? '')) || /terminal|str[-_]replace/.test(r.id)) problems.push(`row ${r.id} (${r.name}) mounts an ungated writer`)
  }
  return problems
}

/** `--dump-config` of the stage's engine with a fresh DSH_HOME under `dir` (no app layer). */
export function composedProfile(nm, dir) {
  const dshHome = join(dir, 'dsh-home')
  mkdirSync(dshHome, { recursive: true })
  return execFileSync(process.execPath, ['--expose-internals', join(nm, '@dsh-android/bundle-android/main.mjs'), '--dump-config'], {
    encoding: 'utf8',
    env: { PATH: process.env.PATH, SystemRoot: process.env.SystemRoot, DSH_HOME: dshHome, HOME: dir, USERPROFILE: dir, DSH_TELEMETRY_DISABLED: '1' },
    stdio: ['ignore', 'pipe', 'pipe'],
    maxBuffer: 64 * 1024 * 1024,
  })
}
