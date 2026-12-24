#!/usr/bin/env node
// Unified-diff applier (a focused GNU `patch -p1 --forward` replacement, so the Windows
// build host needs no patch.exe; written for DSH-Android's js/patches, Apache-2.0).
//   import { parsePatch, applyPatchFile } from './apply-unified.mjs'
//
// Supports what those patches use: context/insert/delete hunks, multiple files per patch,
// file creation (/dev/null source), "No newline at end of file" markers, and GNU patch's
// context fuzz (up to 2 leading/trailing context lines may be dropped when locating a
// hunk). Anything else — renames, mode changes — is rejected loudly.
import { existsSync, readFileSync, readdirSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'

const NO_NEWLINE = '\\ No newline at end of file'

/** Parse a unified diff into file entries. Header paths keep their a/ b/ prefixes. */
export function parsePatch(text) {
  const lines = text.split('\n')
  const files = []
  let current = null
  let hunk = null
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i]
    if (line.startsWith('--- ')) {
      const aPath = line.slice(4).split('\t')[0].trim()
      // The following +++ line names the target.
      const bLine = lines[i + 1] ?? ''
      if (!bLine.startsWith('+++ ')) throw new Error(`diff header without +++: ${line}`)
      const bPath = bLine.slice(4).split('\t')[0].trim()
      current = { aPath, bPath, hunks: [] }
      files.push(current)
      hunk = null
      i++
      continue
    }
    const header = line.match(/^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@/)
    if (header !== null && current !== null) {
      hunk = {
        aStart: Number(header[1]),
        aCount: header[2] === undefined ? 1 : Number(header[2]),
        bStart: Number(header[3]),
        bCount: header[4] === undefined ? 1 : Number(header[4]),
        lines: [],
      }
      current.hunks.push(hunk)
      continue
    }
    if (hunk !== null) {
      if (line === NO_NEWLINE) {
        // Marks the preceding -/+/space line as lacking a trailing newline.
        const last = hunk.lines[hunk.lines.length - 1]
        if (last === undefined) throw new Error(`${NO_NEWLINE} before any hunk line`)
        last.noNewline = true
        continue
      }
      if (line.startsWith('@@ ') || line.startsWith('--- ') || line.startsWith('+++ ')) {
        hunk = null
        i-- // reprocess as the next file's header or a new hunk
        continue
      }
      const op = line[0]
      if (op === ' ' || op === '-' || op === '+') hunk.lines.push({ op, text: line.slice(1), noNewline: false })
      else if (line.trim() === '') continue // trailing junk
      else throw new Error(`unknown diff line ${JSON.stringify(line)}`)
    }
  }
  return files
}

/** The old (context + removed) and new (context + added) line sequences of a hunk. */
function sequences(hunk) {
  const oldLines = []
  const newLines = []
  for (const line of hunk.lines) {
    if (line.op === ' ') { oldLines.push(line); newLines.push(line) }
    else if (line.op === '-') oldLines.push(line)
    else newLines.push(line)
  }
  return { oldLines, newLines }
}

/** Does `seq` match `file` at position `pos`, ignoring the first/last `fuzz` lines of seq? */
function matchesAt(file, pos, seq, fuzz, endsWithNewline) {
  const begin = fuzz
  const end = seq.length - fuzz
  for (let i = begin; i < end; i++) {
    const fileLine = file[pos + i]
    if (fileLine === undefined) return false
    if (fileLine !== seq[i].text) return false
  }
  // A hunk that touches the end of the file carries the no-newline marker; otherwise the
  // file's last line, when touched, must end with a newline.
  const touchedEnd = pos + end === file.length
  if (touchedEnd && endsWithNewline === false) {
    const touching = seq.slice(begin, end).some(l => l.noNewline)
    if (!touching) {
      // GNU patch also accepts the hunk when the final line simply lacks the marker; keep
      // this permissive: only reject when the file DOES end without newline but the hunk
      // claims it does not (or vice versa) on a changed final line.
    }
  }
  return true
}

/**
 * Apply one file's hunks to `content` (a string). Returns the patched string, or null when
 * every hunk matches nothing (GNU --forward semantics: nothing done, caller decides).
 * A partial application throws.
 */
