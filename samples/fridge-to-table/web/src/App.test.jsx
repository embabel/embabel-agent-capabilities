import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, waitFor } from '@testing-library/react'
import { helloResponse, serverThat } from './test/servers.js'
import { goBack, phoneBack, press, renderApp, showing, shown, typeRequest } from './test/app.js'

const native = vi.hoisted(() => ({ is: false }))
vi.mock('@capacitor/core', () => ({ Capacitor: { isNativePlatform: () => native.is } }))
vi.mock('@capacitor/camera', () => ({
  Camera: { takePhoto: vi.fn(async () => ({ webPath: 'https://localhost/_capacitor_file_/photo.jpg' })) },
}))

// Ionic's textarea, as a plain one: jsdom doesn't run Ionic's own input events, which these tests type through
vi.mock('@ionic/react', async (actual) => ({
  ...(await actual()),
  IonTextarea: ({ value, placeholder, disabled, onIonInput }) => (
    <textarea value={value} placeholder={placeholder} disabled={disabled} onChange={(event) => onIonInput({ detail: { value: event.target.value } })} />
  ),
}))

const { default: App } = await import('./App.jsx')

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  localStorage.clear()
  native.is = false
  window.history.replaceState(null, '', '/')
})

// The start page's toolbar button (Ionic moves its aria-label inside once it loads)
const serverButton = (container) => shown(container).querySelector('ion-toolbar ion-buttons ion-button')
const START = 'Fridge to Table'
const RESULTS = 'Your meal'

const meal = {
  photoIds: ['photo-1'],
  request: { text: 'Soup', note: 'Typed' },
  ingredients: { photos: [], note: 'Found by the detector' },
  recipe: { recipe: { title: 'Soup', minutes: 10, ingredients: ['water'], steps: ['Boil'] }, note: 'Written by the chat model' },
  tips: { chosen: [] },
  audio: { id: 'voice-1', note: 'Read by the voice model', intro: 'Hey, soup, man.' },
}

/** An API whose runs start at once and whose events the test sends; each run's stream is kept, in order. */
function api() {
  const runs = []
  vi.stubGlobal('fetch', vi.fn(async (url) => (url.includes('_capacitor_file_')
    ? new Response('jpeg')
    : new Response(JSON.stringify({ id: `run-${runs.length + 1}` }), { status: 202 }))))
  vi.stubGlobal('EventSource', class {
    constructor(url) {
      this.url = url
      this.listeners = {}
      this.closed = false
      runs.push(this)
    }

    addEventListener(name, handler) { this.listeners[name] = handler }

    close() { this.closed = true }

    /** Sends an event, as the server would: a closed stream gets none. */
    send(name, data) {
      if (!this.closed) return act(async () => this.listeners[name]({ data: JSON.stringify(data) }))
      return Promise.resolve()
    }
  })
  return runs
}

/** In a browser: a photo, something typed, then Plan a meal, which shows the results page. */
async function planned(container, request = 'Soup') {
  await act(async () => fireEvent.change(shown(container).querySelector('input[type=file]'), {
    target: { files: [new File(['jpeg'], 'fridge.jpg', { type: 'image/jpeg' })] },
  }))
  await typeRequest(shown(container), request)
  await press(container, 'Plan a meal')
  await showing(container, RESULTS)
}

