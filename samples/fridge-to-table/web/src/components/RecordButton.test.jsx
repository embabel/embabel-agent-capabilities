import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render } from '@testing-library/react'
import RecordButton, { CHECK_MS, MAX_MS, NOT_CAUGHT, QUIET, SILENCE_MS } from './RecordButton.jsx'

/** Stands in for the browser's MediaRecorder: stopping it hands over what it heard, as a browser does. */
class FakeRecorder {
  static heard = [new Blob(['sound'])]
  // The types this browser can record; by default it says it can record none, and the browser chooses
  static supported = []
  static isTypeSupported = (type) => FakeRecorder.supported.includes(type)
  constructor(stream, options) { this.mimeType = options?.mimeType ?? 'audio/webm' }
  state = 'inactive'
  start() { this.state = 'recording' }
  stop() {
    this.state = 'inactive'
    FakeRecorder.heard.forEach((data) => this.ondataavailable({ data }))
    this.onstop()
  }
}

/** Stands in for Web Audio: the analyser's samples are all at the level the test sets, and closing is counted. */
const audio = { level: 0, closed: 0, resumed: 0 }
class FakeAudioContext {
  createAnalyser() {
    return { fftSize: 0, getFloatTimeDomainData: (samples) => samples.fill(audio.level) }
  }
  createMediaStreamSource() { return { connect() {} } }
  resume() { audio.resumed++ }
  close() { audio.closed++ }
}

beforeEach(() => {
  vi.useFakeTimers()
  audio.level = 0
  audio.closed = 0
  audio.resumed = 0
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.unstubAllGlobals()
  FakeRecorder.heard = [new Blob(['sound'])]
  FakeRecorder.supported = []
})

/** A microphone that opens when the test says, and a track that knows whether it was stopped. */
function microphone() {
  const track = { stop: vi.fn() }
  let open
  const opening = new Promise((resolve) => { open = () => resolve({ getTracks: () => [track] }) })
  vi.stubGlobal('navigator', { mediaDevices: { getUserMedia: () => opening } })
  vi.stubGlobal('MediaRecorder', FakeRecorder)
  vi.stubGlobal('AudioContext', FakeAudioContext)
  return { track, open: () => act(async () => open()) }
}

const button = (container) => container.querySelector('ion-button')
const tap = (container) => act(async () => fireEvent.click(button(container)))
const wait = (ms) => act(async () => vi.advanceTimersByTime(ms))

/** Taps to start, and waits for the microphone to open. */
async function listening(onRecorded = vi.fn()) {
  const mic = microphone()
  const view = render(<RecordButton onRecorded={onRecorded} />)
  await tap(view.container)
  await mic.open()
  return { ...mic, ...view, onRecorded }
}

