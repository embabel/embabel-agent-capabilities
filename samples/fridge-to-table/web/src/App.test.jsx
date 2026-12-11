import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, waitFor } from '@testing-library/react'
import { helloResponse, serverThat } from './test/servers.js'

const native = vi.hoisted(() => ({ is: false }))
vi.mock('@capacitor/core', () => ({ Capacitor: { isNativePlatform: () => native.is } }))
vi.mock('@capacitor/camera', () => ({
  Camera: { takePhoto: vi.fn(async () => ({ webPath: 'https://localhost/_capacitor_file_/photo.jpg' })) },
}))

const { default: App } = await import('./App.jsx')

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  localStorage.clear()
  native.is = false
})

// The toolbar's one button (Ionic moves its aria-label inside once it loads)
const serverButton = (container) => container.querySelector('ion-toolbar ion-buttons ion-button')
const press = (container, text) => fireEvent.click([...container.querySelectorAll('ion-button')].find((each) => each.textContent.includes(text)))

describe('App', () => {
  it('goes straight to planning in a browser, with no server to set', () => {
    const { container } = render(<App />)

    expect(container.querySelector('.server-screen')).toBeNull()
    expect(container.querySelector('input[type=file]')).not.toBeNull()
    expect(serverButton(container)).toBeNull()
  })

  it('asks for the server at first launch in the Android app, tests it, then plans', async () => {
    native.is = true
    vi.stubGlobal('fetch', serverThat({ hello: helloResponse() }))
    const { container } = render(<App />)
    expect(container.querySelector('.server-screen')).not.toBeNull()
    expect(serverButton(container)).toBeNull()

    fireEvent.change(container.querySelector('.server-field input'), { target: { value: 'https://kitchen.example.ts.net' } })
    press(container, 'Use this server')

    await waitFor(() => expect(container.querySelector('.server-screen')).toBeNull())
    expect(container.querySelector('ion-item.photo-picker')).not.toBeNull()
  })

  it('remembers the server, and lets it be changed from the toolbar', () => {
    native.is = true
    localStorage.setItem('fridge-to-table.server', 'https://kitchen.example.ts.net')
    const { container } = render(<App />)
    expect(container.querySelector('.server-screen')).toBeNull()

    fireEvent.click(serverButton(container))
    expect(container.querySelector('.server-field input').value).toBe('https://kitchen.example.ts.net')
    press(container, 'Keep')

    expect(container.querySelector('.server-screen')).toBeNull()
  })

  it('keeps the server from being changed while a run is going', async () => {
    native.is = true
    localStorage.setItem('fridge-to-table.server', 'https://kitchen.example.ts.net')
    vi.stubGlobal('fetch', vi.fn(async (url) => (url.includes('_capacitor_file_')
      ? new Response('jpeg')
      : new Response(JSON.stringify({ id: 'run-1' }), { status: 202 }))))
    // The run's events never come, so it stays running
    vi.stubGlobal('EventSource', class { addEventListener() {} close() {} })
    const { container } = render(<App />)
    expect(serverButton(container).disabled).toBe(false)

    await act(async () => fireEvent.click(container.querySelector('ion-item.photo-picker')))
    await act(async () => press(container, 'Plan a meal'))

    expect(serverButton(container).disabled).toBe(true)
  })

  it('clears what was planned on one server once another is chosen, and keeps it when the same one is', async () => {
    native.is = true
    localStorage.setItem('fridge-to-table.server', 'https://kitchen.example.ts.net')
    // The camera's photo is served by the app; the server doesn't answer, so the run fails
    vi.stubGlobal('fetch', vi.fn(async (url) => {
      if (url.includes('_capacitor_file_')) return new Response('jpeg')
      throw new TypeError('Failed to fetch')
    }))
    const { container } = render(<App />)
    await act(async () => fireEvent.click(container.querySelector('ion-item.photo-picker')))
    await act(async () => press(container, 'Plan a meal'))
    expect(container.querySelector('[role=alert]').textContent).toContain("kitchen.example.ts.net didn't answer")

    // The server is still off: its test fails, so it is kept with Save anyway
    fireEvent.click(serverButton(container))
    press(container, 'Use this server')
    await waitFor(() => expect(container.querySelector('.server-result')).not.toBeNull())
    press(container, 'Save anyway')
    expect(container.querySelector('[role=alert]').textContent).toContain("kitchen.example.ts.net didn't answer")

    fireEvent.click(serverButton(container))
    fireEvent.change(container.querySelector('.server-field input'), { target: { value: 'https://pantry.example.ts.net' } })
    press(container, 'Use this server')
    await waitFor(() => expect(container.querySelector('.server-result')).not.toBeNull())
    press(container, 'Save anyway')
    expect(container.querySelector('[role=alert]')).toBeNull()
  })

  it('shows the meal with what was asked in the first card, and the notes as notes', async () => {
    native.is = true
    localStorage.setItem('fridge-to-table.server', 'https://kitchen.example.ts.net')
    vi.stubGlobal('fetch', vi.fn(async (url) => (url.includes('_capacitor_file_')
      ? new Response('jpeg')
      : new Response(JSON.stringify({ id: 'run-1' }), { status: 202 }))))
    const meal = {
      photoIds: ['photo-1'],
      request: { text: 'Something quick' },
      ingredients: { photos: [{ photoId: 'photo-1', found: [{ label: 'egg', box: { left: 0.1, top: 0.1, right: 0.4, bottom: 0.4 } }] }], note: 'Found by the detector' },
      recipe: { recipe: { title: 'Omelette', minutes: 10, ingredients: ['2 eggs'], steps: ['Whisk'] }, note: 'Written by the chat model' },
      tips: { chosen: ['Use a hot pan'] },
      audio: { id: 'voice-1', note: 'Read by the voice model', intro: 'Hey, an omelette, man.' },
    }
    const picture = { id: 'dish-1', note: 'Drawn by the image model' }
    vi.stubGlobal('EventSource', class {
      addEventListener(name, handler) {
        if (name === 'meal') setTimeout(() => handler({ data: JSON.stringify(meal) }))
        if (name === 'picture') setTimeout(() => handler({ data: JSON.stringify(picture) }))
      }
      close() {}
    })
    const { container } = render(<App />)
    await act(async () => fireEvent.click(container.querySelector('ion-item.photo-picker')))
    await act(async () => press(container, 'Plan a meal'))

    await waitFor(() => expect(container.querySelector('ion-card-subtitle').textContent).toBe('You asked: \u201cSomething quick\u201d'))
    await waitFor(() => expect(container.querySelector('img.dish')).not.toBeNull())
    expect(container.querySelector('ion-card-subtitle').closest('ion-card-header').querySelector('ion-card-title').textContent).toBe('In your fridge')
    expect([...container.querySelectorAll('ion-note')].map((each) => each.textContent))
      .toEqual(['Found by the detector', 'Written by the chat model', 'Drawn by the image model', 'Read by the voice model'])
    expect(container.querySelector('.intro').textContent).toBe('\u201cHey, an omelette, man.\u201d')
  })

  it('says nothing of what was asked in the result when nothing was', async () => {
    native.is = true
    localStorage.setItem('fridge-to-table.server', 'https://kitchen.example.ts.net')
    vi.stubGlobal('fetch', vi.fn(async (url) => (url.includes('_capacitor_file_')
      ? new Response('jpeg')
      : new Response(JSON.stringify({ id: 'run-1' }), { status: 202 }))))
    const meal = {
      photoIds: ['photo-1'],
      request: { text: '', note: 'None' },
      ingredients: { photos: [], note: 'Found by the detector' },
      recipe: { recipe: { title: 'Omelette', minutes: 10, ingredients: ['2 eggs'], steps: ['Whisk'] }, note: 'Written by the chat model' },
      tips: { chosen: [] },
      audio: { id: null, note: 'Not read' },
    }
    vi.stubGlobal('EventSource', class {
      addEventListener(name, handler) { if (name === 'meal') setTimeout(() => handler({ data: JSON.stringify(meal) })) }
      close() {}
    })
    const { container } = render(<App />)
    await act(async () => fireEvent.click(container.querySelector('ion-item.photo-picker')))
    await act(async () => press(container, 'Plan a meal'))

    await waitFor(() => expect(container.querySelector('ion-card-title')?.textContent).toBe('In your fridge'))
    expect(container.querySelector('ion-card').querySelector('ion-card-subtitle')).toBeNull()
    expect(container.textContent).not.toContain('You asked')
  })

  describe('the picture, which follows the meal', () => {
    const meal = {
      photoIds: ['photo-1'],
      request: { text: 'Soup', note: 'Typed' },
      ingredients: { photos: [], note: 'Found by the detector' },
      recipe: { recipe: { title: 'Soup', minutes: 10, ingredients: ['water'], steps: ['Boil'] }, note: 'Written by the chat model' },
      tips: { chosen: [] },
      audio: { id: 'voice-1', note: 'Read by the voice model' },
    }

    /** A run whose events the test sends, one at a time. */
    async function planned() {
      vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ id: 'run-1' }), { status: 202 })))
      const listeners = {}
      vi.stubGlobal('EventSource', class {
        addEventListener(name, handler) { listeners[name] = handler }
        close() {}
      })
      const { container } = render(<App />)
      await act(async () => fireEvent.change(container.querySelector('input[type=file]'), {
        target: { files: [new File(['jpeg'], 'fridge.jpg', { type: 'image/jpeg' })] },
      }))
      await act(async () => press(container, 'Plan a meal'))
      const send = (name, data) => act(async () => listeners[name]({ data: JSON.stringify(data) }))
      return { container, send }
    }

    const planButton = (container) => [...container.querySelectorAll('ion-button')].find((each) => each.textContent.includes('Plan a meal'))

    it('shows the recipe and its reading at once, with a spinner where the picture goes, then the picture', async () => {
      const { container, send } = await planned()

      await send('meal', meal)

      expect(container.textContent).toContain('Boil')
      expect(container.querySelector('audio').getAttribute('src')).toBe('api/media/voice-1')
      expect(container.querySelector('.dish-card .dish-drawing ion-spinner')).not.toBeNull()
      expect(container.querySelector('.dish-card img')).toBeNull()
      expect(planButton(container).disabled).toBe(true)

      await send('picture', { id: 'dish-1', note: 'Drawn by the image model' })

      expect(container.querySelector('.dish-card ion-spinner')).toBeNull()
      expect(container.querySelector('.dish-card img.dish').getAttribute('src')).toBe('api/media/dish-1')
      expect(container.querySelector('.dish-card img.dish').getAttribute('alt')).toBe('Soup')
      expect(container.querySelector('.dish-card').textContent).toContain('Drawn by the image model')
      expect(planButton(container).disabled).toBe(false)
    })

    it('a new plan starts again with a spinner, not the last run\'s picture or failure', async () => {
      const { container, send } = await planned()
      await send('meal', meal)
      await send('picture', { id: 'dish-1', note: 'Drawn by the image model' })
      expect(container.querySelector('.dish-card img.dish')).not.toBeNull()

      await act(async () => press(container, 'Plan a meal'))
      expect(container.querySelector('.dish-card')).toBeNull()
      await send('meal', meal)

      expect(container.querySelector('.dish-card .dish-drawing ion-spinner')).not.toBeNull()
      expect(container.querySelector('.dish-card img')).toBeNull()
      expect(planButton(container).disabled).toBe(true)

      await send('pictureFailed', { message: 'No picture: it broke' })
      await act(async () => press(container, 'Plan a meal'))
      await send('meal', meal)

      expect(container.querySelector('.dish-card .dish-drawing ion-spinner')).not.toBeNull()
      expect(container.querySelector('.dish-card').textContent).not.toContain('it broke')
    })

    it('says in its card why a picture failed, and the meal stands', async () => {
      const { container, send } = await planned()
      await send('meal', meal)

      await send('pictureFailed', { message: 'No picture: The model failed' })

      expect(container.querySelector('.dish-card ion-spinner')).toBeNull()
      expect(container.querySelector('.dish-card img')).toBeNull()
      expect(container.querySelector('.dish-card').textContent).toBe('No picture: The model failed')
      expect(container.querySelector('[role=alert]')).toBeNull()
      expect(container.textContent).toContain('Boil')
      expect(container.querySelector('audio').getAttribute('src')).toBe('api/media/voice-1')
      expect(planButton(container).disabled).toBe(false)
    })
  })
})
