import { afterEach, describe, expect, it, vi } from 'vitest'
import { encodeWav, toWav } from './wav.js'

describe('encodeWav', () => {
  it('writes a 16-bit mono PCM WAV with the samples clipped to range', () => {
    const bytes = new DataView(encodeWav(Float32Array.from([0, 1, -1, 2]), 16000))
    const text = (at) => String.fromCharCode(...new Uint8Array(bytes.buffer, at, 4))

    expect([text(0), text(8), text(12), text(36)]).toEqual(['RIFF', 'WAVE', 'fmt ', 'data'])
    expect(bytes.getUint32(24, true)).toBe(16000)
    expect(bytes.getUint32(40, true)).toBe(8)
    expect([0, 1, 2, 3].map((i) => bytes.getInt16(44 + i * 2, true))).toEqual([0, 32767, -32768, 32767])
  })
})

describe('toWav', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('turns a WebM/Opus recording, as Android records it, into a 16 kHz mono WAV', async () => {
    const decoded = { duration: 0.5 }
    const given = []
    vi.stubGlobal('AudioContext', class {
      async decodeAudioData(bytes) { given.push(bytes); return decoded }
      close() {}
    })
    vi.stubGlobal('OfflineAudioContext', class {
      constructor(channels, length, rate) { Object.assign(this, { channels, length, rate }); this.destination = {} }
      createBufferSource() { return { connect() {}, start() {} } }
      async startRendering() { return { getChannelData: () => new Float32Array(this.length).fill(0.5) } }
    })
    const recording = new Blob([new Uint8Array([0x1a, 0x45, 0xdf, 0xa3])], { type: 'audio/webm;codecs=opus' })

    const wav = await toWav(recording)

    expect(new Uint8Array(given[0])).toEqual(new Uint8Array([0x1a, 0x45, 0xdf, 0xa3]))
    expect(wav.type).toBe('audio/wav')
    const bytes = new DataView(await wav.arrayBuffer())
    expect(bytes.getUint32(24, true)).toBe(16000)
    expect(bytes.getUint32(40, true)).toBe(8000 * 2) // half a second of 16 kHz samples, two bytes each
  })
})
