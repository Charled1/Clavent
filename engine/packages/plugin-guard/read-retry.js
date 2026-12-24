// R24 (Mika report 2026-12-04, loop guard): retry with backoff for phone reads whose call never got an answer from the
// app (the connection dropped or was refused: phone-mcp restarting, a reset socket). Only reads: a write's result is
// unknown after a dropped connection, and only the app's repeat card may run it again (ADR-0040). A tool that
// answered with a failure is the tool's answer and is returned as is. A stopped turn ends the waiting.

/** Waits before the 2nd, 3rd and 4th try. */
export const RETRY_DELAYS_MS = Object.freeze([500, 1000, 2000])

export const TRANSPORT = /fetch failed|ECONNREFUSED|ECONNRESET|EPIPE|ENOTCONN|EHOSTUNREACH|socket hang up|other side closed|network (error|connection)|terminated/i

/** The call failed on the way to or from the app (pipeline error result), not inside the tool. */
export function isTransportFailure(result) {
  if (result?.isError !== true || result._meta?.effect !== undefined) return false
  const message = result.error?.message
  return typeof message === 'string' && TRANSPORT.test(message)
}

/** Waits [ms] unless [signal] aborts first; true when the wait ran out. */
export function abortableSleep(ms, signal) {
  if (signal?.aborted) return Promise.resolve(false)
  return new Promise(resolve => {
    const done = ok => { clearTimeout(timer); signal?.removeEventListener?.('abort', onAbort); resolve(ok) }
    const onAbort = () => done(false)
    const timer = setTimeout(() => done(true), ms)
    signal?.addEventListener?.('abort', onAbort, { once: true })
  })
}

/**
 * Runs [call]; a [read] whose result is a transport failure is run again after each of [delays]. The last failure
 * says how often it was tried. [call] must be safely re-callable: a Cordis waterfall `next()` is not (single-use —
 * a second call throws "next() called multiple times"), so retries re-run the tool body instead (see index.js).
 */
export async function withReadRetry(call, { read, delays = RETRY_DELAYS_MS, sleep = ms => abortableSleep(ms) } = {}) {
  let result = await call()
  if (!read) return result
  let tries = 0
  while (isTransportFailure(result) && tries < delays.length) {
    if (!(await sleep(delays[tries]))) return result
    tries++
    result = await call()
  }
  if (tries > 0 && isTransportFailure(result)) {
    const note = { type: 'text', text: `The phone app did not answer; the read was tried again ${tries} times. ` +
      'Check that the app is running, then try once more or tell the user.' }
    return { ...result, content: [...result.content ?? [], note] }
  }
  return result
}
