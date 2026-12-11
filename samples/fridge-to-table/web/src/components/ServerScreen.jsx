import { useEffect, useRef, useState } from 'react'
import {
  IonButton, IonCard, IonCardContent, IonCardHeader, IonCardTitle, IonIcon, IonItem, IonLabel, IonList, IonListHeader,
} from '@ionic/react'
import { checkmarkCircle, warning } from 'ionicons/icons'
import { checkServer, EXAMPLE, rememberWorked, saveServer, workedServers } from '../lib/server.js'
import { explain, testServer } from '../lib/connection.js'

/**
 * Asks the Android app's user where Fridge to Table runs. Shown at first launch, and again from the toolbar to change
 * it. The field starts with the shape of a Tailscale address for the person to fill in, or the address already saved.
 *
 * The address is tested before it is saved (connection.js); one that fails is saved only with "Save anyway" (the
 * computer may be off right now). Addresses that tested OK are offered again. Calls onSaved with the address once it is
 * saved; onCancel (if given) leaves it as it was.
 */
export default function ServerScreen({ current, onSaved, onCancel }) {
  const [address, setAddress] = useState(current ?? EXAMPLE)
  const [problem, setProblem] = useState(null)
  const [testing, setTesting] = useState(false)
  const [result, setResult] = useState(null) // the last test's: { address, outcome, ... }
  const [worked, setWorked] = useState(workedServers)
  // Each test, edit and leaving the screen counts up, so that an answer that comes after any of them is dropped
  const attempt = useRef(0)
  const field = useRef(null)
  const tailnetToFill = useRef(false)
  const typed = checkedOrNull(address)
  const plain = typed?.startsWith('http:') ?? false
  const said = result && explain(result, result.address)
  const others = worked.filter((each) => each !== typed)
  const suggestion = result?.suggestion

  useEffect(() => () => { attempt.current += 1 }, [])
  useEffect(() => {
    // After filling in a suggested Tailscale name, select its "<tailnet>" for the person to type over
    if (!tailnetToFill.current || !field.current) return
    tailnetToFill.current = false
    const at = address.indexOf('<tailnet>')
    if (at >= 0) {
      field.current.focus()
      field.current.setSelectionRange(at, at + '<tailnet>'.length)
    }
  }, [address])

  function edit(value) {
    attempt.current += 1
    setAddress(value)
    setProblem(null)
    setResult(null)
    setTesting(false)
  }

  /** Tests the address; saves it too when asked to and it is Fridge to Table. */
  async function test({ andSave }) {
    let checked
    try {
      checked = checkServer(address)
    } catch (e) {
      setProblem(e.message)
      return
    }
    const mine = ++attempt.current
    setProblem(null)
    setResult(null)
    setTesting(true)
    const found = await testServer(checked)
    if (mine !== attempt.current) return
    setTesting(false)
    setResult({ ...found, address: checked })
    if (found.outcome !== 'ok') return
    rememberWorked(checked)
    setWorked(workedServers())
    if (andSave) onSaved(saveServer(checked))
  }

  function saveAnyway() {
    try {
      onSaved(saveServer(address))
    } catch (e) {
      setProblem(e.message)
    }
  }

  return (
    <div className="server-screen">
      <IonCard>
        <IonCardHeader>
          <IonCardTitle>Where is Fridge to Table running?</IonCardTitle>
        </IonCardHeader>
        <IonCardContent>
          Give the address of the computer that runs the app. With Tailscale on that computer and on this phone, and
          {' '}<code>tailscale serve --bg 8080</code> on the computer, it is the computer&apos;s Tailscale address.
        </IonCardContent>
      </IonCard>
      <IonList inset>
        <IonItem>
          <label className="server-field">
            <span>Server address</span>
            <input
              ref={field}
              type="url"
              inputMode="url"
              autoCapitalize="off"
              autoCorrect="off"
              spellCheck={false}
              list="server-suggestions"
              value={address}
              onChange={(event) => edit(event.target.value)}
            />
            <datalist id="server-suggestions">
              {[suggestion, ...others].filter(Boolean).map((each) => <option key={each} value={each} />)}
            </datalist>
          </label>
        </IonItem>
        {plain && (
          <IonItem lines="none" className="server-warning">
            <IonIcon slot="start" icon={warning} color="warning" aria-hidden="true" />
            <IonLabel>
              This address is plain HTTP: anyone on the network between this phone and the computer can see your
              photos and requests. Prefer HTTPS.
            </IonLabel>
          </IonItem>
        )}
      </IonList>
      {problem && <p className="problem" role="alert">{problem}</p>}
      {said?.ok && (
        // Ionic's success colour is for icons, not text: on the page it is too faint to read
        <div className="server-result" role="status">
          <IonIcon icon={checkmarkCircle} color="success" aria-hidden="true" />{said.text}
        </div>
      )}
      {said && !said.ok && <p className="problem server-result" role="alert">{said.text}</p>}
      {suggestion && (
        <div className="ion-padding-horizontal">
          <IonButton
            shape="round"
            fill="outline"
            onClick={() => {
              tailnetToFill.current = true
              edit(suggestion)
            }}
          >
            Fill in {suggestion}
          </IonButton>
        </div>
      )}
      {others.length > 0 && (
        <IonList inset className="server-worked">
          <IonListHeader>Worked before</IonListHeader>
          {others.map((each) => (
            <IonItem key={each} button detail={false} onClick={() => edit(each)}>
              <IonLabel>{each}</IonLabel>
            </IonItem>
          ))}
        </IonList>
      )}
      <div className="ion-padding-horizontal">
        <IonButton shape="round" expand="block" disabled={testing} onClick={() => test({ andSave: true })}>
          {testing ? 'Testing…' : 'Use this server'}
        </IonButton>
        {said && !said.ok && <IonButton shape="round" expand="block" fill="outline" onClick={saveAnyway}>Save anyway</IonButton>}
        <IonButton shape="round" expand="block" fill="clear" disabled={testing} onClick={() => test({ andSave: false })}>Test connection</IonButton>
        {onCancel && <IonButton shape="round" expand="block" fill="clear" color="medium" onClick={onCancel}>Keep {current}</IonButton>}
      </div>
    </div>
  )
}

/** The address as checkServer answers it (as saved and remembered), or null while it isn't one. */
function checkedOrNull(address) {
  try {
    return checkServer(address)
  } catch {
    return null
  }
}
