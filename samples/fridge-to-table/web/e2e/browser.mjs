// Drives the page in a headless browser, at a phone's size: photos from a file (three taken, one removed), a typed
// request, then the results page: the meal, with the marked photos swiped through by touch, its picture and the
// spoken recipe, which plays by itself; then back to a fresh start, its kitchen picture clear of the system bars.
// Run by MealControllerTest, which starts the app against a stub Fornax4j server:
//   node e2e/browser.mjs <app url> <photo> <screenshot.png>
// The browser is the Chrome or Chromium already installed (CHROME_PATH to choose one); nothing is downloaded.
import { existsSync } from 'node:fs'
import { chromium } from 'playwright-core'

const [url, photo, screenshot] = process.argv.slice(2)
/** The system bars' insets the browser is given, edge to edge (clearOfSystemBars). */
const INSETS = { top: 40, bottom: 32, left: 24, right: 16 }
/** The page that shows: Ionic's router outlet keeps the start in the page, hidden, under the results. */
const SHOWN = 'ion-router-outlet > .ion-page:not(.ion-page-hidden)'
const chrome = [process.env.CHROME_PATH, '/usr/bin/google-chrome', '/usr/bin/chromium-browser', '/usr/bin/chromium',
  '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'].find((path) => path && existsSync(path))
if (!chrome) {
  console.error('No Chrome or Chromium found: set CHROME_PATH')
  process.exit(2)
}

const browser = await chromium.launch({ executablePath: chrome, headless: true })
const page = await browser.newPage({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true })
page.on('console', (message) => message.type() === 'error' && console.error(`The page: ${message.text()}`))
try {
  await page.goto(url)
  // The same file three times: three photos, each its own thumbnail; then the second goes
  for (let i = 0; i < 3; i++) await page.setInputFiles('input[type=file]', photo)
  await expectCount('.thumbnails img', 3)
  await page.locator('.thumbnails .remove').nth(1).click()
  await expectCount('.thumbnails img', 2)
  await page.locator('ion-textarea textarea').fill('Something quick and vegetarian')
  await page.getByText('Plan a meal').click()

  await page.waitForURL((at) => at.pathname === '/results')
  await page.locator('.marked .box').first().waitFor({ timeout: 30_000 })
  const expect = async (selector, text) => {
    const shown = await page.locator(selector).first().textContent()
    if (!shown.includes(text)) throw new Error(`${selector} shows "${shown}", not "${text}"`)
  }
  // The stub finds the same two ingredients in each photo
  await expect('[data-step="findIngredients"]', '2 ingredients found in 2 photos by qwen3-vl-4b, on the agent\'s own GPU')
  await expect('[data-step="transcribeRequest"]', 'Typed, so there was nothing to write down')
  // The picture follows the meal, into the card kept for it
  await page.locator('.dish-card img.dish').waitFor()
  await expect('[data-step="drawDish"]', 'Dish drawn by z-image-turbo')
  await page.getByText('Spinach and cheddar omelette').waitFor()
  await expectCount('.marked-row figure.marked', 2)
  await expectCount('.marked .box', 4)
  await page.locator('audio').waitFor()
  // Played by itself, with no tap after Plan a meal: it plays, or has played to its end
  await page.locator('ion-button.narration-toggle', { hasText: /^(Pause|Play again)$/ }).waitFor()
  await swipesToTheNextPhoto(page)
  console.log('The marked photos swipe by touch')
  if (screenshot) await page.screenshot({ path: screenshot, fullPage: true })
  console.log('The page planned a meal, and read it aloud')
  await clearOfSystemBars(page)
  console.log('The page keeps clear of the system bars')

  await page.locator(`${SHOWN} ion-back-button`).click()
  await page.waitForURL((at) => at.pathname === '/')
  await page.locator(`${SHOWN} ion-item.photo-picker`, { hasText: 'Photograph your fridge' }).waitFor()
  await expectCount(`${SHOWN} .thumbnails img`, 0)
  if (await page.locator(`${SHOWN} ion-textarea textarea`).inputValue() !== '') throw new Error('The request is still there')
  if (await page.evaluate(() => [...document.querySelectorAll('audio')].some((audio) => !audio.paused))) throw new Error('The recipe still plays')
  console.log('Back at a fresh start')
  await headerClearOfSystemBars(page)
  console.log("The start's kitchen picture keeps clear of the system bars")
} catch (e) {
  console.error(`What the page shows:\n${await page.locator('body').innerText()}`)
  throw e
} finally {
  await browser.close()
}

/**
 * At the start, still under the system bars' insets (clearOfSystemBars), the kitchen picture is below the toolbar and
 * as wide as the photo list under it, both kept in from the sides by the insets and the list's own margin.
 */
