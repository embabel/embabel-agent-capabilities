// Drives the page in a headless browser, at a phone's size: a photo from a file, a typed request, then the meal.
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
  await expect('[data-step="findIngredients"]', 'Ingredients found by qwen3-vl-4b, on this computer')
  await expect('[data-step="transcribeRequest"]', 'Typed, so there was nothing to write down')
  await expect('[data-step="drawDish"]', 'Dish drawn by flux2-klein')
  await page.getByText('Spinach and cheddar omelette').waitFor()
  const boxes = await page.locator('.marked .box').count()
  if (boxes !== 2) throw new Error(`${boxes} boxes, not 2`)
  await page.locator('audio').waitFor()
  if (screenshot) await page.screenshot({ path: screenshot, fullPage: true })
  console.log('The page planned a meal')
} catch (e) {
  console.error(`What the page shows:\n${await page.locator('body').innerText()}`)
  throw e
} finally {
  await browser.close()
}
