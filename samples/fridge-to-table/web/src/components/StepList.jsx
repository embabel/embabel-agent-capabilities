import { IonIcon, IonItem, IonLabel, IonList, IonNote, IonSpinner } from '@ionic/react'
import { alertCircle, checkmarkCircle, ellipseOutline, removeCircleOutline } from 'ionicons/icons'

/** The agent's steps, in the order they usually run, with the capability each one shows. */
export const STEPS = [
  { step: 'transcribeRequest', title: 'Write down the request', capability: 'Transcription' },
  { step: 'findIngredients', title: 'Find the ingredients', capability: 'Object detection' },
  { step: 'pickTips', title: 'Pick the cooking tips', capability: 'Reranking' },
  { step: 'planRecipe', title: 'Plan the recipe', capability: 'Chat' },
  { step: 'readAloud', title: 'Read the recipe aloud', capability: 'Speech' },
  { step: 'drawDish', title: 'Draw the dish', capability: 'Image generation' },
]

const ICONS = {
  waiting: ellipseOutline,
  done: checkmarkCircle,
  unavailable: alertCircle,
  skipped: removeCircleOutline,
}

const COLORS = { done: 'success', unavailable: 'warning', skipped: 'medium', waiting: 'medium' }

/**
 * Each step's progress, as the event stream sends it: before and while it runs, the model it uses; once done,
 * what it did ("3 ingredients found by qwen3-vl-4b, on the agent's own GPU").
 *
 * @param steps the latest event for each step, by step name
 */
export default function StepList({ steps }) {
  return (
    <IonList inset aria-label="Steps">
      {STEPS.map(({ step, title, capability }) => {
        const event = steps[step]
        const state = event?.state ?? 'waiting'
        return (
          <IonItem key={step} data-step={step} data-state={state} lines="full">
            {state === 'running'
              ? <IonSpinner slot="start" name="crescent" aria-label="running" />
              : <IonIcon slot="start" icon={ICONS[state]} color={COLORS[state]} aria-label={state} />}
            <IonLabel>
              <h3>{title}</h3>
              <p>{event?.note ?? (event?.model ? `${capability}: ${event.model}` : capability)}</p>
            </IonLabel>
            {state === 'running' && <IonNote slot="end">working</IonNote>}
          </IonItem>
        )
      })}
    </IonList>
  )
}
