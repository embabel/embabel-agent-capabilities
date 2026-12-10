import { describe, expect, it } from 'vitest'
import { encodeWav } from './wav.js'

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
