import { useEffect, useRef, useState } from 'react'
import {
  IonApp, IonButton, IonCard, IonCardContent, IonCardHeader, IonCardTitle, IonContent, IonHeader, IonIcon, IonItem,
  IonList, IonTextarea, IonTitle, IonToolbar,
} from '@ionic/react'
import { camera, closeCircle } from 'ionicons/icons'
import { followRun, mediaUrl, startRun } from './lib/api.js'
import { toWav } from './lib/wav.js'
import StepList from './components/StepList.jsx'
import BoxOverlay from './components/BoxOverlay.jsx'
import RecipeCard from './components/RecipeCard.jsx'
import RecordButton from './components/RecordButton.jsx'

export default function App() {
  const [photo, setPhoto] = useState(null)
  const [voice, setVoice] = useState(null)
  const [request, setRequest] = useState('')
  const [steps, setSteps] = useState(null)
  const [meal, setMeal] = useState(null)
  const [problem, setProblem] = useState(null)
  const stopFollowing = useRef(() => {})
  const running = steps !== null && meal === null && problem === null

  useEffect(() => () => stopFollowing.current(), [])
  const preview = usePreview(photo)

  async function recorded(recording) {
    try {
      setVoice(await toWav(recording))
    } catch (e) {
      setProblem(`That recording couldn't be read: ${e.message}`)
    }
  }

  async function plan() {
    setMeal(null)
    setProblem(null)
    setSteps({})
    try {
      const id = await startRun({ photo, voice, request })
      stopFollowing.current = followRun(id, {
        onStep: (event) => setSteps((all) => ({ ...all, [event.step]: event })),
        onMeal: setMeal,
        onFailed: ({ message }) => setProblem(message),
      })
    } catch (e) {
      setProblem(e.message)
    }
  }

  return (
    <IonApp>
      <IonHeader>
        <IonToolbar color="primary">
          <IonTitle>Fridge to Table</IonTitle>
        </IonToolbar>
      </IonHeader>
      <IonContent className="ion-padding">
        <IonList inset>
          <IonItem lines="none">
            <label className="photo-picker">
              <IonIcon icon={camera} />
              <span>{photo ? 'Take another photo' : 'Photograph your fridge'}</span>
              <input
                type="file"
                accept="image/*"
                capture="environment"
                aria-label="Photo of the fridge"
                onChange={(event) => setPhoto(event.target.files?.[0] ?? null)}
              />
            </label>
          </IonItem>
          {preview && !meal && <img className="preview" src={preview} alt="The photo to plan from" />}
          <IonItem>
            <IonTextarea
              label="What would you like?"
              labelPlacement="stacked"
              placeholder="Something quick and vegetarian"
              autoGrow
              value={request}
              disabled={voice !== null}
              onIonInput={(event) => setRequest(event.detail.value ?? '')}
            />
          </IonItem>
        </IonList>
        <div className="actions">
          {voice
            ? <IonButton fill="clear" color="medium" onClick={() => setVoice(null)}><IonIcon slot="start" icon={closeCircle} />Voice note recorded: remove it</IonButton>
            : <RecordButton onRecorded={recorded} disabled={running} />}
          <IonButton expand="block" disabled={!photo || running} onClick={plan}>Plan a meal</IonButton>
        </div>

        {steps && <StepList steps={steps} />}
        {problem && <p className="problem" role="alert">{problem}</p>}
        {meal && <MealView meal={meal} />}
      </IonContent>
    </IonApp>
  )
}

function MealView({ meal }) {
  const { ingredients, recipe, tips, picture, audio, request } = meal
  return (
    <>
      {request.text && <p className="asked">You asked: “{request.text}”</p>}
      <IonCard>
        <IonCardHeader><IonCardTitle>In your fridge</IonCardTitle></IonCardHeader>
        <IonCardContent>
          <BoxOverlay src={mediaUrl(meal.photoId)} found={ingredients.found} />
          <p className="credit">{ingredients.note}</p>
        </IonCardContent>
      </IonCard>
      <RecipeCard planned={recipe} tips={tips} />
      <IonCard>
        <IonCardContent>
          {picture.id && <img className="dish" src={mediaUrl(picture.id)} alt={recipe.recipe.title} />}
          <p className="credit">{picture.note}</p>
          {audio.id && <audio controls src={mediaUrl(audio.id)} />}
          <p className="credit">{audio.note}</p>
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
