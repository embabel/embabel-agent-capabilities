import { useEffect, useRef, useState } from 'react'
import {
  IonApp, IonButton, IonButtons, IonCard, IonCardContent, IonCardHeader, IonCardTitle, IonContent, IonHeader, IonIcon,
  IonCardSubtitle, IonItem, IonList, IonNote, IonTextarea, IonTitle, IonToolbar,
} from '@ionic/react'
import { closeCircle, server as serverIcon } from 'ionicons/icons'
import { followRun, mediaUrl, startRun } from './lib/api.js'
import { isNative, savedServer } from './lib/server.js'
import { toWav } from './lib/wav.js'
import { debug } from './lib/debug.js'
import StepList from './components/StepList.jsx'
import BoxOverlay from './components/BoxOverlay.jsx'
import RecipeCard from './components/RecipeCard.jsx'
import DishPictureCard from './components/DishPictureCard.jsx'
import RecordButton, { NOT_CAUGHT } from './components/RecordButton.jsx'
import PhotoPicker from './components/PhotoPicker.jsx'
import ServerScreen from './components/ServerScreen.jsx'

export default function App() {
  const [photo, setPhoto] = useState(null)
  const [voice, setVoice] = useState(null)
  // A recording was tried and gave nothing: the run waits for another try, or for something typed
  const [voiceFailed, setVoiceFailed] = useState(false)
  const [request, setRequest] = useState('')
  const [steps, setSteps] = useState(null)
  const [meal, setMeal] = useState(null)
  // The dish's picture follows the meal: the picture event, or why there is none
  const [picture, setPicture] = useState(null)
  const [pictureFailure, setPictureFailure] = useState(null)
  const [problem, setProblem] = useState(null)
  // In the Android app: the server's address, and whether the person is changing it (always, until there is one)
  const [server, setServer] = useState(() => (isNative() ? savedServer() : null))
  const [changingServer, setChangingServer] = useState(false)
  const stopFollowing = useRef(() => {})
  // A run goes on until its picture comes, or doesn't, though the meal is shown before
  const running = steps !== null && problem === null && (meal === null || (picture === null && pictureFailure === null))
  const askServer = isNative() && (server === null || changingServer)
  const nothingAsked = voice === null && !voiceFailed && request.trim() === ''

  useEffect(() => () => stopFollowing.current(), [])
  const preview = usePreview(photo)

  async function recorded(recording) {
    setVoiceFailed(false)
    try {
      setVoice(await toWav(recording))
    } catch (e) {
      setVoiceFailed(true)
      setProblem(`That recording couldn't be read: ${e.message}`)
    }
  }

  /** A new photo after a run starts a new one: the old run is no longer followed, and what was asked for it goes. */
  function photographed(file) {
    // Backing out of the file picker gives no photo: the last meal stays
    if (file && steps !== null) {
      stopFollowing.current()
      setRequest('')
      setVoice(null)
      setVoiceFailed(false)
      setSteps(null)
      clearMeal()
      setProblem(null)
    }
    setPhoto(file)
  }

  function clearMeal() {
    setMeal(null)
    setPicture(null)
    setPictureFailure(null)
  }

  async function plan() {
    // Whether the field holds text nobody typed (a keyboard's prediction, say) is what this line is for
    debug(`plan: request field ${request.length} chars${request && !request.trim() ? ', whitespace only' : ''}, voice note ${voice ? 'attached' : 'none'}`)
    if (voice === null && voiceFailed && !request.trim()) {
      setProblem(NOT_CAUGHT)
      return
    }
    stopFollowing.current()
    clearMeal()
    setProblem(null)
    setSteps({})
    // A new photo, or the page going, while the run is starting: it isn't followed
    let stopped = false
    stopFollowing.current = () => { stopped = true }
    try {
      const id = await startRun({ photo, voice, request: request.trim() })
      if (stopped) return
      stopFollowing.current = followRun(id, {
        onStep: (event) => setSteps((all) => ({ ...all, [event.step]: event })),
        onMeal: setMeal,
        onPicture: setPicture,
        onPictureFailed: ({ message }) => setPictureFailure(message),
        onFailed: ({ message }) => setProblem(message),
      })
    } catch (e) {
      if (!stopped) setProblem(e.message)
    }
  }

  return (
    <IonApp>
      <IonHeader>
        <IonToolbar>
          <IonTitle>Fridge to Table</IonTitle>
          {isNative() && !askServer && (
            <IonButtons slot="end">
              <IonButton aria-label="Change the server address" disabled={running} onClick={() => setChangingServer(true)}>
                <IonIcon slot="icon-only" icon={serverIcon} />
              </IonButton>
            </IonButtons>
          )}
        </IonToolbar>
      </IonHeader>
      <IonContent fullscreen>
        {/* iOS shows the title large at the top of the page, then in the toolbar once scrolled, as Ionic's starters do */}
        <IonHeader collapse="condense">
          <IonToolbar>
            <IonTitle size="large">Fridge to Table</IonTitle>
          </IonToolbar>
        </IonHeader>
        {askServer
          ? (
            <ServerScreen
              current={server}
              onSaved={(saved) => {
                // A meal from another server can't be shown from this one
                if (saved !== server) {
                  setSteps(null)
                  clearMeal()
                  setProblem(null)
                }
                setServer(saved)
                setChangingServer(false)
              }}
              onCancel={server === null ? undefined : () => setChangingServer(false)}
            />
          )
          : (
            <>
              <IonList inset>
                <PhotoPicker hasPhoto={photo !== null} onPhoto={photographed} />
                {preview && !meal && <img className="preview" src={preview} alt="The photo to plan from" />}
                <IonItem>
                  <IonTextarea
                    className="request"
                    label="What would you like?"
                    labelPlacement="stacked"
                    placeholder="e.g. something quick and vegetarian"
                    autoGrow
                    value={request}
                    disabled={voice !== null}
                    onIonInput={(event) => {
                      setRequest(event.detail.value ?? '')
                      setVoiceFailed(false)
                    }}
                  />
                </IonItem>
                {nothingAsked && <p className="nothing-asked">Nothing asked: we'll plan from what's in your fridge</p>}
              </IonList>
              <div className="actions ion-padding-horizontal">
                {voice
                  ? <IonButton shape="round" fill="clear" color="medium" onClick={() => setVoice(null)}><IonIcon slot="start" icon={closeCircle} />Voice note recorded: remove it</IonButton>
                  : <RecordButton onRecorded={recorded} onFailed={() => setVoiceFailed(true)} disabled={running} />}
                <IonButton shape="round" expand="block" disabled={!photo || running} onClick={plan}>Plan a meal</IonButton>
              </div>

              {steps && <StepList steps={steps} />}
              {problem && <p className="problem" role="alert">{problem}</p>}
              {meal && <MealView meal={meal} picture={picture} pictureFailure={pictureFailure} />}
            </>
          )}
      </IonContent>
    </IonApp>
  )
}