async function headerClearOfSystemBars(page) {
  const at = await page.evaluate((shown) => {
    const start = document.querySelector(shown)
    const box = (selector) => start.querySelector(selector).getBoundingClientRect()
    const header = box('img.start-header')
    const list = box('ion-list')
    return {
      header: { top: header.top, left: header.left, right: innerWidth - header.right, width: header.width, height: header.height },
      list: { left: list.left, right: innerWidth - list.right },
      toolbar: box('ion-header ion-toolbar').bottom,
      loaded: start.querySelector('img.start-header').naturalWidth,
    }
  }, SHOWN)
  if (at.loaded === 0) throw new Error("The start's kitchen picture didn't load")
  if (at.header.top < at.toolbar - 1) throw new Error(`The kitchen picture is under the toolbar: ${JSON.stringify(at)}`)
  if (Math.abs(at.header.left - at.list.left) > 1 || Math.abs(at.header.right - at.list.right) > 1)
    throw new Error(`The kitchen picture isn't as wide as the photo list: ${JSON.stringify(at)}`)
  if (at.header.left < INSETS.left + 16 - 1 || at.header.right < INSETS.right + 16 - 1)
    throw new Error(`The kitchen picture runs under the side bars: ${JSON.stringify(at)}`)
  if (Math.abs(at.header.width / at.header.height - 2) > 0.02) throw new Error(`The kitchen picture is out of shape: ${JSON.stringify(at)}`)
}

async function expectCount(selector, count) {
  const shown = await page.locator(selector).count()
  if (shown !== count) throw new Error(`${shown} of ${selector}, not ${count}`)
}

/** A touch swipe to the left over the marked photos moves the row on, and it comes to rest with the second photo whole. */
async function swipesToTheNextPhoto(page) {
  const row = page.locator('.marked-row')
  await row.scrollIntoViewIfNeeded()
  const where = await row.boundingBox()
  // A finger put down at the right of the row and drawn to the left, as touch events: what the WebView gets
  const cdp = await page.context().newCDPSession(page)
  const y = where.y + where.height / 2
  const from = where.x + where.width * 0.8
  await cdp.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x: from, y }] })
  for (let i = 1; i <= 10; i++) {
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: [{ x: from - i * where.width * 0.06, y }] })
    await page.waitForTimeout(16)
  }
  await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
  await page.waitForTimeout(600) // the snap's own scroll
  const rest = await row.evaluate((element) => {
    const shown = element.getBoundingClientRect()
    const second = element.children[1].getBoundingClientRect()
    return { scrolled: element.scrollLeft, second: { left: second.left - shown.left, right: shown.right - second.right } }
  })
  if (rest.scrolled === 0) throw new Error('The row of marked photos did not move for a swipe')
  if (rest.second.left < -2 || rest.second.right < -2)
    throw new Error(`The row came to rest with the second photo cut off: ${JSON.stringify(rest.second)}px inside the row`)
  await row.evaluate((element) => { element.scrollLeft = 0 })
}

/**
 * Edge to edge, as in the Android app, the page runs under the system bars and the browser reports their insets: the
 * toolbar, the cards and the end of the page keep clear of them, and the items in a list are moved in once, not twice.
 */
async function clearOfSystemBars(page) {
  const insets = INSETS
  const where = () => page.evaluate(async (shown) => {
    const results = document.querySelector(shown)
    const box = (selector) => results.querySelector(selector).getBoundingClientRect()
    const content = results.querySelector('ion-content')
    await content.scrollToBottom(0)
    const cards = results.querySelectorAll('ion-card')
    return {
      title: box('ion-header ion-title').top,
      card: box('ion-card').left,
      cardRight: innerWidth - box('ion-card').right,
      row: box('.marked-row').left,
      rowRight: innerWidth - box('.marked-row').right,
      step: box('[data-step="findIngredients"] ion-label').left,
      end: innerHeight - cards[cards.length - 1].getBoundingClientRect().bottom,
    }
  }, SHOWN)
  const before = await where()
  const cdp = await page.context().newCDPSession(page)
  await cdp.send('Emulation.setSafeAreaInsetsOverride', { insets })
  await page.waitForTimeout(300)
  const after = await where()
  const expect = (what, moved, by) => {
    if (Math.abs(moved - by) > 1) throw new Error(`${what} moved ${moved}px for the insets, not ${by}px`)
  }
  expect('The title', after.title - before.title, insets.top)
  expect("A card's left side", after.card - before.card, insets.left)
  expect("A card's right side", after.cardRight - before.cardRight, insets.right)
  expect("The marked photos' left side", after.row - before.row, insets.left)
  expect("The marked photos' right side", after.rowRight - before.rowRight, insets.right)
  expect("A step's label", after.step - before.step, insets.left)
  expect('The end of the page', after.end - before.end, insets.bottom)
}
