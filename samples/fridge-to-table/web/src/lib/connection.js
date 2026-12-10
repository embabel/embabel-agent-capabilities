// Tests a server address before the Android app saves it: is Fridge to Table there, and if not, why not?
//
// A page can't see why a request failed: a refused connection, a name that doesn't resolve and a certificate for
// another name all end in the same TypeError. So the test asks more than once, and reads only whether each request
// got an answer, never the browser's error text:
//
// 1. GET /api/hello, as the app's API calls are made. An answer naming Fridge to Table is OK; any other answer is
//    some other server (or an older Fridge to Table, from before /api/hello).
// 2. If that got no answer, the same request without CORS. An answer now means a server is there but didn't admit
//    the app: another server, or a proxy answering for a Fridge to Table that is stopped.
// 3. For an https address, a plain-HTTP request to the same port. An HTTPS server answers that with an error (as
//    `tailscale serve` does: "400 Client sent an HTTP request to an HTTPS server"), so an answer means the server is
//    there and the HTTPS connection itself failed: it has no certificate for that name, or one not trusted here.
//
// When nothing answers, a bare machine name (`https://machine`) is still most likely a certificate problem: on a
// tailnet the phone resolves the short name, but the certificate names `machine.<tailnet>.ts.net`. That is a guess,
// and the message says so.

/** How long the test waits for each answer. */
export const TIMEOUT_MS = 5000

/** The name /api/hello answers with (HelloController.kt). */
const APP = 'fridge-to-table'

/**
 * Tests a checked address (as from checkServer). Answers one of:
 * - `{ outcome: 'ok', version }`: Fridge to Table answered.
 * - `{ outcome: 'other' }`: something answered, but not Fridge to Table.
 * - `{ outcome: 'certificate', sure }`: the HTTPS connection failed. `sure` when a server answered on the port in plain
 *   HTTP; else a guess from a bare machine name. Either way `suggestion` may hold a fuller address to fill in.
 * - `{ outcome: 'no-answer', timedOut }`: nothing answered (in `timeoutMs`, when `timedOut`).
 */
export async function testServer(address, { timeoutMs = TIMEOUT_MS } = {}) {
  const hello = `${address}/api/hello`
  let response
  try {
    response = await ask(hello, {}, timeoutMs)
  } catch (e) {
    return whyNoAnswer(address, hello, e, timeoutMs)
  }
  const said = response.ok ? await response.json().catch(() => null) : null
  return said?.app === APP ? { outcome: 'ok', version: said.version ?? null } : { outcome: 'other' }
}

async function whyNoAnswer(address, hello, failure, timeoutMs) {
  const timedOut = failure.name === 'TimeoutError'
  const url = new URL(address)
  const [withoutCors, plain] = await Promise.all([
    answers(hello, { mode: 'no-cors' }, timeoutMs),
    url.protocol === 'https:' && answers(plainHttp(hello), { mode: 'no-cors' }, timeoutMs),
  ])
  if (withoutCors) return { outcome: 'other' }
  const suggestion = tailnetName(address)
  if (plain) return { outcome: 'certificate', sure: true, suggestion }
  if (suggestion && !timedOut) return { outcome: 'certificate', sure: false, suggestion }
  return { outcome: 'no-answer', timedOut, suggestion }
}

/** Whether a request gets any answer at all. */
const answers = (url, options, timeoutMs) => ask(url, options, timeoutMs).then(() => true, () => false)

async function ask(url, options, timeoutMs) {
  return fetch(url, { ...options, cache: 'no-store', signal: AbortSignal.timeout(timeoutMs) })
}

/** An https URL in plain HTTP, on the same port: `https://machine/api/hello` → `http://machine:443/api/hello`. */
export function plainHttp(https) {
  const plain = new URL(https)
  const port = plain.port || '443'
  plain.protocol = 'http:'
  plain.port = port
  return plain.href
}

/**
 * For an https address with a bare machine name (no dot: not an IP address nor a full name), its Tailscale name with
 * the tailnet left to fill in: `https://machine` → `https://machine.<tailnet>.ts.net`. Else null. A page can't learn
 * the tailnet's name, so the person types it.
 */
export function tailnetName(address) {
  const url = new URL(address)
  if (url.protocol !== 'https:' || url.hostname.includes('.') || url.hostname.includes(':') || url.hostname === 'localhost') return null
  return `https://${url.hostname}.<tailnet>.ts.net${url.port ? `:${url.port}` : ''}${url.pathname.replace(/\/+$/, '')}`
}

/** What a test's answer means, in words for the person; `ok` when it is Fridge to Table. */
export function explain(result, address) {
  const host = new URL(address).host
  switch (result.outcome) {
    case 'ok':
      return { ok: true, text: `Fridge to Table answered${result.version ? ` (version ${result.version})` : ''}.` }
    case 'other':
      return {
        text: `Something answers at ${host}, but not Fridge to Table. Check the address and the port. If Fridge to Table `
          + 'runs behind tailscale serve or another proxy, it may be stopped: the proxy answers for it.',
      }
    case 'certificate':
      return {
        text: result.sure
          ? `${host} answers, but the secure connection failed: it has no certificate for that name, or this phone `
            + 'doesn’t trust it. With Tailscale, use the computer’s full name, e.g. https://machine.tailnet.ts.net'
          : `No secure connection to ${host}. A Tailscale certificate is for the computer’s full name, so use that, `
            + 'e.g. https://machine.tailnet.ts.net',
      }
    default:
      return {
        text: `${result.timedOut ? `No answer from ${host} in ${TIMEOUT_MS / 1000} seconds` : `Nothing answered at ${host}`}. `
          + 'Check that the computer is on and Fridge to Table is running there, and that this phone can reach it '
          + '(with Tailscale, that both are on the same tailnet).',
      }
  }
}
