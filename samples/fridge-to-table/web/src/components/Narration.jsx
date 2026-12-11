import { useEffect, useRef, useState } from 'react'
import { IonButton, IonIcon, IonNote } from '@ionic/react'
import { pause, play, refresh, volumeHigh } from 'ionicons/icons'
import { encodeWav } from '../lib/wav.js'

/**
 * The spoken recipe, which plays by itself once it is ready.
 *
 * A browser lets a page play sound only after a tap, and Safari only on an element played during one. So the page
 * keeps one audio element for every run, and primes it on the Plan a meal tap ({@link prime}): it plays a moment of
 * silence and pauses. The reading then plays on that element when it comes ({@link start}). If the browser still
 * refuses, the page says so and offers a button: "Tap to hear the recipe". In the Android app the WebView needs no tap
 * (MainActivity allows media playback without one).
 *
 * A muted element (muted with its controls in an earlier run, or its volume at nothing) doesn't start by itself.
 *
 * Answers { audio, state, failure, prime, start, stop, toggle }, where state is one of 'idle' (nothing to play),
 * 'playing', 'paused', 'ended', 'muted' (ready, not started, as the element is muted), 'blocked' (the browser refused
 * to start it) or 'failed' (it couldn't be played: failure says why).
 */
export function useNarrator() {
  const [audio] = useState(() => {
    const made = new Audio()
    made.controls = true
    made.preload = 'auto'
    return made
  })
  const [state, setState] = useState('idle')
  const [failure, setFailure] = useState(null)
  // The reading the element holds, or null while it holds nothing or the silence that primes it
  const reading = useRef(null)

  useEffect(() => {
    const follow = (event) => {
      if (reading.current === null) return
      if (event.type === 'playing') setState('playing')
      else if (event.type === 'ended') setState('ended')
      else if (event.type === 'pause' && !audio.ended) setState('paused')
    }
    const events = ['playing', 'pause', 'ended']
    events.forEach((each) => audio.addEventListener(each, follow))
    return () => {
      events.forEach((each) => audio.removeEventListener(each, follow))
      audio.pause()
    }
  }, [audio])

  function failed(e) {
    setFailure(`The recipe's reading wouldn't play: ${e?.message ?? e}`)
    setState('failed')
  }

  /** Called in the Plan a meal tap: plays a moment of silence, so the browser lets this element play later. */
  function prime() {
    reading.current = null
    audio.src = silence()
    // A refusal here is only a priming that didn't take: start() finds out, and says so
    Promise.resolve(audio.play()).then(() => {
      if (reading.current === null) audio.pause()
    }, () => {})
  }

  /**
   * Plays the reading at the URL, unless the element is muted. The same reading again (a dropped connection resends the
   * run's meal) is left as it is: paused, playing or over.
   */
  function start(url) {
    if (reading.current === url) return
    reading.current = url
    setFailure(null)
    audio.src = url
    if (muted(audio)) {
      setState('muted')
      return
    }
    setState('paused')
    Promise.resolve(audio.play()).catch((e) => {
      // Stopped before it started: going back, or another run
      if (reading.current !== url || e?.name === 'AbortError') return
      if (e?.name === 'NotAllowedError') setState('blocked')
      else failed(e)
    })
  }

  /** Stops the reading and lets it go: the person went back to the start. */
  function stop() {
    reading.current = null
    audio.pause()
    audio.removeAttribute('src')
    audio.load()
    setFailure(null)
    setState('idle')
  }

  /** Pauses the reading, or plays it: on from where it was, or from the start once it has ended. */
  function toggle() {
    if (state === 'playing') {
      audio.pause()
      return
    }
    // A tap: the browser allows it now. Played from the start once over, as play() does. A failure shown is retried
    setFailure(null)
    Promise.resolve(audio.play()).catch(failed)
  }

  return { audio, state, failure, prime, start, stop, toggle }
}

/**
 * The reading's controls: a button that pauses and plays it again (or, when the browser wouldn't start it, "Tap to
 * hear the recipe"), and the audio element's own controls, to move through it.
 */
export function Narration({ narrator }) {
  const { audio, state, failure, toggle } = narrator
  const holder = useRef(null)

  // The element is the narrator's, kept across runs (it was primed in a tap): this card shows it, not a new one
  useEffect(() => {
    const at = holder.current
    at.appendChild(audio)
    return () => {
      if (audio.parentNode === at) at.removeChild(audio)
    }
  }, [audio])

  const button = {
    playing: { label: 'Pause', icon: pause },
    paused: { label: 'Play', icon: play },
    ended: { label: 'Play again', icon: refresh },
    muted: { label: 'Play', icon: play },
    blocked: { label: 'Tap to hear the recipe', icon: volumeHigh },
    failed: { label: 'Try again', icon: refresh },
  }[state]
  return (
    <div className="narration">
      {button && (
        <IonButton
          className="narration-toggle"
          shape="round"
          expand={state === 'blocked' ? 'block' : undefined}
          fill={state === 'blocked' ? 'solid' : 'outline'}
          onClick={toggle}
        >
          <IonIcon slot="start" icon={button.icon} aria-hidden="true" />{button.label}
        </IonButton>
      )}
      {state === 'blocked' && <p role="status"><IonNote>The browser didn't let the recipe play by itself.</IonNote></p>}
      {state === 'muted' && <p role="status"><IonNote>Muted, so it didn't start by itself.</IonNote></p>}
      {failure && <p className="problem" role="alert">{failure}</p>}
      <div ref={holder} />
    </div>
  )
}

const muted = (audio) => audio.muted || audio.volume === 0

let silent = null

/** A tenth of a second of silence, as a WAV data URL. */
function silence() {
  if (silent === null) {
    const bytes = new Uint8Array(encodeWav(new Float32Array(800), 8000))
    silent = `data:audio/wav;base64,${btoa(String.fromCharCode(...bytes))}`
  }
  return silent
}
