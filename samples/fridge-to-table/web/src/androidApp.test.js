import { existsSync, readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

// The Android app's own settings that the page relies on, read from its source. Gradle isn't part of the tests, so
// these say only that the settings are there; the page's side is tested in App.test.jsx.
const ANDROID = resolve(dirname(fileURLToPath(import.meta.url)), '../../../fridge-to-table-android')
const read = (path) => readFileSync(resolve(ANDROID, path), 'utf8')
const mainActivity = () => read('android/app/src/main/java/com/embabel/sample/fridgetotable/MainActivity.java')
  .replace(/\/\/.*$/gm, '')
  .replace(/\s+/g, ' ')

describe('the Android app', () => {
  it('lets the spoken recipe play without a tap, once the bridge has made the WebView', () => {
    const source = mainActivity()

    expect(source).toMatch(/super\.onCreate\(savedInstanceState\);.*WebView page = getBridge\(\)\.getWebView\(\);.*page\.getSettings\(\)\.setMediaPlaybackRequiresUserGesture\(false\);/)
  })

  // Capacitor's bridge has set this since its first Android release; MainActivity says it anyway (above)
  it.skipIf(!existsSync(resolve(ANDROID, 'node_modules/@capacitor/android')))(
    "matches Capacitor's own bridge, which sets the same",
    () => {
      const bridge = read('node_modules/@capacitor/android/capacitor/src/main/java/com/getcapacitor/Bridge.java')

      expect(bridge).toContain('settings.setMediaPlaybackRequiresUserGesture(false);')
    },
  )

  it("takes the phone's back button back a page in the WebView, as the toolbar's back button does, and leaves at the start", () => {
    const source = mainActivity()

    expect(source).toContain('getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {')
    expect(source).toContain('if (page.canGoBack()) { page.goBack(); } else { setEnabled(false); getOnBackPressedDispatcher().onBackPressed(); setEnabled(true); }')
  })

  it('asks nothing of the config that would undo either', () => {
    const config = JSON.parse(read('capacitor.config.json'))

    expect(Object.keys(config.plugins)).not.toContain('App')
    expect(config.android).toEqual({ allowMixedContent: true })
  })
})
