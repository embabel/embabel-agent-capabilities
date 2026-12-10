import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render } from '@testing-library/react'

vi.mock('@capacitor/core', () => ({ Capacitor: { isNativePlatform: () => true } }))

const { default: ServerScreen } = await import('./ServerScreen.jsx')
const { EXAMPLE, savedServer } = await import('../lib/server.js')

afterEach(() => {
  cleanup()
  localStorage.clear()
})

const field = (container) => container.querySelector('.server-field input')
const type = (container, value) => fireEvent.change(field(container), { target: { value } })
const press = (container, text) => fireEvent.click([...container.querySelectorAll('ion-button')].find((each) => each.textContent.includes(text)))

describe('ServerScreen', () => {
  it('starts with the shape of a Tailscale address, and will not save it until filled in', () => {
    const onSaved = vi.fn()
    const { container } = render(<ServerScreen current={null} onSaved={onSaved} />)

    expect(field(container).value).toBe(EXAMPLE)
    press(container, 'Use this server')

    expect(onSaved).not.toHaveBeenCalled()
    expect(container.querySelector('[role=alert]').textContent).toContain('in place of the parts in < >')
    expect(savedServer()).toBeNull()
  })

  it('takes the complaint away once the address is edited', () => {
    const { container } = render(<ServerScreen current={null} onSaved={vi.fn()} />)
    press(container, 'Use this server')
    expect(container.querySelector('[role=alert]')).not.toBeNull()

    type(container, 'https://kitchen.example.ts.net')

    expect(container.querySelector('[role=alert]')).toBeNull()
  })

  it('remembers the address given, and hands it over', () => {
    const onSaved = vi.fn()
    const { container } = render(<ServerScreen current={null} onSaved={onSaved} />)

    type(container, 'https://kitchen.example.ts.net/')
    press(container, 'Use this server')

    expect(onSaved).toHaveBeenCalledWith('https://kitchen.example.ts.net')
    expect(savedServer()).toBe('https://kitchen.example.ts.net')
  })

  it('warns that a plain HTTP address can be seen on the network', () => {
    const { container } = render(<ServerScreen current={null} onSaved={vi.fn()} />)
    expect(container.querySelector('.server-warning')).toBeNull()

    type(container, 'http://192.168.1.20:8080')

    expect(container.querySelector('.server-warning').textContent).toContain('Prefer HTTPS')
  })

  it('starts with the saved address when changing it, and can keep it', () => {
    const onCancel = vi.fn()
    const { container } = render(<ServerScreen current="https://kitchen.example.ts.net" onSaved={vi.fn()} onCancel={onCancel} />)

    expect(field(container).value).toBe('https://kitchen.example.ts.net')
    press(container, 'Keep https://kitchen.example.ts.net')

    expect(onCancel).toHaveBeenCalled()
  })

  it('has no way back at first launch', () => {
    const { container } = render(<ServerScreen current={null} onSaved={vi.fn()} />)

    expect([...container.querySelectorAll('ion-button')].map((each) => each.textContent)).toEqual(['Use this server'])
  })
})
