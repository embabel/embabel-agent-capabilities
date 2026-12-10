import { afterEach, describe, expect, it, vi } from 'vitest'
import { followRun } from './api.js'

/** Stands in for the browser's EventSource: the test plays the server. */
class FakeEventSource {
  static CONNECTING = 0
  static OPEN = 1
  static CLOSED = 2
  static latest = null

  constructor(url) {
    this.url = url
    this.readyState = FakeEventSource.CONNECTING
    this.listeners = {}
    FakeEventSource.latest = this
  }

  addEventListener(name, listener) {
    this.listeners[name] = listener
  }

  close() {
    this.readyState = FakeEventSource.CLOSED
  }

  emit(name, data) {
    this.listeners[name]({ data: JSON.stringify(data) })
  }

  fail(readyState) {
    this.readyState = readyState
    this.onerror?.({})
  }
}

describe('followRun', () => {
  afterEach(() => vi.unstubAllGlobals())

  const follow = () => {
    vi.stubGlobal('EventSource', FakeEventSource)
    const handlers = { onStep: vi.fn(), onMeal: vi.fn(), onFailed: vi.fn() }
    followRun('run-1', handlers)
    return { handlers, events: FakeEventSource.latest }
  }

  it('passes on each step, then the meal, and stops following', () => {
    const { handlers, events } = follow()

    events.emit('step', { step: 'findIngredients', state: 'done' })
    events.emit('meal', { photoId: 'photo.png' })

    expect(events.url).toBe('api/runs/run-1/events')
    expect(handlers.onStep).toHaveBeenCalledWith({ step: 'findIngredients', state: 'done' })
    expect(handlers.onMeal).toHaveBeenCalledWith({ photoId: 'photo.png' })
    expect(events.readyState).toBe(FakeEventSource.CLOSED)
  })

  it('waits while the browser reconnects', () => {
    const { handlers, events } = follow()

    events.fail(FakeEventSource.CONNECTING)

    expect(handlers.onFailed).not.toHaveBeenCalled()
  })

  it('says so when the run can no longer be followed, such as after the app restarted', () => {
    const { handlers, events } = follow()

    events.fail(FakeEventSource.CLOSED)

    expect(handlers.onFailed).toHaveBeenCalledWith({ message: expect.stringContaining('lost track of this run') })
  })
})
