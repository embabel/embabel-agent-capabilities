// The app's HTTP API: start a run, follow its events, fetch what it made. In the Android app the API is on the server
// the person chose (server.js); in a browser it is on the page's own origin.
import { apiUrl, isNative, savedServer } from './server.js'

/** Starts a run with the photos (one to four), and a voice note (a WAV blob) or a typed request. Answers the run's id. */
export async function startRun({ photos, voice, request }) {
  const form = new FormData()
  for (const photo of photos) form.append('photo', photo)
  if (voice) form.append('voice', voice, 'request.wav')
  else form.append('request', request ?? '')
  const url = apiUrl('api/runs')
  let response
  try {
    response = await fetch(url, { method: 'POST', body: form })
  } catch (e) {
    // The request never got an answer: no network, a wrong address, or (in the Android app) a server that doesn't admit it
    throw new Error(isNative() ? `${savedServer()} didn't answer (${e.message}). Check the server address.` : `The app didn't answer: ${e.message}`)
  }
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
 * Follows a run's events: onStep for each change of a step, then onMeal as soon as the meal is ready, then onPicture
 * once the dish is drawn, or onPictureFailed (a message) if it couldn't be. A run that stops before its meal is
 * onFailed instead.
 * A dropped connection is retried by the browser, and the app sends the run again from the start; a run the app no
 * longer knows (it restarted, say) is onFailed, or, once the meal is shown, onPictureFailed. Answers a function that
 * stops following.
 */
export function followRun(id, { onStep, onMeal, onPicture, onPictureFailed, onFailed }) {
  const events = new EventSource(apiUrl(`api/runs/${id}/events`))
  let served = false
  const last = (handler) => (event) => {
    events.close()
    handler(JSON.parse(event.data))
  }
  events.addEventListener('step', (event) => onStep(JSON.parse(event.data)))
  events.addEventListener('meal', (event) => {
    served = true
    onMeal(JSON.parse(event.data))
  })
  events.addEventListener('picture', last(onPicture))
  events.addEventListener('pictureFailed', last(onPictureFailed))
  events.addEventListener('failed', last(onFailed))
  events.onerror = () => {
    if (events.readyState !== EventSource.CLOSED) return
    if (served) onPictureFailed({ message: 'The app lost track of this run before the picture came.' })
    else onFailed({ message: 'The app lost track of this run. Plan the meal again.' })
  }
  return () => events.close()
}

/** Where a picture or recording the run saved can be fetched. */
export const mediaUrl = (id) => apiUrl(`api/media/${encodeURIComponent(id)}`)
