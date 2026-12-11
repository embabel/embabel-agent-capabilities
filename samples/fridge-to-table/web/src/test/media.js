// jsdom has no media playback: an audio element here plays at once, as a browser that allows it does, and says so with
// its events. A test that needs a browser that refuses stubs play() itself.
import { afterEach, vi } from 'vitest'

function stubMedia() {
  vi.spyOn(HTMLMediaElement.prototype, 'play').mockImplementation(function play() {
    this.dispatchEvent(new Event('play'))
    this.dispatchEvent(new Event('playing'))
    return Promise.resolve()
  })
  vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(function pause() {
    this.dispatchEvent(new Event('pause'))
  })
  vi.spyOn(HTMLMediaElement.prototype, 'load').mockImplementation(() => {})
}

stubMedia()
// A test file's restoreAllMocks takes the stubs away: they come back for the next test
afterEach(stubMedia)
