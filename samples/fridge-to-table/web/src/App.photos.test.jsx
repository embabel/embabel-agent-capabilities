import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, waitFor } from '@testing-library/react'
import { goBack, renderApp, showing, shown, typeRequest } from './test/app.js'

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
  window.history.replaceState(null, '', '/')
})

// The start page's: Ionic's router outlet keeps it in the page, hidden, under the results
const start = (container) => container.querySelector('ion-router-outlet > .ion-page')
const photograph = (container, name = 'fridge.jpg') => act(async () => fireEvent.change(start(container).querySelector('input[type=file]'), {
  target: { files: [new File([name], name, { type: 'image/jpeg' })] },
}))
const press = (container, text) => act(async () => fireEvent.click([...shown(container).querySelectorAll('ion-button')].find((each) => each.textContent.includes(text))))
const thumbnails = (container) => [...start(container).querySelectorAll('.thumbnails img')].map((each) => each.alt)
const picker = (container) => start(container).querySelector('ion-item.photo-picker')
const back = async (container) => {
  await goBack(container)
  await showing(container, 'Fridge to Table')
}

/** An API that starts a run and sends the meal at once; the forms posted are kept. */
function api(meal) {
  const posted = []
  vi.stubGlobal('fetch', vi.fn(async (url, { body }) => {
    posted.push(body)
    return new Response(JSON.stringify({ id: 'run-1' }), { status: 202 })
  }))
  vi.stubGlobal('EventSource', class {
    addEventListener(name, handler) { if (name === 'meal') setTimeout(() => handler({ data: JSON.stringify(meal) })) }
    close() {}
  })
  return posted
}

const box = (left) => ({ left, top: 0.1, right: left + 0.2, bottom: 0.3 })
const meal = {
  photoIds: ['top', 'drawer', 'door'],
  request: { text: '', note: 'None' },
  ingredients: {
    photos: [
      { photoId: 'top', found: [{ label: 'eggs', box: box(0.1) }, { label: 'milk', box: box(0.5) }], markedPhotoId: 'top-marked' },
      { photoId: 'drawer', found: [{ label: 'carrot', box: box(0.2) }], markedPhotoId: 'drawer-marked' },
      { photoId: 'door', found: [], markedPhotoId: null },
    ],
    note: '3 ingredients found in 3 photos by qwen3-vl-4b, on the agent\'s own GPU',
  },
  recipe: { recipe: { title: 'Soup', minutes: 10, ingredients: ['carrot'], steps: ['Boil'] }, note: 'Written' },
  tips: { chosen: [] },
  audio: { id: null, note: 'Not read' },
}

