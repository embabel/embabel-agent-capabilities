import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, render } from '@testing-library/react'

// Ionic's spinner, as a plain element that shows whether it was paused: jsdom doesn't run Ionic's own components
vi.mock('@ionic/react', async (actual) => ({
  ...(await actual()),
  IonSpinner: ({ paused }) => <span className="spinner" data-paused={String(Boolean(paused))} />,
}))

const { default: DishPictureCard } = await import('./DishPictureCard.jsx')

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

/** A browser whose reduced-motion setting is [reduce]. */
const motion = (reduce) => vi.stubGlobal('matchMedia', (query) => ({
  matches: reduce && query === '(prefers-reduced-motion: reduce)',
  addEventListener() {},
  removeEventListener() {},
}))

describe('DishPictureCard', () => {
  it('spins while the picture is drawn, and says so', () => {
    motion(false)
    const { container } = render(<DishPictureCard title="Soup" picture={null} failure={null} />)

    expect(container.querySelector('[role=status]').textContent).toContain('Drawing the dish')
    expect(container.querySelector('ion-card').getAttribute('aria-busy')).toBe('true')
    expect(container.querySelector('.spinner').dataset.paused).toBe('false')
  })

  it('puts the spinner and its words over a picture of a cook drawing, as decoration only', () => {
    motion(false)
    const { container } = render(<DishPictureCard title="Soup" picture={null} failure={null} />)

    const placeholder = container.querySelector('[role=status] img.dish-placeholder')
    expect(placeholder.getAttribute('src')).toMatch(/drawing-dish.*\.webp$/)
    expect(placeholder.getAttribute('alt')).toBe('')
    // The spinner and its words come after the picture, so they are drawn over it
    const status = placeholder.nextElementSibling
    expect(status.classList.contains('dish-drawing-status')).toBe(true)
    expect(status.querySelector('.spinner')).not.toBeNull()
    expect(status.textContent).toBe('Drawing the dish…')
  })

  it('holds the spinner still with reduced motion', () => {
    motion(true)
    const { container } = render(<DishPictureCard title="Soup" picture={null} failure={null} />)

    expect(container.querySelector('.spinner').dataset.paused).toBe('true')
  })

  it('follows the reduced-motion setting as it changes', () => {
    let changed
    const query = { matches: false, addEventListener: (_, handler) => { changed = handler }, removeEventListener() {} }
    vi.stubGlobal('matchMedia', () => query)
    const { container } = render(<DishPictureCard title="Soup" picture={null} failure={null} />)
    expect(container.querySelector('.spinner').dataset.paused).toBe('false')

    act(() => { query.matches = true; changed() })

    expect(container.querySelector('.spinner').dataset.paused).toBe('true')
  })

  it('fills in with the picture and who drew it', () => {
    const { container } = render(<DishPictureCard title="Soup" picture={{ id: 'dish.png', note: 'Dish drawn' }} failure={null} />)

    expect(container.querySelector('.spinner')).toBeNull()
    expect(container.querySelector('.dish-placeholder')).toBeNull()
    expect(container.querySelector('img.dish').getAttribute('alt')).toBe('Soup')
    expect(container.textContent).toBe('Dish drawn')
    expect(container.querySelector('ion-card').getAttribute('aria-busy')).toBe('false')
  })

  it('says why there is no picture', () => {
    const { container } = render(<DishPictureCard title="Soup" picture={null} failure="No picture: it broke" />)

    expect(container.querySelector('.spinner')).toBeNull()
    expect(container.querySelector('img')).toBeNull()
    expect(container.textContent).toBe('No picture: it broke')
    expect(container.querySelector('[aria-live=polite] .dish-failed').textContent).toBe('No picture: it broke')
  })
})
