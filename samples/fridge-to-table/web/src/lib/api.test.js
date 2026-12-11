import { afterEach, describe, expect, it, vi } from 'vitest'

const native = vi.hoisted(() => ({ is: false }))
vi.mock('@capacitor/core', () => ({ Capacitor: { isNativePlatform: () => native.is } }))

const { followRun, mediaUrl, startRun } = await import('./api.js')
const { saveServer } = await import('./server.js')

afterEach(() => {
  native.is = false
  localStorage.clear()
})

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
    const handlers = { onStep: vi.fn(), onMeal: vi.fn(), onPicture: vi.fn(), onPictureFailed: vi.fn(), onFailed: vi.fn() }
    followRun('run-1', handlers)
    return { handlers, events: FakeEventSource.latest }
  }

  it('passes on each step, then the meal, then its picture, and stops following', () => {
    const { handlers, events } = follow()

    events.emit('step', { step: 'findIngredients', state: 'done' })
    events.emit('meal', { photoId: 'photo.png' })

    expect(events.url).toBe('api/runs/run-1/events')
    expect(handlers.onStep).toHaveBeenCalledWith({ step: 'findIngredients', state: 'done' })
    expect(handlers.onMeal).toHaveBeenCalledWith({ photoId: 'photo.png' })
    expect(events.readyState).not.toBe(FakeEventSource.CLOSED)

    events.emit('picture', { id: 'dish.png', note: 'Drawn' })

    expect(handlers.onPicture).toHaveBeenCalledWith({ id: 'dish.png', note: 'Drawn' })
    expect(events.readyState).toBe(FakeEventSource.CLOSED)
  })

  it('passes on a failed picture after the meal, and stops following', () => {
    const { handlers, events } = follow()

    events.emit('meal', { photoId: 'photo.png' })
    events.emit('pictureFailed', { message: 'No picture: it broke' })

    expect(handlers.onPictureFailed).toHaveBeenCalledWith({ message: 'No picture: it broke' })
    expect(handlers.onFailed).not.toHaveBeenCalled()
    expect(events.readyState).toBe(FakeEventSource.CLOSED)
  })

  it('once the meal is shown, losing the run loses only the picture', () => {
    const { handlers, events } = follow()

    events.emit('meal', { photoId: 'photo.png' })
    events.fail(FakeEventSource.CLOSED)

    expect(handlers.onPictureFailed).toHaveBeenCalledWith({ message: expect.stringContaining('lost track of this run') })
    expect(handlers.onFailed).not.toHaveBeenCalled()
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

describe('startRun', () => {
  afterEach(() => vi.unstubAllGlobals())

  const answering = (status, body) => vi.stubGlobal('fetch', async () => new Response(body, { status }))

  it('answers the run id', async () => {
    answering(202, JSON.stringify({ id: 'run-1' }))

    await expect(startRun({ photos: [new Blob(['photo'])], request: 'Soup' })).resolves.toBe('run-1')
  })

  it('sends each photo as a photo part, in order', async () => {
    const fetch = vi.fn(async () => new Response(JSON.stringify({ id: 'run-1' }), { status: 202 }))
    vi.stubGlobal('fetch', fetch)

    await startRun({ photos: [new File(['top'], 'top.jpg'), new File(['drawer'], 'drawer.jpg')], request: 'Soup' })

    const sent = fetch.mock.calls[0][1].body.getAll('photo')
    expect(await Promise.all(sent.map((each) => each.text()))).toEqual(['top', 'drawer'])
  })

  it("says why the app refused, in the app's words", async () => {
    answering(415, JSON.stringify({ status: 415, error: 'Unsupported Media Type', message: 'The photo is empty' }))

    await expect(startRun({ photos: [new Blob([])], request: 'Soup' })).rejects.toThrow("The run didn't start: The photo is empty")
  })

  it('shows the status and body when the refusal is not the app’s', async () => {
    answering(502, 'Bad Gateway')

    await expect(startRun({ photos: [new Blob(['photo'])], request: 'Soup' })).rejects.toThrow("The run didn't start: 502 Bad Gateway")
  })
})

describe('in the Android app', () => {
  afterEach(() => vi.unstubAllGlobals())

  const inTheApp = () => {
    native.is = true
    saveServer('https://kitchen.example.ts.net')
  }

  it('starts the run on the saved server', async () => {
    inTheApp()
    const fetch = vi.fn(async () => new Response(JSON.stringify({ id: 'run-1' }), { status: 202 }))
    vi.stubGlobal('fetch', fetch)

    await startRun({ photos: [new Blob(['photo'])], request: 'Soup' })

    expect(fetch.mock.calls[0][0]).toBe('https://kitchen.example.ts.net/api/runs')
  })

  it('follows the run and fetches media from the saved server', () => {
    inTheApp()
    vi.stubGlobal('EventSource', FakeEventSource)

    followRun('run-1', { onStep: vi.fn(), onMeal: vi.fn(), onFailed: vi.fn() })

    expect(FakeEventSource.latest.url).toBe('https://kitchen.example.ts.net/api/runs/run-1/events')
    expect(mediaUrl('a b.png')).toBe('https://kitchen.example.ts.net/api/media/a%20b.png')
  })

  it('says to check the address when the server does not answer', async () => {
    inTheApp()
    vi.stubGlobal('fetch', async () => { throw new TypeError('Failed to fetch') })

    await expect(startRun({ photos: [new Blob(['photo'])], request: 'Soup' }))
      .rejects.toThrow("https://kitchen.example.ts.net didn't answer (Failed to fetch). Check the server address.")
  })
})

describe('in a browser', () => {
  afterEach(() => vi.unstubAllGlobals())

  it("says the app didn't answer when the request fails", async () => {
    vi.stubGlobal('fetch', async () => { throw new TypeError('Failed to fetch') })

    await expect(startRun({ photos: [new Blob(['photo'])], request: 'Soup' })).rejects.toThrow("The app didn't answer: Failed to fetch")
  })

  it('fetches media relative to the page', () => {
    expect(mediaUrl('photo.png')).toBe('api/media/photo.png')
  })
})
