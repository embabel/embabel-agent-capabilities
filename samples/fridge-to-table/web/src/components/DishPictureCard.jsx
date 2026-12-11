import { useEffect, useState } from 'react'
import { IonCard, IonCardContent, IonNote, IonSpinner } from '@ionic/react'
import { mediaUrl } from '../lib/api.js'
import cookDrawing from '../drawing-dish.webp'

/**
 * The picture of the dish, which comes after the rest of the meal: a spinner over a picture of a cook drawing while it
 * is drawn, then the picture and who drew it, or why there is none. With reduced motion the spinner holds still.
 *
 * @param title the dish's name, for the picture's alternative text
 * @param picture the picture event once it has come ({ id, note }), else null
 * @param failure why there is no picture, once that is known, else null
 */
export default function DishPictureCard({ title, picture, failure }) {
  const still = useReducedMotion()
  const drawing = picture == null && failure == null
  return (
    <IonCard className="dish-card" aria-busy={drawing ? 'true' : 'false'}>
      {/* Announced as it changes: the picture's coming, then that it came or why it didn't */}
      <IonCardContent aria-live="polite">
        {drawing && (
          <div className="dish-drawing" role="status">
            {/* Decorative: the status says what is happening */}
            <img className="dish-placeholder" src={cookDrawing} alt="" />
            <div className="dish-drawing-status">
              <IonSpinner name="crescent" paused={still} />
              <p>Drawing the dish…</p>
            </div>
          </div>
        )}
        {failure != null && <p className="dish-failed"><IonNote>{failure}</IonNote></p>}
        {picture != null && (
          <>
            {picture.id && <img className="dish" src={mediaUrl(picture.id)} alt={title} />}
            <p><IonNote>{picture.note}</IonNote></p>
          </>
        )}
      </IonCardContent>
    </IonCard>
  )
}

const REDUCE = '(prefers-reduced-motion: reduce)'

/** Whether the person asked for less motion, following the setting as it changes. */
function useReducedMotion() {
  const [reduce, setReduce] = useState(() => window.matchMedia?.(REDUCE).matches ?? false)
  useEffect(() => {
    const query = window.matchMedia?.(REDUCE)
    if (!query) return undefined
    const changed = () => setReduce(query.matches)
    query.addEventListener('change', changed)
    return () => query.removeEventListener('change', changed)
  }, [])
  return reduce
}
