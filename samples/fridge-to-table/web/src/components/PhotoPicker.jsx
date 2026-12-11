import { useRef, useState } from 'react'
import { IonIcon, IonItem, IonLabel } from '@ionic/react'
import { camera } from 'ionicons/icons'
import { Camera } from '@capacitor/camera'
import { isNative } from '../lib/server.js'

/**
 * Takes a photo of the fridge, one at a time, up to max. In the Android app it opens the phone's camera (@capacitor/camera); in a browser it is
 * a file input that asks for the camera, which a phone's browser opens and a computer's treats as a file picker. Either
 * way it shows as one of Ionic's list items.
 * Calls onPhoto with the photo as a File. count is how many photos there are already: at max it takes no more.
 */
export default function PhotoPicker({ count, max, onPhoto }) {
  const [problem, setProblem] = useState(null)
  const input = useRef(null)
  const full = count >= max
  const label = count === 0 ? 'Photograph your fridge' : full ? `${max} photos, the most for one meal` : 'Add another photo'

  async function takeNative() {
    setProblem(null)
    try {
      onPhoto(await nativePhoto())
    } catch (e) {
      // Backing out of the camera rejects too: that needs no message
      if (!/cancel|no picture/i.test(e.message)) setProblem(`The camera didn't give a photo: ${e.message}`)
    }
  }

  return (
    <>
      <IonItem button detail={false} lines="none" className="photo-picker" disabled={full} onClick={isNative() ? takeNative : () => input.current.click()}>
        <IonIcon slot="start" icon={camera} color="primary" aria-hidden="true" />
        {/* Keyed by its text, so that a new label takes the old one's place rather than adding its text beside it */}
        <IonLabel key={label} color="primary">{label}</IonLabel>
      </IonItem>
      {!isNative() && (
        <input
          ref={input}
          type="file"
          accept="image/*"
          capture="environment"
          hidden
          aria-label="Photo of the fridge"
          onChange={(event) => {
            onPhoto(event.target.files?.[0] ?? null)
            // Emptied, so that picking the same file again still counts as a photo
            event.target.value = ''
          }}
        />
      )}
      {problem && <p className="problem" role="alert">{problem}</p>}
    </>
  )
}

/** A photo from the phone's camera, as a JPEG File. */
async function nativePhoto() {
  const taken = await Camera.takePhoto({ quality: 85, correctOrientation: true })
  // webPath is a URL the WebView serves from the app's own files
  const blob = await (await fetch(taken.webPath)).blob()
  return new File([blob], 'fridge.jpg', { type: 'image/jpeg' })
}
