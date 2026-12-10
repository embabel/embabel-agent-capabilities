import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render } from '@testing-library/react'

const native = vi.hoisted(() => ({ is: false }))
vi.mock('@capacitor/core', () => ({ Capacitor: { isNativePlatform: () => native.is } }))
vi.mock('@capacitor/camera', () => ({ Camera: { takePhoto: vi.fn() } }))

const { default: App } = await import('./App.jsx')

afterEach(() => {
  cleanup()
  localStorage.clear()
  native.is = false
})

const serverButton = (container) => container.querySelector('ion-button[aria-label="Change the server address"]')
const press = (container, text) => fireEvent.click([...container.querySelectorAll('ion-button')].find((each) => each.textContent.includes(text)))

describe('App', () => {
  it('goes straight to planning in a browser, with no server to set', () => {
    const { container } = render(<App />)

    expect(container.querySelector('.server-screen')).toBeNull()
    expect(container.querySelector('input[type=file]')).not.toBeNull()
    expect(serverButton(container)).toBeNull()
  })

  it('asks for the server at first launch in the Android app, then plans', () => {
    native.is = true
    const { container } = render(<App />)
    expect(container.querySelector('.server-screen')).not.toBeNull()
    expect(serverButton(container)).toBeNull()

    fireEvent.change(container.querySelector('.server-field input'), { target: { value: 'https://kitchen.example.ts.net' } })
    press(container, 'Use this server')

    expect(container.querySelector('.server-screen')).toBeNull()
    expect(container.querySelector('button.photo-picker')).not.toBeNull()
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
})
