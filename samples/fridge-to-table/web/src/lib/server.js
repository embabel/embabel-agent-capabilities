// Where the app's API is. In a browser the page came from the app, so it uses its own origin. In the Android app the
// page is bundled, so the person says where the app is, once, and it is remembered.
import { Capacitor } from '@capacitor/core'

const KEY = 'fridge-to-table.server'
const WORKED = 'fridge-to-table.worked'

/** How many addresses that tested OK are remembered, to offer again. */
export const WORKED_KEPT = 5

/** What the address field starts with: the shape of a Tailscale address, for the person to fill in. */
export const EXAMPLE = 'https://<machine>.<tailnet>.ts.net'

/** Whether the page runs in the Android app rather than a browser. */
export const isNative = () => Capacitor.isNativePlatform()

/** The remembered server address, or null when none has been given yet. */
export const savedServer = () => localStorage.getItem(KEY)

/** Remembers the server address, after checking it ({@link checkServer}). Answers the address as saved. */
export function saveServer(address) {
  const checked = checkServer(address)
  localStorage.setItem(KEY, checked)
  return checked
}

/** The addresses that tested OK, most recent first (at most {@link WORKED_KEPT}). */
export function workedServers() {
  try {
    const kept = JSON.parse(localStorage.getItem(WORKED))
    return Array.isArray(kept) ? kept.filter((each) => typeof each === 'string') : []
  } catch {
    return []
  }
}

/** Remembers an address that tested OK, first in {@link workedServers}. */
export function rememberWorked(address) {
  const kept = [address, ...workedServers().filter((each) => each !== address)].slice(0, WORKED_KEPT)
  localStorage.setItem(WORKED, JSON.stringify(kept))
}

/**
 * Checks an address typed by the person: an http or https URL with a host, and nothing after it but an optional
 * path. Answers it without a trailing slash; throws an Error that says what is wrong.
 */
export function checkServer(address) {
  const typed = (address ?? '').trim()
  if (/[<>]/.test(typed)) throw new Error('Put your own machine and tailnet names in place of the parts in < >.')
  let url
  try {
    url = new URL(typed)
  } catch {
    throw new Error('That isn’t a web address. It should look like https://<machine>.<tailnet>.ts.net')
  }
  if (url.protocol !== 'https:' && url.protocol !== 'http:') throw new Error('The address must start with https:// (or http://).')
  if (url.search || url.hash || url.username || url.password) throw new Error('Give just the address, with nothing after it.')
  return `${url.origin}${url.pathname}`.replace(/\/+$/, '')
}

/** Where an API path ("api/runs") is: on the remembered server in the Android app, else relative to the page. */
export function apiUrl(path) {
  if (!isNative()) return path
  const server = savedServer()
  if (!server) throw new Error('Set the server address first.')
  return `${server}/${path}`
}
