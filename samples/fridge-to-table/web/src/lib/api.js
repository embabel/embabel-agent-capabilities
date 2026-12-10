// The app's HTTP API: start a run, follow its events, fetch what it made.

/** Starts a run with a photo, and a voice note (a WAV blob) or a typed request. Answers the run's id. */
export async function startRun({ photo, voice, request }) {
  const form = new FormData()
  form.append('photo', photo)
  if (voice) form.append('voice', voice, 'request.wav')
  else form.append('request', request ?? '')
  const response = await fetch('api/runs', { method: 'POST', body: form })
  if (!response.ok) throw new Error(`The run didn't start: ${await refusal(response)}`)
  return (await response.json()).id
}

/** Why the app refused: the message of its JSON error ("The photo is empty"), else the status and body as sent. */
async function refusal(response) {
  const body = await response.text()
  try {
    const message = JSON.parse(body).message
    if (message) return message
  } catch {
    // not JSON: a proxy's page, say
  }
  return `${response.status} ${body}`
}

/**
 * Follows a run's events: onStep for each change of a step, then onMeal or onFailed once.
 * A dropped connection is retried by the browser, and the app sends the run again from the start; a run the app no
 * longer knows (it restarted, say) is onFailed. Answers a function that stops following.
 */
export function followRun(id, { onStep, onMeal, onFailed }) {
  const events = new EventSource(`api/runs/${id}/events`)
  const last = (handler) => (event) => {
    events.close()
    handler(JSON.parse(event.data))
  }
  events.addEventListener('step', (event) => onStep(JSON.parse(event.data)))
  events.addEventListener('meal', last(onMeal))
  events.addEventListener('failed', last(onFailed))
  events.onerror = () => {
    if (events.readyState === EventSource.CLOSED) onFailed({ message: 'The app lost track of this run. Plan the meal again.' })
  }
  return () => events.close()
}

/** Where a picture or recording the run saved can be fetched. */
export const mediaUrl = (id) => `api/media/${encodeURIComponent(id)}`
