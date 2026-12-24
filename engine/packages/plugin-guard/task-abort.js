// Orion report 2026-12-05 B3: a blocked task had no clean way out. task_abort closes the task as not done, with a
// reason: no automatic continuation follows (continuation.js reads the call as `gave_up`), further tool calls in
// that turn are refused (repeat-guard.js), and the model gives its final reply.

export const TASK_ABORT = 'task_abort'

// Written into the user's book of gaps (gaps.js, which imports this file through lessons.js, so the lists are here).
export const NEEDS = ['tool', 'app', 'user', 'never']
export const GRANTS = ['app_access', 'phone_control', 'screen', 'notifications', 'contacts', 'calendar', 'sms', 'location', 'files', 'camera', 'microphone', 'login', 'other']

const GAP = {
  type: 'object',
  description: 'Fill this when something was missing (a tool, a part of the app, a permission, a sign-in): it goes into the ' +
    'user\'s book of gaps, where they see what is missing and how often. Leave it out when the user only has to decide, ' +
    'said no, or a site was down. Write in the user\'s language and in general words: no names of people, no amounts, no ' +
    'addresses, nothing from the request or a message.',
  properties: {
    work: { type: 'string', description: 'The kind of work in 2 to 6 words, e.g. "Finding a ticket in e-mail".' },
    needs: {
      type: 'string', enum: NEEDS,
      description: 'Who can close it. tool: a small tool of your own over the tools you have would do. app: the app has no part ' +
        'for it and needs an update. user: a permission or a sign-in only the user can give. never: something you do not do.',
    },
    missing: { type: 'string', description: 'What exactly is missing, in one short sentence.' },
    grant: { type: 'string', enum: GRANTS, description: 'Only with needs = user: what the user has to give.' },
    tried: {
      type: 'array',
      description: 'The ways you really tried, at most 4.',
      items: {
        type: 'object',
        properties: { way: { type: 'string', description: 'What you tried, in a few words.' }, stop: { type: 'string', description: 'Where it ended, in a few words.' } },
        required: ['way', 'stop'],
        additionalProperties: false,
      },
    },
  },
  required: ['work', 'needs', 'missing'],
  additionalProperties: false,
}

/**
 * The model-facing tool. `onAbort(exec, args)` marks the turn (index.js: the loop guard and the turn record) and returns
 * `{ gap: { id, name } }` when a gap was written. The app reads that line of the answer (ChatModel.kt gapsWrittenInLastTurn).
 */
export function taskAbortDefinition({ onAbort = () => {} } = {}) {
  return {
    name: TASK_ABORT,
    description: 'Close the current task as NOT done when it cannot be finished: blocked by the app, a login or ' +
      'captcha, a missing permission, a refusal, or something only the user can decide. Give the reason, what was ' +
      'done and what remains. After it, no more tools run in this turn: give the final reply.',
    parameters: {
      type: 'object',
      properties: {
        reason: { type: 'string', description: 'Why the task cannot be finished, in one sentence.' },
        done: { type: 'string', description: 'What was done.' },
        remaining: { type: 'string', description: 'What remains (the blocked items) and what is needed from the user.' },
        gap: GAP,
      },
      required: ['reason'],
      additionalProperties: false,
    },
    output: {
      schema: {},
      render: (_args, value) => Array.isArray(value?.content) ? value.content : [{ type: 'text', text: String(value ?? '') }],
    },
    async execute(args, exec) {
      const reason = String(args?.reason ?? '').trim() || 'no reason given'
      const written = (await onAbort(exec, { ...args, reason }))?.gap
      return {
        content: [{
          type: 'text',
          text: `Task closed as not done (${reason}). Do not call more tools in this turn. Give the final reply now: ` +
            'what was done, what remains, and what you need from the user.' +
            (written === undefined ? '' : `\nWritten into the user's book of gaps: "${written.name}" (${written.id}). The app shows that itself; ` +
              'do not promise a new tool or an update.'),
        }],
      }
    },
  }
}
