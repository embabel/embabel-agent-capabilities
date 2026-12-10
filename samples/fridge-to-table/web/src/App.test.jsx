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
})
