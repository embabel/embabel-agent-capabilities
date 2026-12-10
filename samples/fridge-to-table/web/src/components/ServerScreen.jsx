import { useState } from 'react'
import { IonButton, IonItem, IonList, IonNote } from '@ionic/react'
import { checkServer, EXAMPLE, saveServer } from '../lib/server.js'

/**
 * Asks the Android app's user where Fridge to Table runs. Shown at first launch, and again from the toolbar to change
 * it. The field starts with the shape of a Tailscale address for the person to fill in, or the address already saved.
 * Calls onSaved with the address once it is checked and remembered; onCancel (if given) leaves it as it was.
 */
export default function ServerScreen({ current, onSaved, onCancel }) {
  const [address, setAddress] = useState(current ?? EXAMPLE)
  const [problem, setProblem] = useState(null)
  const plain = isPlainHttp(address)

  function save() {
    try {
      onSaved(saveServer(address))
    } catch (e) {
      setProblem(e.message)
    }
  }

  return (
    <div className="server-screen">
      <h2>Where is Fridge to Table running?</h2>
      <p>
        Give the address of the computer that runs the app. With Tailscale on that computer and on this phone, and
        {' '}<code>tailscale serve --bg 8080</code> on the computer, it is the computer&apos;s Tailscale address.
      </p>
      <IonList inset>
        <IonItem>
          <label className="server-field">
            <span>Server address</span>
            <input
              type="url"
              inputMode="url"
              autoCapitalize="off"
              autoCorrect="off"
              spellCheck={false}
              value={address}
              onChange={(event) => {
                setAddress(event.target.value)
                setProblem(null)
              }}
            />
          </label>
        </IonItem>
      </IonList>
      {plain && (
        <IonNote color="warning" className="server-warning">
          This address is plain HTTP: anyone on the network between this phone and the computer can see your photos
          and requests. Prefer HTTPS.
        </IonNote>
      )}
      {problem && <p className="problem" role="alert">{problem}</p>}
      <div className="actions">
        <IonButton expand="block" onClick={save}>Use this server</IonButton>
        {onCancel && <IonButton expand="block" fill="clear" color="medium" onClick={onCancel}>Keep {current}</IonButton>}
      </div>
    </div>
  )
}

function isPlainHttp(address) {
  try {
    return checkServer(address).startsWith('http:')
  } catch {
    return false
  }
}
