import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent } from '@testing-library/react'
import { DEBUG_KEY } from './lib/debug.js'
import { goBack, press, renderApp, showing, shown } from './test/app.js'

// Ionic's textarea, as a plain one: jsdom doesn't run Ionic's own input events, which these tests type through
vi.mock('@ionic/react', async (actual) => ({
  ...(await actual()),
  IonTextarea: ({ value, placeholder, disabled, onIonInput }) => (
    <textarea value={value} placeholder={placeholder} disabled={disabled} onChange={(event) => onIonInput({ detail: { value: event.target.value } })} />
  ),
}))
// The record button, as one whose recording fails (as when the browser records nothing), or gives one that can't be read
vi.mock('./components/RecordButton.jsx', async (actual) => ({
  ...(await actual()),
  default: ({ onRecorded, onFailed }) => (
    <>
      <button type="button" className="fake-record" onClick={onFailed}>Record</button>
      {/* A recording toWav can't read: jsdom has no Web Audio */}
      <button type="button" className="fake-unreadable" onClick={() => onRecorded(new Blob(['noise']))}>Record unreadable</button>
    </>
  ),
}))

const { default: App } = await import('./App.jsx')

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
  localStorage.clear()
  window.history.replaceState(null, '', '/')
})

const type = (container, value) => act(async () => fireEvent.change(shown(container).querySelector('textarea'), { target: { value } }))
const photograph = (container) => act(async () => fireEvent.change(shown(container).querySelector('input[type=file]'), {
  target: { files: [new File(['jpeg'], 'fridge.jpg', { type: 'image/jpeg' })] },
}))
/** Back from the results page to the start. */
const back = async (container) => {
  await goBack(container)
  await showing(container, 'Fridge to Table')
}

/** An API that starts a run and sends the meal and its picture at once; the forms posted are kept. */
function api() {
  const posted = []
  vi.stubGlobal('fetch', vi.fn(async (url, { body }) => {
    posted.push(body)
    return new Response(JSON.stringify({ id: 'run-1' }), { status: 202 })
  }))
  const meal = {
    photoIds: ['photo-1'],
    request: { text: 'Soup', note: 'Typed' },
    ingredients: { photos: [], note: 'Found' },
    recipe: { recipe: { title: 'Soup', minutes: 10, ingredients: ['water'], steps: ['Boil'] }, note: 'Written' },
    tips: { chosen: [] },
    audio: { id: null, note: 'Not read' },
  }
  vi.stubGlobal('EventSource', class {
    addEventListener(name, handler) {
      if (name === 'meal') setTimeout(() => handler({ data: JSON.stringify(meal) }))
      if (name === 'picture') setTimeout(() => handler({ data: JSON.stringify({ id: null, note: 'Not drawn' }) }))
    }
    close() {}
  })
  return posted
}

describe('App, the request', () => {
  it('has a placeholder that reads as a hint, not as words already typed', async () => {
    const { container } = await renderApp(<App />)

    expect(shown(container).querySelector('textarea').placeholder).toBe('e.g. something quick and vegetarian')
  })

  it('says, while nothing is typed or spoken, that the meal will be planned from the fridge alone', async () => {
    const { container } = await renderApp(<App />)
    const hint = () => shown(container).querySelector('.nothing-asked')?.textContent
    expect(hint()).toBe("Nothing asked: we'll plan from what's in your fridge")

    await type(container, 'Soup')
    expect(hint()).toBeUndefined()

    await type(container, '   ')
    expect(hint()).toBe("Nothing asked: we'll plan from what's in your fridge")
  })

  it('sends the request as typed, trimmed', async () => {
    const posted = api()
    const { container } = await renderApp(<App />)
    await photograph(container)
    await type(container, '  Soup, please \n')

    await press(container, 'Plan a meal')

    expect(posted[0].get('request')).toBe('Soup, please')
    expect(posted[0].has('voice')).toBe(false)
  })

  it('keeps the request when the file picker is backed out of', async () => {
    const posted = api()
    const { container } = await renderApp(<App />)
    await type(container, 'Soup')
    await photograph(container)
    await act(async () => fireEvent.change(shown(container).querySelector('input[type=file]'), { target: { files: [] } }))
    expect(shown(container).querySelector('textarea').value).toBe('Soup')

    await photograph(container)
    await press(container, 'Plan a meal')

    expect(posted[0].get('request')).toBe('Soup')
  })

  it('doesn\'t start a run when a recording gave nothing and nothing is typed, and says so', async () => {
    const posted = api()
    const { container } = await renderApp(<App />)
    await photograph(container)
    await act(async () => fireEvent.click(shown(container).querySelector('.fake-record')))
    expect(shown(container).querySelector('.nothing-asked')).toBeNull()

    await press(container, 'Plan a meal')

    expect(posted).toEqual([])
    expect(window.location.pathname).toBe('/')
    expect(shown(container).querySelector('[role=alert]').textContent).toBe("Didn't catch that, try again")

    // Typing something instead lets the run start, with what was typed
    await type(container, 'Soup')
    await press(container, 'Plan a meal')
    expect(posted[0].get('request')).toBe('Soup')
  })

  it('doesn\'t start a run when a recording couldn\'t be read and nothing is typed', async () => {
    const posted = api()
    const { container } = await renderApp(<App />)
    await photograph(container)
    await act(async () => fireEvent.click(shown(container).querySelector('.fake-unreadable')))
    expect(shown(container).querySelector('[role=alert]').textContent).toMatch(/^That recording couldn't be read/)

    await press(container, 'Plan a meal')

    expect(posted).toEqual([])
    expect(shown(container).querySelector('[role=alert]').textContent).toBe("Didn't catch that, try again")
  })

  it('forgets, back at the start, a recording that gave nothing', async () => {
    const posted = api()
    const { container } = await renderApp(<App />)
    await photograph(container)
    await act(async () => fireEvent.click(shown(container).querySelector('.fake-record')))
    await type(container, 'Soup')
    await press(container, 'Plan a meal')
    await showing(container, 'Your meal')

    await back(container)
    expect(shown(container).querySelector('.nothing-asked')).not.toBeNull()
    await photograph(container)
    await press(container, 'Plan a meal')

    expect(posted).toHaveLength(2)
    expect(posted[1].get('request')).toBe('')
  })

  it('logs what a run is started with, when debugging is on', async () => {
    api()
    localStorage.setItem(DEBUG_KEY, '1')
    const info = vi.spyOn(console, 'info').mockImplementation(() => {})
    const { container } = await renderApp(<App />)
    await photograph(container)
    await type(container, '  ')

    await press(container, 'Plan a meal')

    expect(info).toHaveBeenCalledWith('[fridge-to-table] plan: request field 2 chars, whitespace only, voice note none')
  })

  it('logs nothing in a browser without the debug setting', async () => {
    api()
    const info = vi.spyOn(console, 'info').mockImplementation(() => {})
    const { container } = await renderApp(<App />)
    await photograph(container)

    await press(container, 'Plan a meal')

    expect(info).not.toHaveBeenCalled()
  })
})
