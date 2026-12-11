import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render } from '@testing-library/react'

// Ionic's textarea, as a plain one: jsdom doesn't run Ionic's own input events, which this test types through
vi.mock('@ionic/react', async (actual) => ({
  ...(await actual()),
  IonTextarea: ({ value, placeholder, disabled, onIonInput }) => (
    <textarea value={value} placeholder={placeholder} disabled={disabled} onChange={(event) => onIonInput({ detail: { value: event.target.value } })} />
  ),
}))

const { default: App } = await import('./App.jsx')

afterEach(cleanup)

describe('App, the request', () => {
  it('has a placeholder that reads as a hint, not as words already typed', () => {
    const { container } = render(<App />)

    expect(container.querySelector('textarea').placeholder).toBe('e.g. something quick and vegetarian')
  })

  it('says, while nothing is typed or spoken, that the meal will be planned from the fridge alone', async () => {
    const { container } = render(<App />)
    const hint = () => container.querySelector('.nothing-asked')?.textContent
    const type = (value) => act(async () => fireEvent.change(container.querySelector('textarea'), { target: { value } }))
    expect(hint()).toBe("Nothing asked: we'll plan from what's in your fridge")

    await type('Soup')
    expect(hint()).toBeUndefined()

    await type('   ')
    expect(hint()).toBe("Nothing asked: we'll plan from what's in your fridge")
  })
})
