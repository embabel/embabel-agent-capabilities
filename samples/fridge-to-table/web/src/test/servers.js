// A stand-in for fetch, for testing server addresses (connection.js). Each of the three requests a test makes gets
// the answer given, or none: then it fails as a browser's does, with a TypeError, or hangs until it times out.
import { vi } from 'vitest'

export const HELLO = { app: 'fridge-to-table', version: '0.1.0' }

/** What GET /api/hello answers. */
export const helloResponse = (body = HELLO, status = 200) => new Response(JSON.stringify(body), { status })

/**
 * - `hello`: the Response GET /api/hello gets, with CORS; none if not given
 * - `noCors`: whether the request without CORS gets an (opaque) answer
 * - `plain`: whether the plain-HTTP request to the HTTPS port gets an answer
 * - `hang`: requests with no answer wait for their timeout, rather than fail at once
 */
export function serverThat({ hello = null, noCors = false, plain = false, hang = false } = {}) {
  return vi.fn((url, options = {}) => {
    const asked = new URL(url)
    const kind = asked.protocol === 'http:' && asked.port === '443' ? 'plain' : options.mode === 'no-cors' ? 'noCors' : 'hello'
    const answer = { hello: hello?.clone(), noCors: noCors && new Response(''), plain: plain && new Response('') }[kind]
    if (answer) return Promise.resolve(answer)
    if (!hang) return Promise.reject(new TypeError('Failed to fetch'))
    return new Promise((_, reject) => options.signal.addEventListener('abort', () => reject(options.signal.reason)))
  })
}
