import {
  IonBackButton, IonButtons, IonCard, IonCardContent, IonCardHeader, IonCardSubtitle, IonCardTitle, IonContent,
  IonHeader, IonNote, IonPage, IonTitle, IonToolbar,
} from '@ionic/react'
import { Navigate } from 'react-router-dom'
import StepList from '../components/StepList.jsx'
import BoxOverlay from '../components/BoxOverlay.jsx'
import RecipeCard from '../components/RecipeCard.jsx'
import DishPictureCard from '../components/DishPictureCard.jsx'
import { Narration } from '../components/Narration.jsx'
import { mediaUrl } from '../lib/api.js'
import emptyFridge from '../fridge-empty.webp'

/**
 * A run, on its own page: the steps as they go, then the meal: Walter's first line, the marked photos (under an empty
 * fridge when no food was found), the recipe, the dish's picture (a spinner until it comes) and the spoken recipe. The toolbar's back button, or the phone's, goes back
 * to a fresh start (App).
 *
 * @param run the run being followed: { steps, meal, picture, pictureFailure, problem }; its steps are null until a run
 *   starts, as when the page is opened at its address with none, which goes to the start
 * @param narrator the spoken recipe's player (useNarrator)
 */
export default function ResultsPage({ run, narrator }) {
  const { steps, meal, picture, pictureFailure, problem } = run
  if (steps === null) return <Navigate to="/" replace />
  return (
    <IonPage>
      <IonHeader>
        <IonToolbar>
          <IonButtons slot="start">
            <IonBackButton defaultHref="/" text="Start" />
          </IonButtons>
          <IonTitle>Your meal</IonTitle>
        </IonToolbar>
      </IonHeader>
      <IonContent fullscreen>
        <StepList steps={steps} />
        {problem && <p className="problem" role="alert">{problem}</p>}
        {meal && <MealView meal={meal} picture={picture} pictureFailure={pictureFailure} narrator={narrator} />}
      </IonContent>
    </IonPage>
  )
}


function MealView({ meal, picture, pictureFailure, narrator }) {
  const { ingredients, recipe, tips, audio, request } = meal
  return (
    <>
      <IonCard>
        <IonCardHeader>
          {request.text && <IonCardSubtitle>You asked: “{request.text}”</IonCardSubtitle>}
          <IonCardTitle>In your fridge</IonCardTitle>
          {/* Walter's first line, under the title and inside the card's margins */}
          {audio.intro && <p className="intro">{'“'}{audio.intro}{'”'}</p>}
        </IonCardHeader>
        <IonCardContent>
          {/* Decorative: the note under the photos says no ingredients were found */}
          {noFood(ingredients) && <img className="fridge-empty" src={emptyFridge} alt="" width="512" height="512" />}
          <MarkedPhotos meal={meal} />
          {ingredients.notFood?.length > 0 && <p className="not-food">Not food: {ingredients.notFood.join(', ')}</p>}
          <p><IonNote>{ingredients.note}</IonNote></p>
        </IonCardContent>
      </IonCard>
      <RecipeCard planned={recipe} tips={tips} />
      <DishPictureCard title={recipe.recipe.title} picture={picture} failure={pictureFailure} />
      <IonCard className="narration-card">
        <IonCardHeader>
          <IonCardTitle>Hear the recipe</IonCardTitle>
        </IonCardHeader>
        <IonCardContent>
          {audio.id && <Narration narrator={narrator} />}
          <p><IonNote>{audio.note}</IonNote></p>
        </IonCardContent>
      </IonCard>
    </>
  )
}

/**
 * Whether the photos were looked at and no food was found in any of them. Found counts only what is kept as an
 * ingredient, so a photo with things in it that aren't food is, for this, as empty as a bare shelf. When the step
 * couldn't run, nothing is known, and this is false.
 */
export const noFood = (ingredients) => ingredients.ran === true && ingredients.photos.every((photo) => photo.found.length === 0)

/**
 * The photos with the ingredients found in each marked, side by side in a row that is swiped (or scrolled) from one
 * to the next and stops at each. A photo the detection step didn't get to has no boxes.
 */
function MarkedPhotos({ meal }) {
  const { photoIds, ingredients } = meal
  const several = photoIds.length > 1
  return (
    <div className={`marked-row${several ? ' several' : ''}`} role="group" aria-label={several ? 'The photos, swipe for the next' : undefined}>
      {photoIds.map((id, i) => (
        <BoxOverlay
          key={id}
          src={mediaUrl(id)}
          found={ingredients.photos.find((each) => each.photoId === id)?.found ?? []}
          alt={several ? `Photo ${i + 1} of ${photoIds.length}, with the ingredients found marked` : undefined}
        />
      ))}
    </div>
  )
}
