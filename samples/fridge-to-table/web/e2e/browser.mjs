// Drives the page in a headless browser, at a phone's size: a photo from a file, a typed request, then the meal and
// its picture.
// Run by MealControllerTest, which starts the app against a stub Fornax4j server:
//   node e2e/browser.mjs <app url> <photo> <screenshot.png>
// The browser is the Chrome or Chromium already installed (CHROME_PATH to choose one); nothing is downloaded.
import { existsSync } from 'node:fs'
import { chromium } from 'playwright-core'

const [url, photo, screenshot] = process.argv.slice(2)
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
  await page.setInputFiles('input[type=file]', photo)
  await page.locator('ion-textarea textarea').fill('Something quick and vegetarian')
  await page.getByText('Plan a meal').click()

  await page.locator('.marked .box').first().waitFor({ timeout: 30_000 })
  const expect = async (selector, text) => {
    const shown = await page.locator(selector).first().textContent()
    if (!shown.includes(text)) throw new Error(`${selector} shows "${shown}", not "${text}"`)
  }
  await expect('[data-step="findIngredients"]', '2 ingredients found by qwen3-vl-4b, on the agent\'s own GPU')
  await expect('[data-step="transcribeRequest"]', 'Typed, so there was nothing to write down')
  // The picture follows the meal, into the card kept for it
  await page.locator('.dish-card img.dish').waitFor()
  await expect('[data-step="drawDish"]', 'Dish drawn by z-image-turbo')
  await page.getByText('Spinach and cheddar omelette').waitFor()
  const boxes = await page.locator('.marked .box').count()
  if (boxes !== 2) throw new Error(`${boxes} boxes, not 2`)
  await page.locator('audio').waitFor()
  if (screenshot) await page.screenshot({ path: screenshot, fullPage: true })
  console.log('The page planned a meal')
  await clearOfSystemBars(page)
  console.log('The page keeps clear of the system bars')
} catch (e) {
  console.error(`What the page shows:\n${await page.locator('body').innerText()}`)
  throw e
} finally {
  await browser.close()
}

/**
 * Edge to edge, as in the Android app, the page runs under the system bars and the browser reports their insets: the
 * toolbar, the cards and the end of the page keep clear of them, and the items in a list are moved in once, not twice.
 */
async function clearOfSystemBars(page) {
  const insets = { top: 40, bottom: 32, left: 24, right: 16 }
  const where = () => page.evaluate(async () => {
    const box = (selector) => document.querySelector(selector).getBoundingClientRect()
    const content = document.querySelector('ion-content')
    await content.scrollToBottom(0)
    const cards = document.querySelectorAll('ion-card')
    return {
      title: box('ion-header ion-title').top,
      card: box('ion-card').left,
      cardRight: innerWidth - box('ion-card').right,
      step: box('[data-step="findIngredients"] ion-label').left,
      end: innerHeight - cards[cards.length - 1].getBoundingClientRect().bottom,
    }
  })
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
  expect("A step's label", after.step - before.step, insets.left)
  expect('The end of the page', after.end - before.end, insets.bottom)
}
