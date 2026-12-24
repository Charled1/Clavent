// claude-phone E13 (spec 2026-11-29-dsh-cards-design §3): the chat's background-job card.
// `android/job/list { sessionId }`, `android/job/output { sessionId, jobId }`, `android/job/kill { sessionId, jobId }`.
// Only jobs this conversation owns: the registry lets any caller reach ownerless jobs, the app does not.
// Output is read with `readAt` from the oldest kept byte: `read` would move the model's own cursor and hide output
// from its next job_output. Kill is the user's (`cancelled by the user`), like dsh's own job controller.

/** The longest output tail the app shows. */
export const MAX_OUTPUT = 8192

const str = (p, key) => {
  const v = p?.[key]
  if (typeof v !== 'string' || v === '') throw new Error(`android/job: ${key} is required`)
  return v
}

/** The job, if this conversation owns it; else an error (also for jobs with no owner). */
function own(jobs, sessionId, jobId) {
  const job = jobs.get(jobId, sessionId)
  if (job?.owner !== sessionId) throw new Error(`android/job: job "${jobId}" is not this conversation's`)
  return job
}

/** The methods, over `registry()` (dsh `jobs` service; undefined when the engine runs none). */
export function jobMethods(registry) {
  const jobs = () => {
    const r = registry()
    if (r === undefined) throw new Error('android/job: this engine runs no background jobs')
    return r
  }
  return new Map([
    ['android/job/list', p => {
      const sessionId = str(p, 'sessionId')
      return { jobs: jobs().list(sessionId).filter(j => j.owner === sessionId) }
    }],
    ['android/job/output', p => {
      const sessionId = str(p, 'sessionId')
      const jobId = str(p, 'jobId')
      const r = jobs()
      const job = own(r, sessionId, jobId)
      const read = r.readAt(jobId, job.output?.earliest ?? 0, sessionId)
      const all = read.chunks.map(c => c.text).join('')
      const truncated = read.lossy === true || all.length > MAX_OUTPUT
      return { text: all.slice(-MAX_OUTPUT), truncated, status: job.status }
    }],
    ['android/job/kill', p => {
      const sessionId = str(p, 'sessionId')
      const jobId = str(p, 'jobId')
      const r = jobs()
      own(r, sessionId, jobId)
      return { outcome: r.kill(jobId, sessionId, 'cancelled by the user') }
    }],
  ])
}

/** Registers the methods with the SDK server (patch 10 `sdk-extensions/resolve`). */
export function setupJobControl(ctx) {
  const methods = jobMethods(() => ctx.get('jobs'))
  ctx.on('sdk-extensions/resolve', method => methods.get(method))
}