describe('RecordButton', () => {
  it('says plainly that a tap starts it', () => {
    microphone()
    const { container } = render(<RecordButton onRecorded={vi.fn()} />)

    expect(button(container).textContent).toBe('Tap to speak your request')
    expect(container.querySelector('[role=status]').textContent).toBe('')
  })

  it('listens after a tap, showing and announcing it, and a second tap stops it and hands over the recording', async () => {
    const { container, track, onRecorded } = await listening()
    expect(button(container).textContent).toBe('Listening… tap to stop')
    expect(button(container).classList).toContain('listening')
    expect(container.querySelector('[role=status]').textContent).toBe('Listening… tap to stop')

    await tap(container)

    expect(onRecorded).toHaveBeenCalledWith(expect.any(Blob))
    expect(onRecorded.mock.calls[0][0].type).toBe('audio/webm')
    expect(track.stop).toHaveBeenCalled()
    expect(audio.closed).toBe(1)
    expect(button(container).textContent).toBe('Tap to speak your request')
    expect(container.querySelector('[role=status]').textContent).toBe('')
  })

  it('stops after a quiet spell once speech has started', async () => {
    const { container, track, onRecorded } = await listening()
    audio.level = QUIET * 5
    await wait(1000)
    audio.level = QUIET / 4

    await wait(SILENCE_MS - CHECK_MS)
    expect(onRecorded).not.toHaveBeenCalled()
    await wait(CHECK_MS)

    expect(onRecorded).toHaveBeenCalledTimes(1)
    expect(track.stop).toHaveBeenCalled()
    expect(audio.closed).toBe(1)
    expect(button(container).textContent).toBe('Tap to speak your request')
  })

  it('a pause shorter than the quiet spell doesn’t stop it', async () => {
    const { onRecorded } = await listening()
    audio.level = QUIET * 5
    await wait(500)
    audio.level = 0
    await wait(SILENCE_MS - 2 * CHECK_MS)
    audio.level = QUIET * 5
    await wait(500)
    audio.level = 0
    await wait(SILENCE_MS - 2 * CHECK_MS)

    expect(onRecorded).not.toHaveBeenCalled()
  })

  it('keeps listening through quiet before any speech', async () => {
    const { container, track, onRecorded } = await listening()

    await wait(MAX_MS - CHECK_MS)

    expect(onRecorded).not.toHaveBeenCalled()
    expect(track.stop).not.toHaveBeenCalled()
    expect(button(container).textContent).toBe('Listening… tap to stop')
  })

  it('stops at its longest, however long the speech', async () => {
    const { track, onRecorded } = await listening()
    audio.level = QUIET * 5

    await wait(MAX_MS - CHECK_MS)
    expect(onRecorded).not.toHaveBeenCalled()
    await wait(CHECK_MS)

    expect(onRecorded).toHaveBeenCalledTimes(1)
    expect(track.stop).toHaveBeenCalled()
    expect(audio.closed).toBe(1)
  })

  it('stops for good: nothing more is handed over once it has stopped', async () => {
    const { container, onRecorded } = await listening()
    await tap(container)
    audio.level = QUIET * 5
    await wait(MAX_MS * 2)

    expect(onRecorded).toHaveBeenCalledTimes(1)
  })

  it('still records where the browser has no Web Audio, stopping on a tap or at its longest', async () => {
    const mic = microphone()
    vi.stubGlobal('AudioContext', undefined)
    const onRecorded = vi.fn()
    const { container } = render(<RecordButton onRecorded={onRecorded} />)
    await tap(container)
    await mic.open()
    expect(button(container).textContent).toBe('Listening… tap to stop')

    await wait(MAX_MS)

    expect(onRecorded).toHaveBeenCalledTimes(1)
    expect(mic.track.stop).toHaveBeenCalled()
  })

  it('still records, stopping on a tap or at its longest, when Web Audio fails to start', async () => {
    const mic = microphone()
    vi.stubGlobal('AudioContext', class extends FakeAudioContext {
      createMediaStreamSource() { throw new Error('Not allowed') }
    })
    const onRecorded = vi.fn()
    const { container } = render(<RecordButton onRecorded={onRecorded} />)
    await tap(container)
    await mic.open()
    expect(button(container).textContent).toBe('Listening… tap to stop')

    await wait(MAX_MS)

    expect(onRecorded).toHaveBeenCalledTimes(1)
    expect(mic.track.stop).toHaveBeenCalled()
    expect(audio.closed).toBe(1)
  })

  it('says so plainly, and releases the microphone, when the browser can\'t record it', async () => {
    const { track, open } = microphone()
    vi.stubGlobal('MediaRecorder', class { constructor() { throw new Error('No codec') } })
    const onFailed = vi.fn()
    const { container } = render(<RecordButton onRecorded={vi.fn()} onFailed={onFailed} />)

    await tap(container)
    await open()

    expect(container.querySelector('.problem').textContent).toBe("The microphone can't be recorded here: No codec")
    expect(onFailed).not.toHaveBeenCalled() // another try won't help: planning from what's typed, or nothing, goes on
    expect(track.stop).toHaveBeenCalled()
    expect(audio.closed).toBe(1)
    expect(button(container).textContent).toBe('Tap to speak your request')
  })

  it('records nothing when tapped again before the microphone opened, as when its permission is asked', async () => {
    const { track, open } = microphone()
    const onRecorded = vi.fn()
    const { container } = render(<RecordButton onRecorded={onRecorded} />)

    await tap(container)
    await tap(container)
    await open()

    expect(onRecorded).not.toHaveBeenCalled()
    expect(track.stop).toHaveBeenCalled()
    expect(audio.closed).toBe(1)
    expect(button(container).textContent).toBe('Tap to speak your request')
  })

  it('says it didn\'t catch that, and hands over nothing, when the browser recorded nothing', async () => {
    FakeRecorder.heard = [new Blob([])]
    const onFailed = vi.fn()
    const mic = microphone()
    const onRecorded = vi.fn()
    const { container } = render(<RecordButton onRecorded={onRecorded} onFailed={onFailed} />)
    await tap(container)
    await mic.open()

    await tap(container)

    expect(onRecorded).not.toHaveBeenCalled()
    expect(onFailed).toHaveBeenCalledTimes(1)
    expect(container.querySelector('.problem').textContent).toBe(NOT_CAUGHT)
    expect(mic.track.stop).toHaveBeenCalled()
  })

  it('resumes its audio context in the tap itself, before the microphone opens, so a WebView doesn\'t keep it suspended', async () => {
    microphone()
    const { container } = render(<RecordButton onRecorded={vi.fn()} />)

    await tap(container)

    expect(audio.resumed).toBe(1)
  })

  it('records in the first type the browser supports, best first', async () => {
    FakeRecorder.supported = ['audio/mp4', 'audio/webm']
    const onRecorded = vi.fn()
    const { container } = await listening(onRecorded)

    await tap(container)

    expect(onRecorded.mock.calls[0][0].type).toBe('audio/webm')

    cleanup()
    FakeRecorder.supported = ['audio/mp4']
    const again = await listening()
    await tap(again.container)
    expect(again.onRecorded.mock.calls[0][0].type).toBe('audio/mp4')
  })

  it('releases the microphone, and hands over nothing, when the page goes away mid-recording', async () => {
    const { track, onRecorded } = await listening()

    await act(async () => window.dispatchEvent(new Event('pagehide')))

    expect(track.stop).toHaveBeenCalled()
    expect(audio.closed).toBe(1)
    expect(onRecorded).not.toHaveBeenCalled()
  })

  it('releases the microphone, and hands over nothing, when it is taken off the page mid-recording', async () => {
    const { track, onRecorded, unmount } = await listening()

    unmount()

    expect(track.stop).toHaveBeenCalled()
    expect(audio.closed).toBe(1)
    expect(onRecorded).not.toHaveBeenCalled()
  })

  it('releases the microphone when the page goes away while it is opening', async () => {
    const { track, open } = microphone()
    const { unmount } = render(<RecordButton onRecorded={vi.fn()} />)
    await act(async () => fireEvent.click(document.querySelector('ion-button')))

    unmount()
    await open()

    expect(track.stop).toHaveBeenCalled()
  })

  it('says so plainly when the microphone is refused or missing, without holding up the run', async () => {
    vi.stubGlobal('navigator', { mediaDevices: { getUserMedia: async () => { throw new Error('Permission denied') } } })
    vi.stubGlobal('isSecureContext', true)
    vi.stubGlobal('AudioContext', FakeAudioContext)
    const onFailed = vi.fn()
    const { container } = render(<RecordButton onRecorded={vi.fn()} onFailed={onFailed} />)

    await tap(container)

    expect(container.querySelector('.problem').textContent).toBe("The microphone isn't available: Permission denied")
    expect(onFailed).not.toHaveBeenCalled()
    expect(audio.closed).toBe(1)
    expect(button(container).textContent).toBe('Tap to speak your request')
  })
})
