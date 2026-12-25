// Prints this version's release notes (English, then Turkish) from the lists the app shows in About.
// Fails when a language has none, so a version cannot go out without its notes.
import { readFileSync } from 'node:fs'

const root = new URL('../', import.meta.url)
const read = path => readFileSync(new URL(path, root), 'utf8')
const version = read('version.properties').match(/^name=(.+)$/m)[1].trim()

const notes = folder => {
  const list = read(`app/src/main/res/${folder}/strings_stitch_settings.xml`)
    .split('name="release_notes_lines">')[1].split('</string-array>')[0]
  const lines = [...list.matchAll(/<item>(.*?)<\/item>/g)]
    .map(m => m[1].split('|'))
    .filter(parts => parts[0] === version)
    .map(parts => parts.slice(3).join('|')
      .replace(/\\(['"])/g, '$1').replaceAll('&lt;', '<').replaceAll('&gt;', '>').replaceAll('&amp;', '&'))
  if (!lines.length) throw new Error(`No notes for ${version} in ${folder}`)
  return lines.map(line => `- ${line}`).join('\n')
}

console.log(`## English\n\n${notes('values')}\n\n## Türkçe\n\n${notes('values-tr')}`)
