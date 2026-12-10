// The server transcribes WAV, while browsers record WebM or MP4: this turns a recording into a 16 kHz mono WAV.

const RATE = 16000

/** The recording as a 16-bit, 16 kHz mono WAV blob. */
export async function toWav(recording) {
  const context = new AudioContext()
  let decoded
  try {
    decoded = await context.decodeAudioData(await recording.arrayBuffer())
  } finally {
    context.close()
  }
  const offline = new OfflineAudioContext(1, Math.max(1, Math.ceil(decoded.duration * RATE)), RATE)
  const source = offline.createBufferSource()
  source.buffer = decoded
  source.connect(offline.destination)
  source.start()
  const mono = await offline.startRendering()
  return new Blob([encodeWav(mono.getChannelData(0), RATE)], { type: 'audio/wav' })
}

/** Samples from -1 to 1 as the bytes of a 16-bit PCM WAV file. */
export function encodeWav(samples, rate) {
  const bytes = new DataView(new ArrayBuffer(44 + samples.length * 2))
  const text = (at, s) => [...s].forEach((c, i) => bytes.setUint8(at + i, c.charCodeAt(0)))
  text(0, 'RIFF')
  bytes.setUint32(4, 36 + samples.length * 2, true)
  text(8, 'WAVE')
  text(12, 'fmt ')
  bytes.setUint32(16, 16, true) // the format chunk's size
  bytes.setUint16(20, 1, true) // PCM
  bytes.setUint16(22, 1, true) // one channel
  bytes.setUint32(24, rate, true)
  bytes.setUint32(28, rate * 2, true) // bytes a second
  bytes.setUint16(32, 2, true) // bytes a sample
  bytes.setUint16(34, 16, true) // bits a sample
  text(36, 'data')
  bytes.setUint32(40, samples.length * 2, true)
  samples.forEach((sample, i) => {
    const s = Math.max(-1, Math.min(1, sample))
    bytes.setInt16(44 + i * 2, s < 0 ? s * 0x8000 : s * 0x7fff, true)
  })
  return bytes.buffer
}
