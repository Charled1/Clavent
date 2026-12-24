// A small book the engine writes and the app shows: $DSH_HOME/android/<name>.json. The app owns <name>-control.json (the
// switch, what the user deleted), so each file has one writer. Used by lessons.js and gaps.js.
import { mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

/** A job of the exam (Kotlin: ExamHost, ADR-0115): its files are made up, so nothing in it is worth keeping. */
export const isExam = session => String(session?.id).startsWith('auto_exam-')

const readJson = file => { try { const value = JSON.parse(readFileSync(file, 'utf8')); return value !== null && typeof value === 'object' ? value : {} } catch { return {} } }

export class Book {
  /** `isEntry(value)`: whether an entry of the file can be used, besides its `id` and `lastAt`. */
  constructor(dir, name, isEntry = () => true) {
    this.dir = dir
    this.name = name
    this.isEntry = isEntry
    this.file = join(dir, `${name}.json`)
  }

  /** The app's side: { enabled, forgotten: [id], clearedAt }. */
  #control() { return readJson(join(this.dir, `${this.name}-control.json`)) }

  get enabled() { return this.#control().enabled !== false }

  #forgotten(control) { return new Set(Array.isArray(control.forgotten) ? control.forgotten : []) }

  #read(control) {
    const entries = readJson(this.file)[this.name]
    const forgotten = this.#forgotten(control)
    return (Array.isArray(entries) ? entries : []).filter(e => typeof e?.id === 'string' && this.isEntry(e) &&
      Number.isFinite(e.lastAt) && e.lastAt > (Number(control.clearedAt) || 0) && !forgotten.has(e.id))
  }

  all() {
    const control = this.#control()
    return control.enabled === false ? [] : this.#read(control)
  }

  /** Replaces the book with `change(entries)`. Read fresh each time: more than one engine may run. */
  update(change) {
    const control = this.#control()
    if (control.enabled === false) return
    const forgotten = this.#forgotten(control)
    const text = JSON.stringify({ v: 1, [this.name]: change(this.#read(control)).filter(e => !forgotten.has(e.id)) })
    try { if (readFileSync(this.file, 'utf8') === text) return } catch {}
    mkdirSync(this.dir, { recursive: true })
    const tmp = `${this.file}.${process.pid}.tmp`
    writeFileSync(tmp, text)
    renameSync(tmp, this.file)
  }
}