describe('App', () => {
  it('goes straight to planning in a browser, with no server to set', async () => {
    const { container } = await renderApp(<App />)

    expect(container.querySelector('.server-screen')).toBeNull()
    expect(container.querySelector('input[type=file]')).not.toBeNull()
    expect(serverButton(container)).toBeNull()
  })

  it('shows a kitchen picture at the top of the start, above the photos, as decoration only', async () => {
    const { container } = await renderApp(<App />)

    const header = shown(container).querySelector('ion-content img.start-header')
    expect(header.getAttribute('src')).toMatch(/start-header.*\.webp$/)
    expect(header.getAttribute('alt')).toBe('')
    // Before the list with the photo picker: the first thing in the content after the iOS large title
    expect(header.nextElementSibling.matches('ion-list')).toBe(true)
    expect(header.nextElementSibling.querySelector('ion-item.photo-picker')).not.toBeNull()
  })

  it('asks for the server at first launch in the Android app, tests it, then plans', async () => {
    native.is = true
    vi.stubGlobal('fetch', serverThat({ hello: helloResponse() }))
    const { container } = await renderApp(<App />)
    expect(container.querySelector('.server-screen')).not.toBeNull()
    expect(serverButton(container)).toBeNull()

    fireEvent.change(container.querySelector('.server-field input'), { target: { value: 'https://kitchen.example.ts.net' } })
    await press(container, 'Use this server')

    await waitFor(() => expect(container.querySelector('.server-screen')).toBeNull())
    expect(container.querySelector('ion-item.photo-picker')).not.toBeNull()
  })

  it('remembers the server, and lets it be changed from the toolbar', async () => {
    native.is = true
    localStorage.setItem('fridge-to-table.server', 'https://kitchen.example.ts.net')
    const { container } = await renderApp(<App />)
    expect(container.querySelector('.server-screen')).toBeNull()

    await act(async () => serverButton(container).click())
    expect(container.querySelector('.server-field input').value).toBe('https://kitchen.example.ts.net')
    await press(container, 'Keep')

    expect(container.querySelector('.server-screen')).toBeNull()
  })

  it('shows the meal with what was asked in the first card, the notes as notes and the first line on top', async () => {
    native.is = true
    localStorage.setItem('fridge-to-table.server', 'https://kitchen.example.ts.net')
    const runs = api()
    const { container } = await renderApp(<App />)
    await act(async () => shown(container).querySelector('ion-item.photo-picker').click())
    await press(container, 'Plan a meal')
    await showing(container, RESULTS)

    await runs[0].send('meal', { ...meal, request: { text: 'Something quick' }, ingredients: { photos: [{ photoId: 'photo-1', found: [{ label: 'egg', box: { left: 0.1, top: 0.1, right: 0.4, bottom: 0.4 } }] }], note: 'Found by the detector' } })
    await runs[0].send('picture', { id: 'dish-1', note: 'Drawn by the image model' })

    const page = shown(container)
    expect(page.querySelector('ion-card-subtitle').textContent).toBe('You asked: “Something quick”')
    expect(page.querySelector('ion-card-subtitle').closest('ion-card-header').querySelector('ion-card-title').textContent).toBe('In your fridge')
    expect(page.querySelector('.marked img').getAttribute('src')).toBe('https://kitchen.example.ts.net/api/media/photo-1')
    expect(page.querySelectorAll('.marked .box')).toHaveLength(1)
    expect([...page.querySelectorAll('ion-note')].map((each) => each.textContent))
      .toEqual(['Found by the detector', 'Written by the chat model', 'Drawn by the image model', 'Read by the voice model'])
    // Walter's first line sits right under the "In your fridge" title, inside the first card's header
    const title = page.querySelector('ion-card-title')
    expect(title.nextElementSibling.className).toBe('intro')
    expect(page.querySelector('.intro').closest('ion-card-header')).toBe(title.closest('ion-card-header'))
    expect(page.querySelector('.intro').textContent).toBe('“Hey, soup, man.”')
  })

  it('lists what the photos show that isn\'t food in one line under them', async () => {
    const runs = api()
    const { container } = await renderApp(<App />)
    await planned(container, '')

    await runs[0].send('meal', { ...meal, ingredients: { photos: [], notFood: ['toothpaste', 'dish soap'], note: 'Found by the detector' } })

    const line = shown(container).querySelector('.not-food')
    expect(line.textContent).toBe('Not food: toothpaste, dish soap')
    expect(line.closest('ion-card').querySelector('ion-card-title').textContent).toBe('In your fridge')
    expect(line.previousElementSibling.className).toContain('marked-row')
  })

  it('says nothing of what was asked in the result when nothing was', async () => {
    const runs = api()
    const { container } = await renderApp(<App />)
    await planned(container, '')

    await runs[0].send('meal', {
      ...meal, request: { text: '', note: 'None' }, audio: { id: null, note: 'Not read' }, ingredients: { ...meal.ingredients, notFood: [] },
    })

    expect(shown(container).querySelector('ion-card ion-card-title').textContent).toBe('In your fridge')
    expect(shown(container).querySelector('ion-card').querySelector('ion-card-subtitle')).toBeNull()
    expect(shown(container).textContent).not.toContain('You asked')
    expect(shown(container).querySelector('audio')).toBeNull()
    expect(shown(container).querySelector('.narration-card').textContent).toContain('Not read')
    expect(shown(container).querySelector('.not-food')).toBeNull()   // nothing but food (the server's empty list), so no line for it
  })

  describe('an empty fridge', () => {
    const photo = (found) => ({ photoId: 'photo-1', found, markedPhotoId: null })
    const egg = { label: 'egg', box: { left: 0.1, top: 0.1, right: 0.4, bottom: 0.4 } }

    /** The results page once a meal with these ingredients has come. */
    async function withIngredients(ingredients) {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)
      await runs[0].send('meal', { ...meal, ingredients })
      return shown(container)
    }

    it('shows an empty fridge above the photos when no food was found in any of them', async () => {
      const page = await withIngredients({ photos: [photo([]), { ...photo([]), photoId: 'photo-2' }], note: 'No ingredients found', ran: true })

      const empty = page.querySelector('ion-card img.fridge-empty')
      expect(empty.getAttribute('src')).toMatch(/fridge-empty.*\.webp$/)
      expect(empty.getAttribute('alt')).toBe('')
      // In the first card, before the photos, which still show
      expect(empty.closest('ion-card').querySelector('ion-card-title').textContent).toBe('In your fridge')
      expect(empty.nextElementSibling.matches('.marked-row')).toBe(true)
      expect(page.querySelectorAll('.marked img')).toHaveLength(1)
    })

    it('shows no empty fridge when food was found in any photo', async () => {
      const page = await withIngredients({ photos: [photo([]), { ...photo([egg]), photoId: 'photo-2' }], note: '1 ingredient found', ran: true })

      expect(page.querySelector('.fridge-empty')).toBeNull()
    })

    it("shows no empty fridge when the photos couldn't be looked at, as nothing is known", async () => {
      const page = await withIngredients({ photos: [], note: 'No ingredients found: no model', ran: false })

      expect(page.querySelector('.fridge-empty')).toBeNull()
    })
  })

  describe('the results page', () => {
    it('comes on Plan a meal, with a back button, and shows the steps as they go', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)

      await planned(container)

      expect(window.location.pathname).toBe('/results')
      expect(shown(container).querySelector('ion-toolbar ion-back-button')).not.toBeNull()
      await runs[0].send('step', { step: 'findIngredients', state: 'running', model: 'qwen3-vl-4b' })
      expect(shown(container).querySelector('[data-step="findIngredients"]')).not.toBeNull()
    })

    it('goes back to a fresh start, with the server address kept', async () => {
      native.is = true
      localStorage.setItem('fridge-to-table.server', 'https://kitchen.example.ts.net')
      const runs = api()
      const { container } = await renderApp(<App />)
      await act(async () => shown(container).querySelector('ion-item.photo-picker').click())
      await typeRequest(shown(container), 'Soup')
      expect(shown(container).querySelector('textarea').value).toBe('Soup')
      await press(container, 'Plan a meal')
      await showing(container, RESULTS)
      await runs[0].send('meal', meal)

      await goBack(container)
      await showing(container, START)

      const start = shown(container)
      expect(window.location.pathname).toBe('/')
      expect(start.querySelector('.thumbnails')).toBeNull()
      expect(start.querySelector('textarea').value).toBe('')
      expect(start.querySelector('ion-item.photo-picker').textContent).toBe('Photograph your fridge')
      expect([...start.querySelectorAll('ion-button')].find((each) => each.textContent.includes('Plan a meal')).disabled).toBe(true)
      expect(start.querySelector('.server-screen')).toBeNull()
      expect(localStorage.getItem('fridge-to-table.server')).toBe('https://kitchen.example.ts.net')
      expect(serverButton(container)).not.toBeNull()
    })

    it('goes back to a fresh start with the phone\'s back button too', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)
      await runs[0].send('meal', meal)

      await phoneBack()
      await showing(container, START)

      expect(shown(container).querySelector('.thumbnails')).toBeNull()
      expect(shown(container).querySelector('textarea').value).toBe('')
      expect(runs[0].closed).toBe(true)
    })

    it('stops following a run that was still going when the person went back', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)
      await runs[0].send('step', { step: 'findIngredients', state: 'running', model: 'qwen3-vl-4b' })

      await goBack(container)
      await showing(container, START)

      expect(runs[0].closed).toBe(true)
      await runs[0].send('meal', meal)
      expect(shown(container).querySelector('ion-card')).toBeNull()
      expect(shown(container).querySelector('[data-step]')).toBeNull()
      expect(container.textContent).not.toContain('Boil')
    })

    it('doesn\'t follow a run whose start was still on its way when the person went back, nor say it failed', async () => {
      const answers = []
      vi.stubGlobal('fetch', vi.fn(() => new Promise((resolve, reject) => answers.push({ resolve, reject }))))
      const followed = vi.fn()
      vi.stubGlobal('EventSource', class {
        constructor(url) { followed(url) }
        addEventListener() {}
        close() {}
      })
      const { container } = await renderApp(<App />)
      await planned(container)
      await goBack(container)
      await showing(container, START)

      await act(async () => answers[0].resolve(new Response(JSON.stringify({ id: 'run-1' }), { status: 202 })))
      expect(followed).not.toHaveBeenCalled()

      await planned(container)
      await goBack(container)
      await showing(container, START)
      await act(async () => answers[1].reject(new Error('Network down')))
      expect(container.querySelector('[role=alert]')).toBeNull()
    })

    it('says on the results page why a run failed', async () => {
      vi.stubGlobal('fetch', vi.fn(async () => { throw new TypeError('Failed to fetch') }))
      const { container } = await renderApp(<App />)

      await planned(container)

      await waitFor(() => expect(shown(container).querySelector('[role=alert]').textContent).toBe("The app didn't answer: Failed to fetch"))
    })

    it('goes to the start when opened at its address with no run', async () => {
      window.history.replaceState(null, '', '/results')

      const { container } = await renderApp(<App />)

      await waitFor(() => expect(window.location.pathname).toBe('/'))
      await showing(container, START)
    })
  })

  describe('the picture, which follows the meal', () => {
    it('shows the recipe and its reading at once, with a spinner where the picture goes, then the picture', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)

      await runs[0].send('meal', meal)

      const page = shown(container)
      expect(page.textContent).toContain('Boil')
      expect(page.querySelector('audio').getAttribute('src')).toBe('api/media/voice-1')
      expect(page.querySelector('.dish-card .dish-drawing ion-spinner')).not.toBeNull()
      expect(page.querySelector('.dish-card img.dish')).toBeNull()

      await runs[0].send('picture', { id: 'dish-1', note: 'Drawn by the image model' })

      expect(page.querySelector('.dish-card ion-spinner')).toBeNull()
      expect(page.querySelector('.dish-card img.dish').getAttribute('src')).toBe('api/media/dish-1')
      expect(page.querySelector('.dish-card img.dish').getAttribute('alt')).toBe('Soup')
      expect(page.querySelector('.dish-card').textContent).toContain('Drawn by the image model')
    })

    it('a new plan starts again with a spinner, not the last run\'s picture or failure', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)
      await runs[0].send('meal', meal)
      await runs[0].send('pictureFailed', { message: 'No picture: it broke' })
      await goBack(container)
      await showing(container, START)

      await planned(container)
      expect(shown(container).querySelector('.dish-card')).toBeNull()
      await runs[1].send('meal', meal)

      expect(shown(container).querySelector('.dish-card .dish-drawing ion-spinner')).not.toBeNull()
      expect(shown(container).querySelector('.dish-card').textContent).not.toContain('it broke')
    })

    it('says in its card why a picture failed, and the meal stands', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)
      await runs[0].send('meal', meal)

      await runs[0].send('pictureFailed', { message: 'No picture: The model failed' })

      const page = shown(container)
      expect(page.querySelector('.dish-card ion-spinner')).toBeNull()
      expect(page.querySelector('.dish-card img.dish')).toBeNull()
      expect(page.querySelector('.dish-card').textContent).toBe('No picture: The model failed')
      expect(page.querySelector('[role=alert]')).toBeNull()
      expect(page.textContent).toContain('Boil')
      expect(page.querySelector('audio').getAttribute('src')).toBe('api/media/voice-1')
    })
  })

  describe('the spoken recipe, which plays by itself', () => {
    const toggle = (container) => shown(container).querySelector('ion-button.narration-toggle')

    it('is primed in the Plan a meal tap, before the run has even started', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await act(async () => fireEvent.change(shown(container).querySelector('input[type=file]'), {
        target: { files: [new File(['jpeg'], 'fridge.jpg', { type: 'image/jpeg' })] },
      }))
      const play = vi.mocked(HTMLMediaElement.prototype.play)
      play.mockClear()
      let primed = null
      play.mockImplementationOnce(function play() {
        primed = this.src
        return Promise.resolve()
      })

      // Synchronously, in the tap's own handler: no act() to let anything else run first
      ;[...shown(container).querySelectorAll('ion-button')].find((each) => each.textContent.includes('Plan a meal')).click()

      expect(play).toHaveBeenCalledTimes(1)
      expect(primed).toMatch(/^data:audio\/wav;base64,/)
      expect(fetch).toHaveBeenCalledTimes(1) // the run is asked for in the same tap, after
      await showing(container, RESULTS)
      expect(runs).toHaveLength(1)
    })

    it('plays as soon as the reading is ready, and pauses and plays again from its button', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)
      const play = vi.mocked(HTMLMediaElement.prototype.play)
      play.mockClear()

      await runs[0].send('meal', meal)

      expect(play).toHaveBeenCalledTimes(1)
      expect(play.mock.contexts[0].getAttribute('src')).toBe('api/media/voice-1')
      expect(toggle(container).textContent).toBe('Pause')

      await act(async () => toggle(container).click())
      expect(toggle(container).textContent).toBe('Play')

      await act(async () => toggle(container).click())
      expect(toggle(container).textContent).toBe('Pause')

      const audio = shown(container).querySelector('audio')
      Object.defineProperty(audio, 'ended', { value: true, configurable: true })
      await act(async () => audio.dispatchEvent(new Event('ended')))
      expect(toggle(container).textContent).toBe('Play again')
      delete audio.ended
    })

    it('offers "Tap to hear the recipe" when the browser won\'t let it start, and plays on the tap', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)
      const play = vi.mocked(HTMLMediaElement.prototype.play)
      play.mockImplementationOnce(() => Promise.reject(new DOMException('play() needs a gesture', 'NotAllowedError')))

      await runs[0].send('meal', meal)

      await waitFor(() => expect(toggle(container).textContent).toBe('Tap to hear the recipe'))
      expect(shown(container).querySelector('.narration').textContent).toContain("The browser didn't let the recipe play by itself.")

      await act(async () => toggle(container).click())
      expect(toggle(container).textContent).toBe('Pause')
    })

    it('says why when the reading can\'t be played at all', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)
      vi.mocked(HTMLMediaElement.prototype.play).mockImplementationOnce(() => Promise.reject(new DOMException('No supported source', 'NotSupportedError')))

      await runs[0].send('meal', meal)

      await waitFor(() => expect(shown(container).querySelector('.narration [role=alert]').textContent)
        .toBe("The recipe's reading wouldn't play: No supported source"))
      expect(toggle(container).textContent).toBe('Try again')
    })

    it('clears why it wouldn\'t play once "Try again" plays it', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)
      vi.mocked(HTMLMediaElement.prototype.play).mockImplementationOnce(() => Promise.reject(new DOMException('The network dropped', 'NetworkError')))
      await runs[0].send('meal', meal)
      await waitFor(() => expect(toggle(container).textContent).toBe('Try again'))

      await act(async () => toggle(container).click())

      expect(toggle(container).textContent).toBe('Pause')
      expect(shown(container).querySelector('.narration [role=alert]')).toBeNull()
    })

    it('says nothing, and offers no button yet, when the start of the reading is cut short', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)
      vi.mocked(HTMLMediaElement.prototype.play).mockImplementationOnce(() => Promise.reject(new DOMException('Interrupted', 'AbortError')))

      await runs[0].send('meal', meal)

      expect(shown(container).querySelector('.narration [role=alert]')).toBeNull()
      expect(shown(container).querySelector('.narration').textContent).not.toContain('by itself')
      expect(toggle(container).textContent).toBe('Play')
    })

    it('pauses the silence that primes it when no reading has come', async () => {
      api()
      const { container } = await renderApp(<App />)
      const pause = vi.mocked(HTMLMediaElement.prototype.pause)
      await act(async () => fireEvent.change(shown(container).querySelector('input[type=file]'), {
        target: { files: [new File(['jpeg'], 'fridge.jpg', { type: 'image/jpeg' })] },
      }))
      pause.mockClear()

      await press(container, 'Plan a meal')
      await showing(container, RESULTS)

      await waitFor(() => expect(pause).toHaveBeenCalled())
    })

    it('has no controls for a meal with no reading', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)
      const play = vi.mocked(HTMLMediaElement.prototype.play)
      play.mockClear()

      await runs[0].send('meal', { ...meal, audio: { id: null, note: 'No voice model', intro: null } })

      expect(shown(container).querySelector('.narration')).toBeNull()
      expect(shown(container).textContent).toContain('No voice model')
      expect(play).not.toHaveBeenCalled()
    })

    it('isn\'t started again when a dropped connection sends the meal again', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)
      await runs[0].send('meal', meal)
      await act(async () => toggle(container).click())
      expect(toggle(container).textContent).toBe('Play')
      const play = vi.mocked(HTMLMediaElement.prototype.play)
      play.mockClear()

      // The browser reconnects, and the app sends the run again from the start
      await runs[0].send('meal', meal)

      expect(play).not.toHaveBeenCalled()
      expect(toggle(container).textContent).toBe('Play')
    })

    it('doesn\'t start by itself once the person has muted it', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)
      await runs[0].send('meal', meal)
      shown(container).querySelector('audio').muted = true
      await goBack(container)
      await showing(container, START)
      await planned(container)
      const play = vi.mocked(HTMLMediaElement.prototype.play)
      play.mockClear()

      await runs[1].send('meal', meal)

      expect(play).not.toHaveBeenCalled()
      expect(toggle(container).textContent).toBe('Play')
      expect(shown(container).querySelector('.narration').textContent).toContain("Muted, so it didn't start by itself.")
    })

    it('doesn\'t start by itself with its volume at nothing either', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)
      await runs[0].send('meal', meal)
      shown(container).querySelector('audio').volume = 0
      await goBack(container)
      await showing(container, START)
      await planned(container)
      const play = vi.mocked(HTMLMediaElement.prototype.play)
      play.mockClear()

      await runs[1].send('meal', { ...meal, audio: { ...meal.audio, id: 'voice-2' } })

      expect(play).not.toHaveBeenCalled()
      expect(shown(container).querySelector('.narration').textContent).toContain("Muted, so it didn't start by itself.")
    })

    it('stops when the person goes back', async () => {
      const runs = api()
      const { container } = await renderApp(<App />)
      await planned(container)
      await runs[0].send('meal', meal)
      const audio = shown(container).querySelector('audio')
      const pause = vi.mocked(HTMLMediaElement.prototype.pause)
      pause.mockClear()

      await goBack(container)
      await showing(container, START)

      expect(pause).toHaveBeenCalled()
      expect(audio.hasAttribute('src')).toBe(false)
    })
  })
})
