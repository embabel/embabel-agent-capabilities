import { useEffect, useState } from 'react'
import { IonButton, IonIcon } from '@ionic/react'
import { closeCircle } from 'ionicons/icons'

/**
 * The photos taken so far, each a thumbnail with a button that removes it. photos are { id, file }; onRemove is
 * called with the id. While a run is going the photos can't be removed (disabled).
 */
export default function PhotoThumbnails({ photos, onRemove, disabled }) {
  if (photos.length === 0) return null
  return (
    <ul className="thumbnails" aria-label="The photos to plan from">
      {photos.map(({ id, file }, i) => (
        <Thumbnail key={id} file={file} name={`Photo ${i + 1} of ${photos.length}`} disabled={disabled} onRemove={() => onRemove(id)} />
      ))}
    </ul>
  )
}

function Thumbnail({ file, name, disabled, onRemove }) {
  const url = usePreview(file)
  return (
    <li>
      {url && <img src={url} alt={name} />}
      <IonButton className="remove" shape="round" size="small" color="medium" aria-label={`Remove ${name.toLowerCase()}`} disabled={disabled} onClick={onRemove}>
        <IonIcon slot="icon-only" icon={closeCircle} />
      </IonButton>
    </li>
  )
}

/** An object URL for the photo, freed when it changes or goes. */
function usePreview(file) {
  const [url, setUrl] = useState(null)
  useEffect(() => {
    const made = URL.createObjectURL(file)
    setUrl(made)
    return () => URL.revokeObjectURL(made)
  }, [file])
  return url
}
