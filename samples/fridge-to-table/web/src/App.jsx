import { useEffect, useRef, useState } from 'react'
import { IonApp, IonRouterOutlet, useIonRouter } from '@ionic/react'
import { IonReactRouter } from '@ionic/react-router'
import { Route, useLocation } from 'react-router-dom'
import { followRun, mediaUrl, startRun } from './lib/api.js'
import { isNative, savedServer } from './lib/server.js'
import { toWav } from './lib/wav.js'
import { debug } from './lib/debug.js'
import { NOT_CAUGHT } from './components/RecordButton.jsx'
import { useNarrator } from './components/Narration.jsx'
import StartPage from './pages/StartPage.jsx'
import ResultsPage from './pages/ResultsPage.jsx'

/** Where the results page is: Plan a meal pushes it, and back (the toolbar's or the phone's) pops it. */
export const RESULTS = '/results'

/** The most photos one run takes, as the app allows. */
const MAX_PHOTOS = 4

export default function App() {
  return (
    <IonApp>
      <IonReactRouter>
        <FridgeToTable />
      </IonReactRouter>
    </IonApp>
  )
}

const NO_RUN = { steps: null, meal: null, picture: null, pictureFailure: null, problem: null }

/**
 * The two pages and what they share: the start (the photo and request being made ready), the run being followed, the
 * spoken recipe's player and, in the Android app, the server's address.
 */
function FridgeToTable() {
  const start = useStart()
  const [run, setRun] = useState(NO_RUN)
  // In the Android app: the server's address, and whether the person is changing it (always, until there is one)
  const [address, setAddress] = useState(() => (isNative() ? savedServer() : null))
  const [changing, setChanging] = useState(false)
  const narrator = useNarrator()
  const router = useIonRouter()
  const stopFollowing = useRef(() => {})
  const { pathname } = useLocation()

  const update = (change) => setRun((now) => ({ ...now, ...change }))

  useEffect(() => () => stopFollowing.current(), [])

  // Back at the start, from the results page: the run is no longer followed, its reading stops, and the start is fresh.
  // The server address stays. What the run showed stays on the results page as it leaves, unchanged. A run that stopped
  // before its meal (a photo refused, say) leaves its photos and request, to be fixed and planned again.
  const runRef = useRef(run)
  runRef.current = run
  const wasResults = useRef(false)
  useEffect(() => {
    const atResults = pathname === RESULTS
    if (wasResults.current && !atResults) {
      stopFollowing.current()
      stopFollowing.current = () => {}
      narrator.stop()
      const { meal, problem } = runRef.current
      if (meal !== null || problem === null) start.clear()
    }
    wasResults.current = atResults
  }, [pathname]) // on a change of page only

  function plan() {
    const { photos, voice, voiceFailed, request } = start
    // Whether the field holds text nobody typed (a keyboard's prediction, say) is what this line is for
    debug(`plan: request field ${request.length} chars${request && !request.trim() ? ', whitespace only' : ''}, voice note ${voice ? 'attached' : 'none'}`)
    if (voice === null && voiceFailed && !request.trim()) {
      start.setProblem(NOT_CAUGHT)
      return
    }
    // In the tap, so the browser lets the reading play by itself when it comes
    narrator.prime()
    start.setProblem(null)
    stopFollowing.current()
    setRun({ ...NO_RUN, steps: {} })
    router.push(RESULTS, 'forward', 'push')
    // Going back, or the page going, while the run is starting: it isn't followed
    let stopped = false
    stopFollowing.current = () => { stopped = true }
    startRun({ photos: photos.map(({ file }) => file), voice, request: request.trim() }).then((id) => {
      if (stopped) return
      stopFollowing.current = followRun(id, {
        onStep: (event) => setRun((now) => ({ ...now, steps: { ...now.steps, [event.step]: event } })),
        onMeal: (meal) => {
          update({ meal })
          if (meal.audio.id) narrator.start(mediaUrl(meal.audio.id))
        },
        onPicture: (picture) => update({ picture }),
        onPictureFailed: ({ message }) => update({ pictureFailure: message }),
        onFailed: ({ message }) => update({ problem: message }),
      })
    }, (e) => {
      if (!stopped) update({ problem: e.message })
    })
  }

  return (
    <IonRouterOutlet>
      <Route
        path="/"
        element={(
          <StartPage
            start={start}
            maxPhotos={MAX_PHOTOS}
            server={{ address, setAddress, changing, setChanging }}
            onPlan={plan}
          />
        )}
      />
      <Route path={RESULTS} element={<ResultsPage run={run} narrator={narrator} />} />
    </IonRouterOutlet>
  )
}

/**
 * The start page's photos, request and voice note, and a problem with them; clear() makes it fresh. Each photo is
 * { id, file }: the id keeps a thumbnail's place as others are removed. addPhoto takes none past MAX_PHOTOS.
 */
function useStart() {
  const [photos, setPhotos] = useState([])
  const nextPhotoId = useRef(0)
  const [voice, setVoice] = useState(null)
  // A recording was tried and gave nothing: the run waits for another try, or for something typed
  const [voiceFailed, setVoiceFailed] = useState(false)
  const [request, setRequest] = useState('')
  const [problem, setProblem] = useState(null)

  async function recorded(recording) {
    setVoiceFailed(false)
    try {
      setVoice(await toWav(recording))
    } catch (e) {
      setVoiceFailed(true)
      setProblem(`That recording couldn't be read: ${e.message}`)
    }
  }

  function addPhoto(file) {
    // Backing out of the file picker gives no photo: the photos stay
    if (!file) return
    const added = { id: nextPhotoId.current++, file }
    setPhotos((all) => (all.length < MAX_PHOTOS ? [...all, added] : all))
  }

  const removePhoto = (id) => setPhotos((all) => all.filter((each) => each.id !== id))

  function clear() {
    setPhotos([])
    setVoice(null)
    setVoiceFailed(false)
    setRequest('')
    setProblem(null)
  }

  return { photos, addPhoto, removePhoto, voice, setVoice, voiceFailed, setVoiceFailed, request, setRequest, problem, setProblem, recorded, clear }
}
