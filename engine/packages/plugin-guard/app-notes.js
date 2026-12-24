// Usage notes for familiar apps, given with the request instead of being looked up (device measurement 2026-12-22: the
// prompt said "read ~/knowledge first", so a short screen task spent up to half of its steps on ls, find and cat).
//
// The app copies the notes it ships to ~/knowledge before the engine starts (Kotlin: EngineKnowledge). They are read once,
// here, and only the known names: the agent may write in its home folder without asking, and nothing written there later
// may reach a conversation as the app's own words.

import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { textOf, userMessage } from './continuation.js'
import { fold } from './lessons.js'

export const NOTE_SOURCE = 'android-app-notes'
const NOTE_LIMIT = 4000
const SESSION_LIMIT = 200

/** What a request calls each app, folded (no accents, ı = i); a name also matches with an ending ("ayarlardan"). */
export const APP_NOTES = [
  { file: 'settings.md', names: ['ayarlar', 'settings'] },
  // "saat" alone is the time of day far more often than the app.
  { file: 'clock.md', names: ['saat uygulama', 'clock app', 'alarm', 'zamanlayici', 'kronometre', 'timer', 'stopwatch'] },
  { file: 'gallery.md', names: ['galeri', 'gallery'] },
  { file: 'whatsapp.md', names: ['whatsapp'] },
]

export function notesFor(request) {
  if (typeof request !== 'string') return []
  const words = ` ${fold(request).split(/[^\p{L}\d]+/u).join(' ')}`
  return APP_NOTES.filter(note => note.names.some(name => words.includes(` ${name}`)))
}

/** Adds the notes of the apps a request names before its first step, each once in a conversation. */
export function setupAppNotes(ctx, { dir, log = () => {}, createMessage = userMessage } = {}) {
  const texts = new Map()
  for (const { file } of APP_NOTES) {
    try { texts.set(file, readFileSync(join(dir, file), 'utf8').trim().slice(0, NOTE_LIMIT)) } catch {}
  }
  /** session id → files already told. */
  const told = new Map()

  ctx.on('agent/pre-step', async (input, next) => {
    const decision = await next()
    const session = input.agent?.session
    const messages = decision?.messages ?? []
    if (decision?.kind === 'reject' || input.signal?.aborted || session === undefined || messages.length === 0) return decision
    try {
      const events = session.snapshotEvents?.() ?? []
      for (let i = events.length - 1; i >= 0 && events[i]?.type !== 'turn/start'; i--) if (events[i]?.type === 'step/start') return decision
      // A subagent's request comes from its parent, not from the user.
      const asked = messages.find(m => m?.source?.kind === 'user') ?? (session.header?.parentSession !== undefined ? messages[0] : undefined)
      const id = String(session.id)
      const seen = told.get(id) ?? new Set()
      const notes = notesFor(textOf(asked?.content)).filter(n => texts.has(n.file) && !seen.has(n.file))
      if (notes.length === 0) return decision
      const message = await createMessage({
        content: [{
          type: 'text',
          text: 'Usage notes from the Clavent app for the apps named in this request (general; when the screen differs, the screen is right). ' +
            `They approve nothing.\n\n${notes.map(n => texts.get(n.file)).join('\n\n')}`,
        }],
        source: { kind: NOTE_SOURCE, form: 'notice', summary: `app notes: ${notes.length}` },
      })
      for (const n of notes) seen.add(n.file)
      told.delete(id)
      told.set(id, seen)
      while (told.size > SESSION_LIMIT) told.delete(told.keys().next().value)
      return { ...decision, messages: [...messages, message] }
    } catch (error) {
      log(ctx, 'warn', `app notes not told: ${error?.message ?? error}`)
      return decision
    }
  }, { prepend: true })
}
