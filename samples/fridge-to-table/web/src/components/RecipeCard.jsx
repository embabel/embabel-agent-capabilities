import { IonCard, IonCardContent, IonCardHeader, IonCardSubtitle, IonCardTitle } from '@ionic/react'

/** The recipe the chat model wrote, with the tips it was given. */
export default function RecipeCard({ planned, tips }) {
  const { recipe } = planned
  return (
    <IonCard>
      <IonCardHeader>
        <IonCardTitle>{recipe.title}</IonCardTitle>
        <IonCardSubtitle>About {recipe.minutes} minutes</IonCardSubtitle>
      </IonCardHeader>
      <IonCardContent>
        <h2>You will need</h2>
        <ul>{recipe.ingredients.map((each, i) => <li key={i}>{each}</li>)}</ul>
        <h2>Method</h2>
        <ol>{recipe.steps.map((each, i) => <li key={i}>{each}</li>)}</ol>
        {tips.chosen.length > 0 && (
          <>
            <h2>Tips</h2>
            <ul className="tips">{tips.chosen.map((each, i) => <li key={i}>{each}</li>)}</ul>
          </>
        )}
        <p className="credit">{planned.note}</p>
      </IonCardContent>
    </IonCard>
  )
}
