import { useRef, useState } from 'react'
import { IonButton, IonIcon } from '@ionic/react'
import { mic } from 'ionicons/icons'

/**
 * Records while held down. Calls onRecorded with the recording, as the browser made it, when let go. Let go before the
 * microphone opened, nothing is recorded.
 */
export default function RecordButton({ onRecorded, disabled }) {
  const recorder = useRef(null)
  const held = useRef(false)
  const [recording, setRecording] = useState(false)
  const [problem, setProblem] = useState(null)

  async function start() {
    held.current = true
    setProblem(null)
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true })
      if (!held.current) {
        // Let go while the microphone was being opened (or its permission asked): there's nothing to record
        stream.getTracks().forEach((track) => track.stop())
        return
      }
      const chunks = []
      const media = new MediaRecorder(stream)
      media.ondataavailable = (event) => event.data.size && chunks.push(event.data)
      media.onstop = () => {
        stream.getTracks().forEach((track) => track.stop())
        if (chunks.length) onRecorded(new Blob(chunks, { type: media.mimeType }))
      }
      media.start()
      recorder.current = media
      setRecording(true)
    } catch (e) {
      setProblem(window.isSecureContext ? `The microphone isn't available: ${e.message}` : 'The microphone needs the page on HTTPS.')
    }
  }

  function stop() {
    held.current = false
    recorder.current?.stop()
    recorder.current = null
    setRecording(false)
  }

  return (
    <>
      <IonButton
        shape="round"
        expand="block"
        fill={recording ? 'solid' : 'outline'}
        color={recording ? 'danger' : 'primary'}
        disabled={disabled}
        onPointerDown={start}
        onPointerUp={stop}
        onPointerLeave={() => held.current && stop()}
        onContextMenu={(event) => event.preventDefault()}
      >
        <IonIcon slot="start" icon={mic} />
        {recording ? 'Recording: let go to stop' : 'Hold to speak your request'}
      </IonButton>
      {problem && <p className="problem">{problem}</p>}
    </>
  )
}