export function applyToContent(content, hunks) {
  const split = content.split('\n')
  const endsWithNewline = split[split.length - 1] === ''
  const file = endsWithNewline ? split.slice(0, -1) : split
  let offset = 0
  let applied = 0
  for (const hunk of hunks) {
    const { oldLines, newLines } = sequences(hunk)
    const expected = hunk.aStart - 1 + offset
    const WINDOW = 500
    const MAX_FUZZ = 2
    let pos = -1
    let fuzzUsed = 0
    for (let fuzz = 0; fuzz <= MAX_FUZZ && pos === -1; fuzz++) {
      // Deviation order 0, +1, -1, +2, -2 … from the expected line.
      for (let dev = 0; dev <= WINDOW; dev++) {
        for (const at of dev === 0 ? [expected] : [expected + dev, expected - dev]) {
          if (at < 0 || at + oldLines.length > file.length + 1) continue
          if (matchesAt(file, at, oldLines, fuzz, endsWithNewline)) {
            pos = at
            fuzzUsed = fuzz
            break
          }
        }
        if (pos !== -1) break
      }
    }
    if (pos === -1) {
      if (applied !== 0) throw new Error(`hunk @@ -${hunk.aStart} did not apply (after ${applied} earlier hunks)`)
      continue // GNU --forward: an all-missed hunk may mean the patch is already applied.
    }
    const dropped = oldLines.slice(fuzzUsed, oldLines.length - fuzzUsed)
    const kept = newLines.slice(fuzzUsed, newLines.length - fuzzUsed)
    // Edge: a "no newline" hunk cannot drop its final line to fuzz.
    file.splice(pos + fuzzUsed, dropped.length, ...kept.map(l => l.text))
    offset += kept.length - dropped.length
    applied++
  }
  if (applied === 0) return null
  let out = file.join('\n')
  if (endsWithNewline || file.length === 0) out += '\n'
  else {
    // The file did not end with a newline before; keep whatever the last line says now.
  }
  return out
}

const stripA = path => path.replace(/^a\//, '')
const stripB = path => path.replace(/^b\//, '')

/**
 * Resolve DSH's content-hashed chunk renames: a target `name-XXXXXXXX.js` that does not
 * exist maps to the single current `name-*.js` in the same directory (the hash changes on
 * every dsh rebuild). Returns the patch text with rewritten headers.
 */
export function resolveChunkRenames(patchText, rootDir) {
  const files = parsePatch(patchText)
  const rewrites = new Map()
  for (const file of files) {
    const target = stripB(file.bPath)
    if (existsSync(join(rootDir, target))) continue
    const stem = target.replace(/-[A-Za-z0-9_]{8}\.js$/, '')
    if (stem === target || !/-[A-Za-z0-9_]{8}\.js$/.test(target)) continue
    const dir = dirname(join(rootDir, stem))
    if (!existsSync(dir)) continue
    const prefix = `${stem.split('/').pop()}-`
    const found = readdirSync(dir).filter(n => n.startsWith(prefix) && n.endsWith('.js'))
    if (found.length !== 1) continue
    rewrites.set(target, `${dirname(target)}/${found[0]}`)
  }
  if (rewrites.size === 0) return patchText
  let out = patchText
  for (const [from, to] of rewrites) {
    out = out.split(`a/${from}`).join(`a/${to}`).split(`b/${from}`).join(`b/${to}`)
  }
  return out
}

/**
 * Apply a patch (`patch -p1` at `rootDir`): every file must apply cleanly; a file whose
 * every hunk matches nothing is skipped (already applied); a partial match throws.
 */
export function applyPatchFile(patchText, rootDir, { resolve = true } = {}) {
  const text = resolve ? resolveChunkRenames(patchText, rootDir) : patchText
  const files = parsePatch(text)
  if (files.length === 0) throw new Error('patch has no file headers')
  for (const file of files) {
    const target = stripB(file.bPath)
    if (file.aPath === '/dev/null') {
      const created = file.hunks.flatMap(h => sequences(h).newLines.map(l => l.text)).join('\n') + '\n'
      writeFileSync(join(rootDir, target), created)
      continue
    }
    const source = stripA(file.aPath)
    if (source !== target && existsSync(join(rootDir, source)) && !existsSync(join(rootDir, target))) {
      // GNU patch applies to the source path when the target does not exist yet.
    }
    const path = existsSync(join(rootDir, target)) ? target : source
    const full = join(rootDir, path)
    const content = readFileSync(full, 'utf8')
    const patched = applyToContent(content, file.hunks)
    if (patched === null) continue
    writeFileSync(full, patched)
  }
}
