import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, waitFor } from '@testing-library/react'
import { helloResponse, serverThat } from '../test/servers.js'

vi.mock('@capacitor/core', () => ({ Capacitor: { isNativePlatform: () => true } }))

const { default: ServerScreen } = await import('./ServerScreen.jsx')
const { EXAMPLE, savedServer, workedServers } = await import('../lib/server.js')

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  localStorage.clear()
})

const field = (container) => container.querySelector('.server-field input')
const type = (container, value) => fireEvent.change(field(container), { target: { value } })
const buttons = (container) => [...container.querySelectorAll('ion-button')].map((each) => each.textContent)
const button = (container, text) => [...container.querySelectorAll('ion-button')].find((each) => each.textContent.includes(text))
const press = (container, text) => fireEvent.click(button(container, text))
const said = (container) => container.querySelector('.server-result')
const fridgeToTable = () => serverThat({ hello: helloResponse() })
/** Presses a button that tests the address, and waits for what the test found. */
async function test(container, text) {
  press(container, text)
  await waitFor(() => expect(said(container)).not.toBeNull())
  return said(container)
}

describe('ServerScreen', () => {
  it('starts with the shape of a Tailscale address, and will neither test nor save it until filled in', () => {
    const server = vi.fn()
    vi.stubGlobal('fetch', server)
    const onSaved = vi.fn()
    const { container } = render(<ServerScreen current={null} onSaved={onSaved} />)

    expect(field(container).value).toBe(EXAMPLE)
    press(container, 'Use this server')
    press(container, 'Test connection')

    expect(onSaved).not.toHaveBeenCalled()
    expect(server).not.toHaveBeenCalled()
    expect(container.querySelector('[role=alert]').textContent).toContain('in place of the parts in < >')
    expect(buttons(container)).not.toContain('Save anyway')
    expect(savedServer()).toBeNull()
  })

  it('takes the complaint away once the address is edited', () => {
    const { container } = render(<ServerScreen current={null} onSaved={vi.fn()} />)
    press(container, 'Use this server')
    expect(container.querySelector('[role=alert]')).not.toBeNull()

    type(container, 'https://kitchen.example.ts.net')

    expect(container.querySelector('[role=alert]')).toBeNull()
  })

  it('tests the address, remembers it once it works, and hands it over', async () => {
    vi.stubGlobal('fetch', fridgeToTable())
    const onSaved = vi.fn()
    const { container } = render(<ServerScreen current={null} onSaved={onSaved} />)

    type(container, 'https://kitchen.example.ts.net/')
    press(container, 'Use this server')

    await waitFor(() => expect(onSaved).toHaveBeenCalledWith('https://kitchen.example.ts.net'))
    expect(savedServer()).toBe('https://kitchen.example.ts.net')
    expect(workedServers()).toEqual(['https://kitchen.example.ts.net'])
  })

  it('says OK when Fridge to Table answers a test, without saving', async () => {
    vi.stubGlobal('fetch', fridgeToTable())
    const onSaved = vi.fn()
    const { container } = render(<ServerScreen current={null} onSaved={onSaved} />)

    type(container, 'https://kitchen.example.ts.net')
    const result = await test(container, 'Test connection')

    expect(result.textContent).toBe('Fridge to Table answered (version 0.1.0).')
    expect(result.getAttribute('role')).toBe('status')
    expect(onSaved).not.toHaveBeenCalled()
    expect(savedServer()).toBeNull()
    expect(workedServers()).toEqual(['https://kitchen.example.ts.net'])
    expect(buttons(container)).not.toContain('Save anyway')
  })

  it('says when nothing answers, saves nothing, and saves only with Save anyway', async () => {
    vi.stubGlobal('fetch', serverThat())
    const onSaved = vi.fn()
    const { container } = render(<ServerScreen current={null} onSaved={onSaved} />)

    type(container, 'https://kitchen.example.ts.net')
    const result = await test(container, 'Use this server')

    expect(result.textContent).toContain('Nothing answered at kitchen.example.ts.net')
    expect(result.getAttribute('role')).toBe('alert')
    expect(onSaved).not.toHaveBeenCalled()
    expect(savedServer()).toBeNull()

    press(container, 'Save anyway')

    expect(onSaved).toHaveBeenCalledWith('https://kitchen.example.ts.net')
    expect(savedServer()).toBe('https://kitchen.example.ts.net')
    expect(workedServers()).toEqual([])
  })

  it('says when a server answers that isn’t Fridge to Table', async () => {
    vi.stubGlobal('fetch', serverThat({ hello: helloResponse({ app: 'something-else' }) }))
    const { container } = render(<ServerScreen current={null} onSaved={vi.fn()} />)

    type(container, 'https://kitchen.example.ts.net')

    expect((await test(container, 'Test connection')).textContent).toContain('Something answers at kitchen.example.ts.net, but not Fridge to Table')
    expect(buttons(container)).toContain('Save anyway')
  })

  it('says when the secure connection fails, and offers the full name for a bare machine name to fill in', async () => {
    vi.stubGlobal('fetch', serverThat({ plain: true }))
    const { container } = render(<ServerScreen current={null} onSaved={vi.fn()} />)

    type(container, 'https://machine')
    expect((await test(container, 'Test connection')).textContent).toContain('machine answers, but the secure connection failed')
    expect([...container.querySelectorAll('datalist option')].map((each) => each.value)).toEqual(['https://machine.<tailnet>.ts.net'])

    press(container, 'Fill in https://machine.<tailnet>.ts.net')

    expect(field(container).value).toBe('https://machine.<tailnet>.ts.net')
    expect(field(container).value.slice(field(container).selectionStart, field(container).selectionEnd)).toBe('<tailnet>')
    expect(said(container)).toBeNull()
    expect(button(container, 'Fill in')).toBeUndefined()
  })

  it('guesses a certificate problem for a bare machine name when nothing answers', async () => {
    vi.stubGlobal('fetch', serverThat())
    const { container } = render(<ServerScreen current={null} onSaved={vi.fn()} />)

    type(container, 'https://machine')

    expect((await test(container, 'Use this server')).textContent).toContain('No secure connection to machine')
    expect(button(container, 'Fill in https://machine.<tailnet>.ts.net')).toBeDefined()
    expect(buttons(container)).toContain('Save anyway')
  })

  it('offers the addresses that worked before, and fills one in when tapped', async () => {
    localStorage.setItem('fridge-to-table.worked', JSON.stringify(['https://pantry.example.ts.net', 'https://kitchen.example.ts.net']))
    const { container } = render(<ServerScreen current="https://kitchen.example.ts.net" onSaved={vi.fn()} onCancel={vi.fn()} />)

    // Not the one already in the field
    const worked = () => [...container.querySelectorAll('.server-worked ion-item')].map((each) => each.textContent)
    expect(worked()).toEqual(['https://pantry.example.ts.net'])
    expect([...container.querySelectorAll('datalist option')].map((each) => each.value)).toEqual(['https://pantry.example.ts.net'])

    fireEvent.click(container.querySelector('.server-worked ion-item'))

    expect(field(container).value).toBe('https://pantry.example.ts.net')
    expect(worked()).toEqual(['https://kitchen.example.ts.net'])
  })

  it('doesn’t offer the address in the field as one that worked before, however it is typed', async () => {
    vi.stubGlobal('fetch', fridgeToTable())
    const { container } = render(<ServerScreen current={null} onSaved={vi.fn()} />)

    type(container, 'https://kitchen.example.ts.net/')
    await test(container, 'Test connection')

    expect(workedServers()).toEqual(['https://kitchen.example.ts.net'])
    expect(container.querySelector('.server-worked')).toBeNull()
  })

  it('drops a test’s answer once the address is edited', async () => {
    let answer
    vi.stubGlobal('fetch', vi.fn(() => new Promise((resolve) => { answer = resolve })))
    const onSaved = vi.fn()
    const { container } = render(<ServerScreen current={null} onSaved={onSaved} />)

    type(container, 'https://kitchen.example.ts.net')
    press(container, 'Use this server')
    expect(buttons(container)).toContain('Testing…')
    type(container, 'https://pantry.example.ts.net')
    answer(helloResponse())
    await new Promise((resolve) => setTimeout(resolve, 10))

    expect(said(container)).toBeNull()
    expect(onSaved).not.toHaveBeenCalled()
    expect(workedServers()).toEqual([])
  })

  it('saves nothing when the screen is left during a test', async () => {
    let answer
    vi.stubGlobal('fetch', vi.fn(() => new Promise((resolve) => { answer = resolve })))
    const onSaved = vi.fn()
    const { container, unmount } = render(<ServerScreen current="https://pantry.example.ts.net" onSaved={onSaved} onCancel={vi.fn()} />)

    type(container, 'https://kitchen.example.ts.net')
    press(container, 'Use this server')
    unmount()
    answer(helloResponse())
    await new Promise((resolve) => setTimeout(resolve, 10))

    expect(onSaved).not.toHaveBeenCalled()
    expect(savedServer()).toBeNull()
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

    expect(buttons(container)).toEqual(['Use this server', 'Test connection'])
  })
})
