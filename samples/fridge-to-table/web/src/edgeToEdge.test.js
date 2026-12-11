import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

// Edge to edge, the page runs under the system bars: these settings keep its content out from under them.
// e2e/browser.mjs checks the result in a browser given insets.
const read = (path) => readFileSync(new URL(path, import.meta.url), 'utf8')

describe('edge to edge', () => {
  it('lets the page run under the system bars, so the browser reports their insets', () => {
    const viewport = new DOMParser().parseFromString(read('../index.html'), 'text/html').querySelector('meta[name=viewport]')

    expect(viewport.content.split(',').map((each) => each.trim())).toContain('viewport-fit=cover')
  })

  it('pads the content for the bottom and side insets, which Ionic leaves to the page', () => {
    const css = read('./app.css').replace(/\s+/g, ' ')

    expect(css).toContain('ion-content { --padding-bottom: var(--ion-safe-area-bottom, 0px); --padding-start: var(--ion-safe-area-left, 0px); --padding-end: var(--ion-safe-area-right, 0px); }')
    expect(css).toContain('ion-content > * { --ion-safe-area-left: 0px; --ion-safe-area-right: 0px; }')
  })

  it("has the Android app hand the page the insets, as Capacitor's SystemBars does", () => {
    const { SystemBars } = JSON.parse(read('../../../fridge-to-table-android/capacitor.config.json')).plugins

    expect(SystemBars).toEqual({ insetsHandling: 'css', initialViewportFitValueHint: 'cover' })
  })
})
