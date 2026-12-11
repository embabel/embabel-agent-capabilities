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
package com.embabel.sample.fridgetotable

import com.embabel.agent.capabilities.Media
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PitchShiftTest {

    private val rate = 24000f

    private fun tone(hertz: Double, seconds: Double, channels: Int = 1) = Media.wav(StubFornax.tone(hertz, seconds, rate, channels))

    private class Read(val format: AudioFormat, val frames: Long, val first: DoubleArray)

    /** The WAV, read back as a WAV: its format, its length and its first channel. */
    private fun read(wav: Media): Read {
        val stream = AudioSystem.getAudioInputStream(ByteArrayInputStream(wav.bytes))
        val bytes = stream.readAllBytes()
        val channels = stream.format.channels
        val frames = bytes.size / (2 * channels)
        val first = DoubleArray(frames) { i -> ((bytes[i * channels * 2].toInt() and 0xff) or (bytes[i * channels * 2 + 1].toInt() shl 8)).toShort().toDouble() }
        return Read(stream.format, stream.frameLength, first)
    }

    /** The tone's frequency, from how often it crosses zero going up, away from the ends. */
    private fun frequency(samples: DoubleArray): Double {
        val from = samples.size / 4
        val to = samples.size * 3 / 4
        val ups = (from + 1 until to).filter { samples[it - 1] < 0 && samples[it] >= 0 }
        return (ups.size - 1) * rate / (ups.last() - ups.first()).toDouble()
    }

    @Test
    fun `three semitones down moves a tone down by 2 to the minus a quarter, in a WAV of the same rate and length`() {
        val shifted = read(PitchShift.shift(tone(220.0, 2.0), -3.0))

        assertEquals(rate, shifted.format.sampleRate)
        assertEquals(16, shifted.format.sampleSizeInBits)
        assertEquals(1, shifted.format.channels)
        assertEquals(48000L, shifted.frames)
        val expected = 220 * 2.0.pow(-3.0 / 12)  // 185.0 Hz
        val found = frequency(shifted.first)
        assertTrue(abs(found - expected) / expected < 0.01, "Expected about $expected Hz, found $found")
    }

    @Test
    fun `a shift up moves a tone up, and keeps its length and loudness`() {
        val shifted = read(PitchShift.shift(tone(300.0, 1.5), 5.0))

        assertEquals(36000L, shifted.frames)
        val expected = 300 * 2.0.pow(5.0 / 12)
        val found = frequency(shifted.first)
        assertTrue(abs(found - expected) / expected < 0.01, "Expected about $expected Hz, found $found")
        val peak = shifted.first.slice(9000 until 27000).maxOf(::abs)
        assertTrue(peak in 10000.0..13500.0, "Peak $peak")
    }

    @Test
    fun `each channel of a stereo WAV is shifted`() {
        val shifted = read(PitchShift.shift(tone(220.0, 1.0, channels = 2), -3.0))

        assertEquals(2, shifted.format.channels)
        assertEquals(24000L, shifted.frames)
        val expected = 220 * 2.0.pow(-3.0 / 12)
        assertTrue(abs(frequency(shifted.first) - expected) / expected < 0.01)
    }

    @Test
    fun `no shift gives back the same WAV, and a shift is at most an octave`() {
        val wav = tone(220.0, 0.5)
        assertSame(wav, PitchShift.shift(wav, 0.0))
        assertThrows<IllegalArgumentException> { PitchShift.shift(wav, -13.0) }
        assertThrows<IllegalArgumentException> { PitchShift.shift(Media.png(byteArrayOf(1)), -3.0) }
    }

    /** A second of a tone, as a WAV of [bits]-bit PCM at [rate] samples a second. */
    private fun wavOf(bits: Int, rate: Float): Media {
        val sixteen = AudioSystem.getAudioInputStream(ByteArrayInputStream(StubFornax.tone(220.0, 1.0, rate)))
        val format = AudioFormat(rate, bits, 1, bits != 8, false)
        val converted = AudioSystem.getAudioInputStream(format, sixteen)
        return Media.wav(ByteArrayOutputStream().also { AudioSystem.write(converted, AudioFileFormat.Type.WAVE, it) }.toByteArray())
    }

    @Test
    fun `a WAV shorter than a frame, or empty, or of one sample, keeps its length and does not fail`() {
        for (frames in listOf(0, 1, 7, 100, 700)) {
            val shifted = read(PitchShift.shift(Media.wav(StubFornax.tone(220.0, frames / 24000.0)), -3.0))

            assertEquals(frames.toLong(), shifted.frames, "$frames frames")
        }
    }

    @Test
    fun `8-bit, 24-bit and 8 kHz WAVs are shifted and come back as 16-bit of their own rate and length`() {
        for ((bits, hertz) in listOf(8 to 24000f, 24 to 24000f, 16 to 8000f)) {
            val shifted = read(PitchShift.shift(wavOf(bits, hertz), -3.0))

            assertEquals(hertz, shifted.format.sampleRate, "$bits bits")
            assertEquals(16, shifted.format.sampleSizeInBits, "$bits bits")
            assertEquals(hertz.toLong(), shifted.frames, "$bits bits")
        }
    }

    @Test
    fun `a full-scale square wave, which the filter overshoots, is clipped, not wrapped round`() {
        val square = FloatArray(24000) { if (it / 60 % 2 == 0) 32767f else -32768f }
        assertTrue(PitchShift.resample(square, 2.0.pow(5.0 / 12)).any { it > 32767.5f || it < -32768.5f }, "the test needs an overshoot")
        val loud = ByteArray(square.size * 2)
        for ((i, v) in square.withIndex()) { loud[i * 2] = v.toInt().toByte(); loud[i * 2 + 1] = (v.toInt() shr 8).toByte() }
        val wav = Media.wav(ByteArrayOutputStream().also {
            AudioSystem.write(AudioInputStream(ByteArrayInputStream(loud), AudioFormat(24000f, 16, 1, true, false), 24000), AudioFileFormat.Type.WAVE, it)
        }.toByteArray())

        val s = read(PitchShift.shift(wav, 5.0)).first

        // a wrapped overshoot is a sample of one sign between two strongly of the other
        for (i in 1 until s.size - 1) {
            assertTrue(!(s[i] < 0 && s[i - 1] > 20000 && s[i + 1] > 20000) && !(s[i] > 0 && s[i - 1] < -20000 && s[i + 1] < -20000), "sample $i wrapped")
        }
    }
}
