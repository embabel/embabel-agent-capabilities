// Debug logging of what a run is started with. On in the Android app, where Capacitor passes the page's console to logcat
// in debug builds only (its loggingBehavior "debug", the default), so a release build logs nothing; in a browser, on when
// localStorage has fridge-to-table.debug = 1.
import { isNative } from './server.js'

export const DEBUG_KEY = 'fridge-to-table.debug'

const enabled = () => isNative() || globalThis.localStorage?.getItem(DEBUG_KEY) === '1'

/** Logs one line, prefixed "[fridge-to-table]", when debugging is on. */
export function debug(line) {
  if (enabled()) console.info(`[fridge-to-table] ${line}`)
}
