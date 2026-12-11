import {
  IonButton, IonButtons, IonContent, IonHeader, IonIcon, IonItem, IonList, IonPage, IonTextarea, IonTitle, IonToolbar,
} from '@ionic/react'
import { closeCircle, server as serverIcon } from 'ionicons/icons'
import RecordButton from '../components/RecordButton.jsx'
import PhotoPicker from '../components/PhotoPicker.jsx'
import PhotoThumbnails from '../components/PhotoThumbnails.jsx'
import ServerScreen from '../components/ServerScreen.jsx'
import { isNative } from '../lib/server.js'
import header from '../start-header.webp'

/**
 * The start: a kitchen picture, then the photos, what the person would like, and Plan a meal, which goes to the results page. In the Android
 * app it asks for the server's address first, and changes it from the toolbar.
 *
 * @param start the photos, request and voice note being made ready, and their setters (App's useStart)
 * @param maxPhotos the most photos one run takes
 * @param server the Android app's server address, its setter, and whether the person is changing it
 * @param onPlan Plan a meal, called in the tap
 */
export default function StartPage({ start, maxPhotos, server, onPlan }) {
  const { photos, addPhoto, removePhoto, request, setRequest, voice, setVoice, voiceFailed, setVoiceFailed, problem, recorded } = start
  const askServer = isNative() && (server.address === null || server.changing)
  const nothingAsked = voice === null && !voiceFailed && request.trim() === ''

  return (
    <IonPage>
      <IonHeader>
        <IonToolbar>
          <IonTitle>Fridge to Table</IonTitle>
          {isNative() && !askServer && (
            <IonButtons slot="end">
              <IonButton aria-label="Change the server address" onClick={() => server.setChanging(true)}>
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
              current={server.address}
              onSaved={(saved) => {
                server.setAddress(saved)
                server.setChanging(false)
              }}
              onCancel={server.address === null ? undefined : () => server.setChanging(false)}
            />
          )
          : (
            <>
              {/* Decorative: the page says what it is in its title */}
              <img className="start-header" src={header} alt="" width="768" height="384" />
              <IonList inset>
                <PhotoPicker count={photos.length} max={maxPhotos} onPhoto={addPhoto} />
                <PhotoThumbnails photos={photos} onRemove={removePhoto} />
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
                  : <RecordButton onRecorded={recorded} onFailed={() => setVoiceFailed(true)} />}
                <IonButton shape="round" expand="block" disabled={photos.length === 0} onClick={onPlan}>Plan a meal</IonButton>
              </div>
              {problem && <p className="problem" role="alert">{problem}</p>}
            </>
          )}
      </IonContent>
    </IonPage>
  )
}