function MealView({ meal, picture, pictureFailure }) {
  const { ingredients, recipe, tips, audio, request } = meal
  return (
    <>
      <IonCard>
        <IonCardHeader>
          {request.text && <IonCardSubtitle>You asked: “{request.text}”</IonCardSubtitle>}
          <IonCardTitle>In your fridge</IonCardTitle>
        </IonCardHeader>
        <IonCardContent>
          <BoxOverlay src={mediaUrl(meal.photoId)} found={ingredients.found} />
          <p><IonNote>{ingredients.note}</IonNote></p>
        </IonCardContent>
      </IonCard>
      <RecipeCard planned={recipe} tips={tips} />
      <DishPictureCard title={recipe.recipe.title} picture={picture} failure={pictureFailure} />
      <IonCard>
        <IonCardContent>
          {audio.intro && <p className="intro">{'\u201c'}{audio.intro}{'\u201d'}</p>}
          {audio.id && <audio controls src={mediaUrl(audio.id)} />}
          <p><IonNote>{audio.note}</IonNote></p>
        </IonCardContent>
      </IonCard>
    </>
  )
}

/** An object URL for the chosen photo, freed when it changes. */
function usePreview(file) {
  const [url, setUrl] = useState(null)
  useEffect(() => {
    if (!file) return setUrl(null)
    const made = URL.createObjectURL(file)
    setUrl(made)
    return () => URL.revokeObjectURL(made)
  }, [file])
  return url
}