describe('App, several photos', () => {
  it('shows each photo taken as a thumbnail, and sends them all, in order', async () => {
    const posted = api(meal)
    const { container } = await renderApp(<App />)
    expect(container.querySelector('.thumbnails')).toBeNull()

    for (const name of ['top.jpg', 'drawer.jpg', 'door.jpg']) await photograph(container, name)

    expect(thumbnails(container)).toEqual(['Photo 1 of 3', 'Photo 2 of 3', 'Photo 3 of 3'])
    expect(picker(container).textContent).toBe('Add another photo')
    await press(container, 'Plan a meal')
    expect(await Promise.all(posted[0].getAll('photo').map((each) => each.text()))).toEqual(['top.jpg', 'drawer.jpg', 'door.jpg'])
  })

  it('removes a photo with its button, and sends only those left', async () => {
    const posted = api(meal)
    const { container } = await renderApp(<App />)
    for (const name of ['top.jpg', 'drawer.jpg', 'door.jpg']) await photograph(container, name)

    await act(async () => fireEvent.click(start(container).querySelectorAll('.thumbnails .remove')[1]))

    expect(thumbnails(container)).toEqual(['Photo 1 of 2', 'Photo 2 of 2'])
    await press(container, 'Plan a meal')
    expect(await Promise.all(posted[0].getAll('photo').map((each) => each.text()))).toEqual(['top.jpg', 'door.jpg'])
  })

  it('takes no more than four, and can\'t plan once they are all removed', async () => {
    const { container } = await renderApp(<App />)
    for (let i = 0; i < 4; i++) await photograph(container, `shelf-${i}.jpg`)

    expect(thumbnails(container)).toHaveLength(4)
    expect(picker(container).textContent).toBe('4 photos, the most for one meal')
    expect(picker(container).disabled).toBe(true)
    await photograph(container, 'one-too-many.jpg')
    expect(thumbnails(container)).toHaveLength(4)

    for (let i = 0; i < 4; i++) await act(async () => fireEvent.click(start(container).querySelector('.thumbnails .remove')))
    expect(start(container).querySelector('.thumbnails')).toBeNull()
    expect(picker(container).textContent).toBe('Photograph your fridge')
    const plan = [...start(container).querySelectorAll('ion-button')].find((each) => each.textContent.includes('Plan a meal'))
    expect(plan.disabled).toBe(true)
  })

  it('shows the marked photos in a swipeable row, each with its own boxes', async () => {
    api(meal)
    const { container } = await renderApp(<App />)
    for (const name of ['top.jpg', 'drawer.jpg', 'door.jpg']) await photograph(container, name)
    await press(container, 'Plan a meal')

    await waitFor(() => expect(shown(container).querySelector('.marked-row')).not.toBeNull())
    const row = shown(container).querySelector('.marked-row')
    expect(row.classList.contains('several')).toBe(true)
    expect(row.getAttribute('aria-label')).toBe('The photos, swipe for the next')
    const figures = [...row.querySelectorAll('figure.marked')]
    expect(figures.map((each) => each.querySelector('img').getAttribute('src'))).toEqual(['api/media/top', 'api/media/drawer', 'api/media/door'])
    expect(figures.map((each) => [...each.querySelectorAll('.box')].map((b) => b.dataset.label))).toEqual([['eggs', 'milk'], ['carrot'], []])
    expect(figures[1].querySelector('img').alt).toBe('Photo 2 of 3, with the ingredients found marked')
  })

  it('shows one photo as before, with no row to swipe', async () => {
    api({ ...meal, photoIds: ['top'], ingredients: { ...meal.ingredients, photos: meal.ingredients.photos.slice(0, 1) } })
    const { container } = await renderApp(<App />)
    await photograph(container)
    await press(container, 'Plan a meal')

    await waitFor(() => expect(shown(container).querySelector('.marked-row')).not.toBeNull())
    const row = shown(container).querySelector('.marked-row')
    expect(row.classList.contains('several')).toBe(false)
    expect(row.getAttribute('aria-label')).toBeNull()
    expect(row.querySelector('img').alt).toBe('The fridge photo, with the ingredients found marked')
  })

  it('keeps the photos after a refused run, back at the start, so the refused one can be replaced', async () => {
    const posted = []
    vi.stubGlobal('fetch', vi.fn(async (url, { body }) => {
      posted.push(body)
      return new Response(JSON.stringify({ message: 'The photo (2 of 2) is empty' }), { status: 400 })
    }))
    const { container } = await renderApp(<App />)
    for (const name of ['top.jpg', 'empty.jpg']) await photograph(container, name)
    await typeRequest(start(container), 'Soup')
    await press(container, 'Plan a meal')
    await showing(container, 'Your meal')
    await waitFor(() => expect(shown(container).querySelector('[role=alert]').textContent).toContain('The photo (2 of 2) is empty'))

    await back(container)
    expect(thumbnails(container)).toEqual(['Photo 1 of 2', 'Photo 2 of 2'])
    expect(start(container).querySelector('textarea').value).toBe('Soup')
    await act(async () => fireEvent.click(start(container).querySelectorAll('.thumbnails .remove')[1]))
    await photograph(container, 'drawer.jpg')

    expect(thumbnails(container)).toEqual(['Photo 1 of 2', 'Photo 2 of 2'])
    await press(container, 'Plan a meal')
    expect(await Promise.all(posted[1].getAll('photo').map((each) => each.text()))).toEqual(['top.jpg', 'drawer.jpg'])
  })

  it('clears the photos when the person goes back after a meal, for a fresh set', async () => {
    api(meal)
    const { container } = await renderApp(<App />)
    for (const name of ['top.jpg', 'drawer.jpg']) await photograph(container, name)
    await press(container, 'Plan a meal')
    await waitFor(() => expect(shown(container).querySelector('.marked-row')).not.toBeNull())

    await back(container)

    expect(start(container).querySelector('.thumbnails')).toBeNull()
    expect(picker(container).textContent).toBe('Photograph your fridge')
    await photograph(container, 'new.jpg')
    expect(thumbnails(container)).toEqual(['Photo 1 of 1'])
  })
})
