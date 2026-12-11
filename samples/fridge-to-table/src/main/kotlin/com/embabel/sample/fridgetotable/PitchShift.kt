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
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Moves the pitch of speech up or down by some semitones and keeps its length, so the speech model's pace stays as set.
 *
 * Two plain steps, on 16-bit PCM: the speech is resampled (read faster or slower, with a windowed-sinc filter), which
 * moves its pitch and changes its length by the same factor; then it is time-stretched back to its length by
 * WSOLA (waveform-similarity overlap-add), which repeats or drops short, overlapping pieces of the sound, each placed
 * where its waveform best lines up with the last, so the pitch is kept. A few semitones sound natural; a large shift
 * sounds processed.
 */
object PitchShift {

    /** The most a shift may be, either way: an octave. */
    const val MAX_SEMITONES = 12.0

    /** The [wav], its pitch moved by [semitones] (down when negative); the same [wav] for 0. */
    fun shift(wav: Media, semitones: Double): Media {
        require(abs(semitones) <= MAX_SEMITONES) { "A pitch shift is at most $MAX_SEMITONES semitones either way, not $semitones" }
        require(wav.mimeType == Media.WAV) { "A pitch shift takes a WAV, not ${wav.mimeType}" }
        if (semitones == 0.0) return wav
        val pcm = Pcm16.of(wav)
        val ratio = 2.0.pow(semitones / 12)
        return Pcm16(pcm.rate, pcm.channels.map { stretch(resample(it, ratio), it.size, pcm.rate) }).wav()
    }

    /**
     * The [samples] read at [ratio] times their speed: a higher pitch and shorter for a ratio over 1. The sinc filter
     * is narrowed when reading faster, so that no new tones fold down into the speech.
     */
    internal fun resample(samples: FloatArray, ratio: Double): FloatArray {
        val length = floor(samples.size / ratio).toInt()
        val cutoff = min(1.0, 1 / ratio)
        val reach = (TAPS / cutoff).toInt()
        return FloatArray(length) { i ->
            val at = i * ratio
            val centre = floor(at).toInt()
            var sum = 0.0
            var weights = 0.0
            for (j in centre - reach + 1..centre + reach) {
                val x = (at - j) * cutoff
                val weight = sinc(x) * sinc(x / TAPS)
                weights += weight
                if (j in samples.indices) sum += samples[j] * weight
            }
            if (weights == 0.0) 0f else (sum / weights).toFloat()
        }
    }

    /**
     * The [samples], [length] long, with their pitch kept (WSOLA): frames of about [FRAME_SECONDS], half overlapping
     * and Hann-windowed, are taken from the input at its pace and added at the output's, each moved by up to
     * [SEEK_SECONDS] to where it best continues the frame before it.
     */
    internal fun stretch(samples: FloatArray, length: Int, rate: Float): FloatArray {
        val frame = max(16, (rate * FRAME_SECONDS).roundToInt() and 1.inv())
        val hop = frame / 2
        val seek = max(1, (rate * SEEK_SECONDS).roundToInt())
        val window = FloatArray(frame) { (0.5 - 0.5 * cos(2 * PI * it / frame)).toFloat() }
        val out = FloatArray(length + frame)
        val weights = FloatArray(length + frame)
        val pace = samples.size.toDouble() / max(1, length)
        var previous = 0
        var k = 0
        while (k * hop < length) {
            val nominal = (k * hop * pace).roundToInt()
            val chosen = if (k == 0) 0 else bestMatch(samples, previous + hop, nominal, seek, frame)
            for (n in 0 until frame) {
                val w = window[n]
                out[k * hop + n] += w * sampleAt(samples, chosen + n)
                weights[k * hop + n] += w
            }
            previous = chosen
            k++
        }
        return FloatArray(length) { if (weights[it] > 1e-3f) out[it] / weights[it] else out[it] }
    }

    /**
     * Where, within [seek] of [nominal], a frame best matches the [natural] continuation of the last one: the most
     * correlated, over every [STRIDE]th sample of the frame, for speed.
     */
    private fun bestMatch(samples: FloatArray, natural: Int, nominal: Int, seek: Int, frame: Int): Int {
        var best = nominal
        var bestScore = Double.NEGATIVE_INFINITY
        for (candidate in max(0, nominal - seek)..nominal + seek) {
            var score = 0.0
            var n = 0
            while (n < frame) {
                score += sampleAt(samples, natural + n) * sampleAt(samples, candidate + n)
                n += STRIDE
            }
            if (score > bestScore) {
                bestScore = score
                best = candidate
            }
        }
        return best
    }

    private fun sampleAt(samples: FloatArray, i: Int) = if (i in samples.indices) samples[i] else 0f

    private fun sinc(x: Double) = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)

    /** The windowed-sinc filter's half-width, in samples of the slower of the two rates. */
    private const val TAPS = 8

    /** WSOLA's frame: long enough to hold a couple of periods of a low voice. */
    private const val FRAME_SECONDS = 0.04

    /** How far WSOLA moves a frame to line it up: about one period of a low voice. */
    private const val SEEK_SECONDS = 0.01

    /** Every how many samples WSOLA compares two frames. */
    private const val STRIDE = 2
}
