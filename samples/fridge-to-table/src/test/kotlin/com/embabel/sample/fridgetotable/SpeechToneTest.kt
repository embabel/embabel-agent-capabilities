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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SpeechToneTest {

    private val rate = 24000.0

    /** Two seconds of tones at each of [hertz], each at [amplitude], added, at 24 kHz. */
    private fun tones(vararg hertz: Int, amplitude: Double = 2000.0) =
        FloatArray(48000) { i -> hertz.sumOf { amplitude * sin(2 * PI * it * i / rate) }.toFloat() }

    /** How strong the tone at [hertz] is in the second second of [samples] (a whole number of its periods). */
    private fun level(samples: FloatArray, hertz: Int): Double {
        var re = 0.0
        var im = 0.0
        for (i in 24000 until 48000) {
            re += samples[i] * cos(2 * PI * hertz * i / rate)
            im += samples[i] * sin(2 * PI * hertz * i / rate)
        }
        return 2 * sqrt(re * re + im * im) / 24000
    }

    private fun db(after: FloatArray, before: FloatArray, hertz: Int) = 20 * log10(level(after, hertz) / level(before, hertz))

    @Test
    fun `2,5 kHz rises 4 dB and 5 kHz 3 dB, with each peak's skirt over the other accounted for, and 50 Hz is cut`() {
        val before = tones(50, 1000, 2500, 5000)
        val after = SpeechTone.equalised(before, rate)

        // The cookbook filters' own response: at 2.5 kHz the 5 kHz peak adds 0.70 dB, at 5 kHz the 2.5 kHz peak adds
        // 0.94 dB, and the high-pass takes off less than 0.01 dB at either
        val presence = db(after, before, 2500) - 0.70
        val air = db(after, before, 5000) - 0.94
        assertTrue(abs(presence - 4.0) <= 0.5, "2.5 kHz rose ${presence} dB")
        assertTrue(abs(air - 3.0) <= 0.5, "5 kHz rose ${air} dB")
        assertTrue(db(after, before, 50) < -15, "50 Hz fell only ${db(after, before, 50)} dB")
        assertTrue(abs(db(after, before, 1000) - 0.79) < 0.3, "1 kHz moved ${db(after, before, 1000)} dB")
    }

    @Test
    fun `the output peaks at -1 dBFS, unclipped, raised from quiet or lowered from loud`() {
        for (amplitude in listOf(300.0, 9000.0)) {
            val wav = Pcm16(24000f, listOf(tones(220, 2500, amplitude = amplitude))).wav()

            val shaped = Pcm16.of(SpeechTone.shape(wav, equalise = true, peakDbfs = -1.0)).channels.single()

            val peak = 20 * log10(shaped.maxOf(::abs) / 32767.0)
            assertTrue(abs(peak + 1) <= 0.1, "peaked at $peak dBFS from $amplitude")
            assertTrue(shaped.none { abs(it) >= 32767f }, "clipped from $amplitude")
        }
    }

    @Test
    fun `stereo channels are equalised alike and raised by one gain, so their balance stays`() {
        val left = tones(2500)
        val right = FloatArray(left.size) { left[it] / 2 }
        val wav = Pcm16(24000f, listOf(left, right)).wav()

        val shaped = Pcm16.of(SpeechTone.shape(wav, equalise = true, peakDbfs = -1.0)).channels
        val (l, r) = shaped

        assertEquals(2, shaped.size)
        assertTrue(abs(20 * log10(level(l, 2500) / level(r, 2500)) - 20 * log10(2.0)) < 0.05)
        assertTrue(abs(20 * log10(l.maxOf(::abs) / 32767.0) + 1) <= 0.1)
    }

    @Test
    fun `short or silent WAVs keep their length, and silence isn't raised`() {
        for (frames in listOf(0, 1, 5)) {
            val wav = Pcm16(24000f, listOf(FloatArray(frames) { 1000f })).wav()
            assertEquals(frames, Pcm16.of(SpeechTone.shape(wav, equalise = true, peakDbfs = -1.0)).channels.single().size)
        }
        val silent = Pcm16(24000f, listOf(FloatArray(2400))).wav()
        assertTrue(Pcm16.of(SpeechTone.shape(silent, equalise = true, peakDbfs = -1.0)).channels.single().all { it == 0f })
    }

    @Test
    fun `with the EQ off and no peak, the WAV is given back as it is, and a peak over 0 dBFS is refused`() {
        val wav = Pcm16(24000f, listOf(tones(440))).wav()

        assertSame(wav, SpeechTone.shape(wav, equalise = false, peakDbfs = null))
        assertThrows<IllegalArgumentException> { SpeechTone.shape(wav, equalise = true, peakDbfs = 1.0) }
    }

    @Test
    fun `the peak alone, with the EQ off, only changes the level`() {
        val before = tones(1000, 3000)
        val wav = Pcm16(24000f, listOf(before)).wav()

        val after = Pcm16.of(SpeechTone.shape(wav, equalise = false, peakDbfs = -1.0)).channels.single()

        assertTrue(abs(db(after, before, 1000) - db(after, before, 3000)) < 0.05)
        assertTrue(abs(20 * log10(after.maxOf(::abs) / 32767.0) + 1) <= 0.1)
    }
}
