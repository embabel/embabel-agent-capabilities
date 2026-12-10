import { afterEach, describe, expect, it, vi } from 'vitest'
import { explain, plainHttp, tailnetName, testServer } from './connection.js'
import { helloResponse, serverThat } from '../test/servers.js'

afterEach(() => vi.unstubAllGlobals())

const testWith = (server, address = 'https://kitchen.example.ts.net') => {
  vi.stubGlobal('fetch', server)
  return testServer(address, { timeoutMs: 50 })
}

describe('testServer', () => {
  it('is OK when Fridge to Table answers its hello, and says its version', async () => {
    const server = serverThat({ hello: helloResponse() })

    expect(await testWith(server)).toEqual({ outcome: 'ok', version: '0.1.0' })
    expect(server).toHaveBeenCalledOnce()
    expect(server.mock.calls[0][0]).toBe('https://kitchen.example.ts.net/api/hello')
  })

  it('is OK without a version when Fridge to Table runs without its build’s info', async () => {
    expect(await testWith(serverThat({ hello: helloResponse({ app: 'fridge-to-table', version: null }) }))).toEqual({ outcome: 'ok', version: null })
  })

  it('calls the hello under the address’s path', async () => {
    const server = serverThat({ hello: helloResponse() })

    await testWith(server, 'https://example.org/fridge')

    expect(server.mock.calls[0][0]).toBe('https://example.org/fridge/api/hello')
  })

  it('is some other server when the answer doesn’t name Fridge to Table', async () => {
    expect(await testWith(serverThat({ hello: helloResponse({ app: 'something-else' }) }))).toEqual({ outcome: 'other' })
    expect(await testWith(serverThat({ hello: helloResponse({ message: 'Not found' }, 404) }))).toEqual({ outcome: 'other' })
    expect(await testWith(serverThat({ hello: new Response('<html>a proxy’s page</html>') }))).toEqual({ outcome: 'other' })
  })

  it('is some other server when it answers only without CORS: it didn’t admit the app', async () => {
    expect(await testWith(serverThat({ noCors: true, plain: true }))).toEqual({ outcome: 'other' })
  })

  it('is a certificate failure, for sure, when the HTTPS port answers plain HTTP', async () => {
    const server = serverThat({ plain: true })

    expect(await testWith(server, 'https://100.64.0.7')).toEqual({ outcome: 'certificate', sure: true, suggestion: null })
    expect(server.mock.calls.map(([url, options]) => [url, options.mode])).toEqual([
      ['https://100.64.0.7/api/hello', undefined],
      ['https://100.64.0.7/api/hello', 'no-cors'],
      ['http://100.64.0.7:443/api/hello', 'no-cors'],
    ])
  })

  it('suggests the full Tailscale name for a bare machine name whose HTTPS port answers plain HTTP', async () => {
    expect(await testWith(serverThat({ plain: true }), 'https://machine')).toEqual({
      outcome: 'certificate', sure: true, suggestion: 'https://machine.<tailnet>.ts.net',
    })
  })

  it('guesses a certificate failure for a bare machine name that fails at once', async () => {
    expect(await testWith(serverThat(), 'https://machine')).toEqual({
      outcome: 'certificate', sure: false, suggestion: 'https://machine.<tailnet>.ts.net',
    })
  })

  it('is no answer when nothing answers a full name, and says when it timed out', async () => {
    expect(await testWith(serverThat())).toEqual({ outcome: 'no-answer', timedOut: false, suggestion: null })
    expect(await testWith(serverThat({ hang: true }))).toEqual({ outcome: 'no-answer', timedOut: true, suggestion: null })
  })

  it('is no answer for a bare machine name that times out, still with the full name to try', async () => {
    expect(await testWith(serverThat({ hang: true }), 'https://machine')).toEqual({
      outcome: 'no-answer', timedOut: true, suggestion: 'https://machine.<tailnet>.ts.net',
    })
  })

  it('makes no plain-HTTP request for a plain HTTP address', async () => {
    const server = serverThat()

    expect(await testWith(server, 'http://192.168.1.20:8080')).toEqual({ outcome: 'no-answer', timedOut: false, suggestion: null })
    expect(server).toHaveBeenCalledTimes(2)
  })
})

describe('tailnetName', () => {
  it('fills a bare https machine name out to a Tailscale name, with the tailnet to fill in', () => {
    expect(tailnetName('https://machine')).toBe('https://machine.<tailnet>.ts.net')
    expect(tailnetName('https://machine:8443/fridge')).toBe('https://machine.<tailnet>.ts.net:8443/fridge')
  })

  it('leaves full names, addresses, localhost and plain HTTP alone', () => {
    for (const address of ['https://machine.tailnet.ts.net', 'https://100.64.0.7', 'https://[fd7a::1]', 'https://localhost', 'http://machine'])
      expect(tailnetName(address), address).toBeNull()
  })
})

describe('plainHttp', () => {
  it('asks the same port in plain HTTP', () => {
    expect(plainHttp('https://machine/api/hello')).toBe('http://machine:443/api/hello')
    expect(plainHttp('https://machine.tailnet.ts.net:8443/fridge/api/hello')).toBe('http://machine.tailnet.ts.net:8443/fridge/api/hello')
  })
})

describe('explain', () => {
  const at = 'https://machine'
  it('says each outcome in words, with the address’s host', () => {
    expect(explain({ outcome: 'ok', version: '0.1.0' }, at)).toEqual({ ok: true, text: 'Fridge to Table answered (version 0.1.0).' })
    expect(explain({ outcome: 'ok', version: null }, at).text).toBe('Fridge to Table answered.')
    expect(explain({ outcome: 'other' }, at).text).toContain('Something answers at machine, but not Fridge to Table')
    expect(explain({ outcome: 'certificate', sure: true }, at).text).toContain('machine answers, but the secure connection failed')
    expect(explain({ outcome: 'certificate', sure: false }, at).text).toContain('No secure connection to machine. A Tailscale certificate')
    expect(explain({ outcome: 'no-answer', timedOut: true }, at).text).toContain('No answer from machine in 5 seconds')
    expect(explain({ outcome: 'no-answer', timedOut: false }, at).text).toContain('Nothing answered at machine')
    expect(explain({ outcome: 'other' }, at).ok).toBeUndefined()
  })
})
