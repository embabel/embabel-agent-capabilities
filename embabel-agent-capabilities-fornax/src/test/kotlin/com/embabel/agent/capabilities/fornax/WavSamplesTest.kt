/*
 * Copyright 2024-2026 Embabel Pty Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.embabel.agent.capabilities.fornax

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import kotlin.test.assertEquals

/** What the transcriber is given from a WAV: the samples as floats, the channels averaged, at the WAV's own rate. */
class WavSamplesTest {

    private fun wav(bits: Int, channels: Int, rate: Float, pcm: ByteArray): ByteArray {
        val format = AudioFormat(AudioFormat.Encoding.PCM_SIGNED, rate, bits, channels, channels * bits / 8, rate, false)
        val out = ByteArrayOutputStream()
        AudioSystem.write(AudioInputStream(ByteArrayInputStream(pcm), format, (pcm.size / format.frameSize).toLong()), AudioFileFormat.Type.WAVE, out)
        return out.toByteArray()
    }

    private fun le16(vararg values: Int) = ByteArray(values.size * 2).also { b ->
        values.forEachIndexed { i, v -> b[2 * i] = v.toByte(); b[2 * i + 1] = (v shr 8).toByte() }
    }

    @Test
    fun `16-bit stereo is read as one channel, the two averaged`() {
        val read = WavSamples.read(wav(16, 2, 8000f, le16(16384, -16384, 16384, 0)))

        assertEquals(8000, read.rate)
        assertEquals(0f, read.samples[0], 1e-4f)
        assertEquals(0.25f, read.samples[1], 1e-4f)
        assertEquals(2 / 8000.0, read.seconds, 1e-9)
    }

    @Test
    fun `8-bit audio is read too`() {
        val read = WavSamples.read(wav(8, 1, 8000f, byteArrayOf(0, 64, 127)))

        assertEquals(3, read.samples.size)
    }

    @Test
    fun `bytes that aren't a WAV are refused`() {
        assertThrows<IllegalArgumentException> { WavSamples.read("not a wav".toByteArray()) }
    }
}
