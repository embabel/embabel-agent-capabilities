import { useState } from 'react'
import { IonIcon, IonItem } from '@ionic/react'
import { camera } from 'ionicons/icons'
import { Camera } from '@capacitor/camera'
import { isNative } from '../lib/server.js'

/**
 * Takes the photo of the fridge. In the Android app it opens the phone's camera (@capacitor/camera); in a browser it is
 * a file input that asks for the camera, which a phone's browser opens and a computer's treats as a file picker.
 * Calls onPhoto with the photo as a File.
 */
export default function PhotoPicker({ hasPhoto, onPhoto }) {
  const [problem, setProblem] = useState(null)
  const label = hasPhoto ? 'Take another photo' : 'Photograph your fridge'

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
      <IonItem lines="none">
        {isNative()
          ? (
            <button type="button" className="photo-picker" onClick={takeNative}>
              <IonIcon icon={camera} />
              <span>{label}</span>
            </button>
          )
          : (
            <label className="photo-picker">
              <IonIcon icon={camera} />
              <span>{label}</span>
              <input
                type="file"
                accept="image/*"
                capture="environment"
                aria-label="Photo of the fridge"
                onChange={(event) => onPhoto(event.target.files?.[0] ?? null)}
              />
            </label>
          )}
      </IonItem>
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
