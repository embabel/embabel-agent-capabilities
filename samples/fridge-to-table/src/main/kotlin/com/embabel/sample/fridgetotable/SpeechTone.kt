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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Makes speech clearer and louder on small speakers, such as a laptop's or a phone's: an EQ, then the level raised (or
 * lowered) until its loudest sample is at a set peak. A voice moved down in pitch ([PitchShift]) sounds muffled there,
 * and the speech model's WAVs are quiet (about -27 dBFS on average).
 *
 * The EQ is three biquad filters, from the Audio EQ Cookbook (R. Bristow-Johnson), in this order: a high-pass at
 * [HIGH_PASS_HZ] (2-pole Butterworth), which takes away rumble that small speakers can't play anyway; a peak of
 * [PRESENCE_DB] at [PRESENCE_HZ], where speech is understood; and a peak of [AIR_DB] at [AIR_HZ], for crispness. It is
 * what `sox in.wav out.wav highpass 140 equalizer 2500 1q +4 equalizer 5000 1q +3 gain -n -1` does.
 */
object SpeechTone {

    const val HIGH_PASS_HZ = 140.0
    const val PRESENCE_HZ = 2500.0
    const val PRESENCE_DB = 4.0
    const val AIR_HZ = 5000.0
    const val AIR_DB = 3.0

    /** Each peak's width: a Q of 1, about an octave and a third. */
    const val PEAK_Q = 1.0

    /** A 2-pole Butterworth high-pass's Q: 1 over the square root of 2. */
    private const val BUTTERWORTH_Q = 0.7071067811865476

    /** The 16-bit scale's full scale, 0 dBFS. */
    private const val FULL_SCALE = 32767.0

    /**
     * The [wav] through the EQ when [equalise], then raised or lowered so its loudest sample, across its channels, is
     * at [peakDbfs] (-1 for 1 dB below full scale) when that is set. The same [wav] when neither is asked for; a silent
     * one is not raised.
     */
    fun shape(wav: Media, equalise: Boolean, peakDbfs: Double?): Media {
        require(peakDbfs == null || peakDbfs <= 0.0) { "A peak is at most 0 dBFS, not $peakDbfs" }
        if (!equalise && peakDbfs == null) return wav
        val pcm = Pcm16.of(wav)
        val channels = if (equalise) pcm.channels.map { equalised(it, pcm.rate.toDouble()) } else pcm.channels.map { it.copyOf() }
        if (peakDbfs != null) normalise(channels, peakDbfs)
        return Pcm16(pcm.rate, channels).wav()
    }

    /** The [samples] through the high-pass and the two peaks. */
    internal fun equalised(samples: FloatArray, rate: Double): FloatArray {
        val filters = listOf(
            Biquad.highPass(HIGH_PASS_HZ, BUTTERWORTH_Q, rate),
            Biquad.peak(PRESENCE_HZ, PEAK_Q, PRESENCE_DB, rate),
            Biquad.peak(AIR_HZ, PEAK_Q, AIR_DB, rate),
        )
        return filters.fold(samples) { signal, filter -> filter.run(signal) }
    }

    /** Scales every channel by one gain, so the loudest sample of any is at [peakDbfs]. */
    private fun normalise(channels: List<FloatArray>, peakDbfs: Double) {
        val peak = channels.maxOf { samples -> samples.maxOfOrNull(::abs) ?: 0f }
        if (peak == 0f) return
        val gain = (FULL_SCALE * 10.0.pow(peakDbfs / 20) / peak).toFloat()
        for (samples in channels) for (i in samples.indices) samples[i] *= gain
    }

    /** One second-order filter, its coefficients divided by a0, run in direct form I. */
    internal class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {

        fun run(input: FloatArray): FloatArray {
            var x1 = 0.0
            var x2 = 0.0
            var y1 = 0.0
            var y2 = 0.0
            return FloatArray(input.size) { i ->
                val x = input[i].toDouble()
                val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
                x2 = x1
                x1 = x
                y2 = y1
                y1 = y
                y.toFloat()
            }
        }

        companion object {
            private fun of(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) =
                Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)

            /** The cookbook's high-pass at [hertz] with a [q]. */
            fun highPass(hertz: Double, q: Double, rate: Double): Biquad {
                val w = 2 * PI * hertz / rate
                val alpha = sin(w) / (2 * q)
                val c = cos(w)
                return of((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + alpha, -2 * c, 1 - alpha)
            }

            /** The cookbook's peaking EQ at [hertz], [db] up (or down), with a [q]. */
            fun peak(hertz: Double, q: Double, db: Double, rate: Double): Biquad {
                val a = 10.0.pow(db / 40)
                val w = 2 * PI * hertz / rate
                val alpha = sin(w) / (2 * q)
                val c = cos(w)
                return of(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
            }
        }
    }
}
