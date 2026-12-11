// Finding one's way round the App's two pages in a test. Ionic's router outlet keeps a page it has left in the page,
// hidden, so a test looks in the page that shows.
import { act, fireEvent, render, waitFor } from '@testing-library/react'

/** The page that shows: the start, or the results. */
export const shown = (container) => [...container.querySelectorAll('ion-router-outlet > .ion-page')]
  .filter((page) => !page.classList.contains('ion-page-hidden'))
  .at(-1)

/** The title of the page that shows. */
export const shownTitle = (container) => shown(container)?.querySelector('ion-header ion-title')?.textContent

/** Renders the App and waits for its first page, which Ionic's router outlet puts in once it has loaded. */
export async function renderApp(app) {
  const rendered = render(app)
  await waitFor(() => {
    if (!shown(rendered.container)) throw new Error('No page yet')
  })
  return rendered
}

/** Waits for the page with the title to show, with no other on its way in or out. */
export async function showing(container, title) {
  await waitFor(() => {
    const pages = [...container.querySelectorAll('ion-router-outlet > .ion-page')]
    if (shownTitle(container) !== title) throw new Error(`Showing ${shownTitle(container)}, not ${title}`)
    if (pages.filter((page) => !page.classList.contains('ion-page-hidden')).length !== 1) throw new Error('Still moving')
  })
}

/** Presses the shown page's Ionic button with the text. */
export const press = (container, text) => act(async () => {
  const button = [...shown(container).querySelectorAll('ion-button')].find((each) => each.textContent.includes(text))
  if (!button) throw new Error(`No button "${text}" on ${shownTitle(container)}`)
  button.click()
})

/** The results page's back button, as the toolbar's. */
export const goBack = (container) => act(async () => shown(container).querySelector('ion-back-button').click())

/** The phone's back button: in the Android app, MainActivity takes the WebView back a page in its history. */
export const phoneBack = () => act(async () => window.history.back())

/** Types the request into the page's field: a plain textarea, as the tests stand Ionic's in with (jsdom doesn't run its events). */
export const typeRequest = (page, value) => act(async () => fireEvent.change(page.querySelector('textarea'), { target: { value } }))
