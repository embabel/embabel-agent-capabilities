import { useEffect, useRef, useState } from 'react'
import { IonButton, IonIcon } from '@ionic/react'
import { mic } from 'ionicons/icons'

/**
 * The microphone's level (the RMS of its samples, from -1 to 1) under which it counts as quiet: about -34 dBFS. A phone's
 * browser turns on noise suppression and automatic gain for getUserMedia, which keeps a quiet room near 0.001-0.005,
 * while speech at arm's length is 0.03 or more; 0.02 sits between, nearer the quiet, so soft speech still counts.
 */
export const QUIET = 0.02
/** How long it must stay quiet, once speech has started, for the recording to stop. */
export const SILENCE_MS = 1500
/** The longest recording: a spoken request is a sentence or two. */
export const MAX_MS = 30_000
/** How often the level is read. */
export const CHECK_MS = 100

export const LISTENING = 'Listening… tap to stop'

/**
 * Records a spoken request. A tap starts it; it stops on a second tap, after SILENCE_MS of quiet once speech has started,
 * or at MAX_MS. Calls onRecorded with the recording, as the browser made it. The microphone is released on every stop,
 * and when the page goes away mid-recording (then nothing is handed over).
 */
export default function RecordButton({ onRecorded, disabled }) {
  // The current recording's stop(keep): set from the tap until it stops
  const current = useRef(null)
  const [listening, setListening] = useState(false)
  const [problem, setProblem] = useState(null)
  const handOver = useRef(onRecorded)
  handOver.current = onRecorded

  useEffect(() => {
    const discard = () => current.current?.(false)
    window.addEventListener('pagehide', discard)
    return () => {
      window.removeEventListener('pagehide', discard)
      discard()
    }
  }, [])

  async function start() {
    setProblem(null)
    let stopped = false
    let keep = true
    // Until the microphone opens, a stop only marks the recording as stopped
    current.current = (keepIt) => { stopped = true; keep = keepIt }
    let stream
    try {
      stream = await navigator.mediaDevices.getUserMedia({ audio: true })
    } catch (e) {
      current.current = null
      setProblem(window.isSecureContext ? `The microphone isn't available: ${e.message}` : 'The microphone needs the page on HTTPS.')
      return
    }
    const release = () => stream.getTracks().forEach((track) => track.stop())
    if (stopped) {
      // Tapped again, or the page went, while the microphone was opening (or its permission asked)
      release()
      current.current = null
      return
    }

    let media
    try {
      media = new MediaRecorder(stream)
    } catch (e) {
      release()
      current.current = null
      setProblem(`The microphone can't be recorded here: ${e.message}`)
      return
    }
    const level = listen(stream)
    const chunks = []
    media.ondataavailable = (event) => event.data.size && chunks.push(event.data)
    media.onstop = () => {
      release()
      if (keep && chunks.length) handOver.current(new Blob(chunks, { type: media.mimeType }))
    }

    let spoke = false
    let quietFor = 0
    const checks = level && setInterval(() => {
      if (level.read() >= QUIET) {
        spoke = true
        quietFor = 0
      } else if (spoke && (quietFor += CHECK_MS) >= SILENCE_MS) stop(true)
    }, CHECK_MS)
    const longest = setTimeout(() => stop(true), MAX_MS)

    function stop(keepIt) {
      if (current.current !== stop) return
      current.current = null
      keep = keepIt
      clearInterval(checks)
      clearTimeout(longest)
      level?.close()
      setListening(false)
      if (media.state === 'inactive') release()
      else media.stop()
    }

    current.current = stop
    media.start()
    setListening(true)
  }

  return (
    <>
      <IonButton
        className={listening ? 'record-button listening' : 'record-button'}
        shape="round"
        expand="block"
        fill={listening ? 'solid' : 'outline'}
        disabled={disabled}
        onClick={() => (current.current ? current.current(true) : start())}
      >
        <IonIcon slot="start" icon={mic} aria-hidden="true" />
        {listening ? LISTENING : 'Tap to speak your request'}
      </IonButton>
      <span className="visually-hidden" role="status">{listening ? LISTENING : ''}</span>
      {problem && <p className="problem">{problem}</p>}
    </>
  )
}

/**
 * The microphone's level, through Web Audio's AnalyserNode: read() is the RMS of its latest samples. Null where the
 * browser has no Web Audio, or it fails to start (as with too many audio contexts open); the recording then stops only
 * on a tap or at its longest, rather than failing with the microphone left open.
 */
function listen(stream) {
  const Context = window.AudioContext ?? window.webkitAudioContext
  if (!Context) return null
  let context
  let analyser
  try {
    context = new Context()
    analyser = context.createAnalyser()
    analyser.fftSize = 2048
    context.createMediaStreamSource(stream).connect(analyser)
  } catch {
    context?.close?.()
    return null
  }
  // Started from a tap, so the browser lets it run; resume() in case it began suspended
  context.resume?.()
  const samples = new Float32Array(analyser.fftSize)
  return {
    read() {
      analyser.getFloatTimeDomainData(samples)
      let sum = 0
      for (const sample of samples) sum += sample * sample
      return Math.sqrt(sum / samples.length)
    },
    close: () => context.close?.(),
  }
}
