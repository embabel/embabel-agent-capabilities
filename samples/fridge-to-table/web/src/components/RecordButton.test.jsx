import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render } from '@testing-library/react'
import RecordButton from './RecordButton.jsx'

/** Stands in for the browser's MediaRecorder: stopping it hands over what it heard, as a browser does. */
class FakeRecorder {
  static heard = [new Blob(['sound'])]
  mimeType = 'audio/webm'
  start() {}
  stop() {
    FakeRecorder.heard.forEach((data) => this.ondataavailable({ data }))
    this.onstop()
  }
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  FakeRecorder.heard = [new Blob(['sound'])]
})

/** A microphone that opens when the test says, and a track that knows whether it was stopped. */
function microphone() {
  const track = { stop: vi.fn() }
  let open
  const opening = new Promise((resolve) => { open = () => resolve({ getTracks: () => [track] }) })
  vi.stubGlobal('navigator', { mediaDevices: { getUserMedia: () => opening } })
  vi.stubGlobal('MediaRecorder', FakeRecorder)
  return { track, open: () => act(async () => open()) }
}

const button = (container) => container.querySelector('ion-button')

describe('RecordButton', () => {
  it('records while held, and hands over the recording when let go', async () => {
    const { track, open } = microphone()
    const onRecorded = vi.fn()
    const { container } = render(<RecordButton onRecorded={onRecorded} />)

    fireEvent.pointerDown(button(container))
    await open()
    expect(button(container).textContent).toContain('let go to stop')
    fireEvent.pointerUp(button(container))

    expect(onRecorded).toHaveBeenCalledWith(expect.any(Blob))
    expect(onRecorded.mock.calls[0][0].type).toBe('audio/webm')
    expect(track.stop).toHaveBeenCalled()
  })

  it('records nothing when let go before the microphone opened, as when its permission is asked', async () => {
    const { track, open } = microphone()
    const onRecorded = vi.fn()
    const { container } = render(<RecordButton onRecorded={onRecorded} />)

    fireEvent.pointerDown(button(container))
    fireEvent.pointerUp(button(container))
    await open()

    expect(onRecorded).not.toHaveBeenCalled()
    expect(track.stop).toHaveBeenCalled()
    expect(button(container).textContent).toContain('Hold to speak')
  })

  it('hands over nothing when the browser heard nothing', async () => {
    FakeRecorder.heard = [new Blob([])]
    const { open } = microphone()
    const onRecorded = vi.fn()
    const { container } = render(<RecordButton onRecorded={onRecorded} />)

    fireEvent.pointerDown(button(container))
    await open()
    fireEvent.pointerUp(button(container))

    expect(onRecorded).not.toHaveBeenCalled()
  })
})
