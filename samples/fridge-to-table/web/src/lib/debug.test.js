import { afterEach, describe, expect, it, vi } from 'vitest'

const native = vi.hoisted(() => ({ is: false }))
vi.mock('@capacitor/core', () => ({ Capacitor: { isNativePlatform: () => native.is } }))

const { debug } = await import('./debug.js')

afterEach(() => {
  native.is = false
  vi.restoreAllMocks()
})

describe('debug', () => {
  it('logs in the Android app without any setting, where Capacitor passes it to logcat in a debug build', () => {
    native.is = true
    const info = vi.spyOn(console, 'info').mockImplementation(() => {})

    debug('plan')

    expect(info).toHaveBeenCalledWith('[fridge-to-table] plan')
  })
})
