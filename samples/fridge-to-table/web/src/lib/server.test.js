import { afterEach, describe, expect, it, vi } from 'vitest'

const native = vi.hoisted(() => ({ is: false }))
vi.mock('@capacitor/core', () => ({ Capacitor: { isNativePlatform: () => native.is } }))

const { apiUrl, checkServer, EXAMPLE, saveServer, savedServer } = await import('./server.js')

afterEach(() => {
  native.is = false
  localStorage.clear()
})

describe('checkServer', () => {
  it('takes an https or http address, without a trailing slash', () => {
    expect(checkServer(' https://kitchen.example.ts.net/ ')).toBe('https://kitchen.example.ts.net')
    expect(checkServer('http://192.168.1.20:8080')).toBe('http://192.168.1.20:8080')
    expect(checkServer('https://example.org/fridge/')).toBe('https://example.org/fridge')
  })

  it('asks for the parts in < > to be filled in when the example is left as it is', () => {
    expect(() => checkServer(EXAMPLE)).toThrow('in place of the parts in < >')
  })

  it('refuses what is not a web address', () => {
    expect(() => checkServer('kitchen')).toThrow('isn’t a web address')
    expect(() => checkServer('')).toThrow('isn’t a web address')
    expect(() => checkServer('ftp://kitchen.example')).toThrow('must start with https://')
    expect(() => checkServer('https://kitchen.example/?x=1')).toThrow('nothing after it')
    expect(() => checkServer('https://kitchen.example/#top')).toThrow('nothing after it')
    expect(() => checkServer('https://cook:secret@kitchen.example')).toThrow('nothing after it')
    expect(() => checkServer('javascript:alert(1)')).toThrow('must start with https://')
  })
})

describe('saveServer', () => {
  it('remembers the checked address', () => {
    expect(saveServer('https://kitchen.example.ts.net/')).toBe('https://kitchen.example.ts.net')
    expect(savedServer()).toBe('https://kitchen.example.ts.net')
  })

  it('remembers nothing it refused', () => {
    expect(() => saveServer(EXAMPLE)).toThrow()
    expect(savedServer()).toBeNull()
  })
})

describe('apiUrl', () => {
  it('is relative to the page in a browser, whatever was saved', () => {
    saveServer('https://kitchen.example.ts.net')
    expect(apiUrl('api/runs')).toBe('api/runs')
  })

  it('is on the saved server in the Android app', () => {
    native.is = true
    saveServer('https://kitchen.example.ts.net')
    expect(apiUrl('api/runs')).toBe('https://kitchen.example.ts.net/api/runs')
  })

  it('says to set the server first in the Android app when there is none', () => {
    native.is = true
    expect(() => apiUrl('api/runs')).toThrow('Set the server address first')
  })
})
