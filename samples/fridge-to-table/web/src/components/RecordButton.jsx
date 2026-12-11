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
export const NOT_CAUGHT = "Didn't catch that, try again"

/**
 * The containers to record in, best first: Android's WebView and Chrome record WebM with Opus, Safari MP4. The WAV
 * encoder's decodeAudioData reads each of them. Null leaves the choice to the browser.
 */
const TYPES = ['audio/webm;codecs=opus', 'audio/webm', 'audio/mp4', 'audio/ogg;codecs=opus']
export const recordingType = () => TYPES.find((type) => globalThis.MediaRecorder?.isTypeSupported?.(type)) ?? null

/**
 * Records a spoken request. A tap starts it; it stops on a second tap, after SILENCE_MS of quiet once speech has started,
 * or at MAX_MS. Calls onRecorded with the recording, as the browser made it. When it recorded nothing it says it didn't
 * catch that and calls onFailed, so that the run waits for another try; a refused or missing microphone is said plainly,
 * and another try won't help, so it doesn't. The microphone is released on every stop, and when the page goes away
 * mid-recording (then nothing is handed over).
 */
export default function RecordButton({ onRecorded, onFailed, disabled }) {
  // The current recording's stop(keep): set from the tap until it stops
  const current = useRef(null)
  const [listening, setListening] = useState(false)
  const [problem, setProblem] = useState(null)
  const handOver = useRef(onRecorded)
  handOver.current = onRecorded
  const failed = useRef(onFailed)
  failed.current = onFailed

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
    // Made and resumed in the tap itself: a WebView keeps an audio context made later suspended, and its levels read 0
    const audio = audioContext()
    const closeAudio = () => audio?.close?.()?.catch?.(() => {})
    let stopped = false
    let keep = true
    // Until the microphone opens, a stop only marks the recording as stopped
    current.current = (keepIt) => { stopped = true; keep = keepIt }
    let stream
    try {
      stream = await navigator.mediaDevices.getUserMedia({ audio: true })
    } catch (e) {
      closeAudio()
      current.current = null
      setProblem(window.isSecureContext ? `The microphone isn't available: ${e.message}` : 'The microphone needs the page on HTTPS.')
      return
    }
    const release = () => stream.getTracks().forEach((track) => track.stop())
    if (stopped) {
      // Tapped again, or the page went, while the microphone was opening (or its permission asked)
      release()
      closeAudio()
      current.current = null
      return
    }

    let media
    try {
      const type = recordingType()
      media = type ? new MediaRecorder(stream, { mimeType: type }) : new MediaRecorder(stream)
    } catch (e) {
      release()
      closeAudio()
      current.current = null
      setProblem(`The microphone can't be recorded here: ${e.message}`)
      return
    }
    const level = listen(audio, stream)
    const chunks = []
    media.ondataavailable = (event) => event.data.size && chunks.push(event.data)
    media.onstop = () => {
      release()
      if (!keep) return
      const recording = new Blob(chunks, { type: media.mimeType })
      // Nothing recorded: say so, rather than plan as if nothing was asked
      if (recording.size) handOver.current(recording)
      else {
        setProblem(NOT_CAUGHT)
        failed.current?.()
      }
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
      closeAudio()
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

/** A Web Audio context, made and resumed now, in the tap; null where the browser has none or can't make one. */
function audioContext() {
  const Context = window.AudioContext ?? window.webkitAudioContext
  if (!Context) return null
  try {
    const context = new Context()
    context.resume?.()
    return context
  } catch {
    return null
  }
}

/**
 * The microphone's level, through Web Audio's AnalyserNode: read() is the RMS of its latest samples. Null without an
 * audio context, or when the analyser fails to start; the recording then stops only on a tap or at its longest, rather
 * than failing with the microphone left open.
 */
function listen(context, stream) {
  if (!context) return null
  let analyser
  try {
    analyser = context.createAnalyser()
    analyser.fftSize = 2048
    context.createMediaStreamSource(stream).connect(analyser)
  } catch {
    return null
  }
  const samples = new Float32Array(analyser.fftSize)
  return {
    read() {
      analyser.getFloatTimeDomainData(samples)
      let sum = 0
      for (const sample of samples) sum += sample * sample
      return Math.sqrt(sum / samples.length)
    },
  }
}
