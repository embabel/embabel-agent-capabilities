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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import kotlin.math.roundToInt

/**
 * A WAV as samples to work on: one array per channel, each sample on the 16-bit scale (-32768 to 32767), at [rate]
 * samples a second. [PitchShift] and [SpeechTone] read the speech model's WAV into one and write it back.
 */
internal class Pcm16(val rate: Float, val channels: List<FloatArray>) {

    /** The samples as a 16-bit PCM WAV, each rounded and clipped to the 16-bit range. */
    fun wav(): Media {
        val frames = channels.first().size
        val bytes = ByteArray(frames * channels.size * 2)
        for (i in 0 until frames) for ((c, samples) in channels.withIndex()) {
            val value = samples[i].roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            val at = (i * channels.size + c) * 2
            bytes[at] = value.toByte()
            bytes[at + 1] = (value shr 8).toByte()
        }
        val format = AudioFormat(rate, 16, channels.size, true, false)
        val out = ByteArrayOutputStream()
        AudioSystem.write(AudioInputStream(ByteArrayInputStream(bytes), format, frames.toLong()), AudioFileFormat.Type.WAVE, out)
        return Media.wav(out.toByteArray())
    }

    companion object {
        /** The [wav]'s samples, of any PCM the JDK reads, as 16-bit ones. */
        fun of(wav: Media): Pcm16 {
            require(wav.mimeType == Media.WAV) { "Expected a WAV, not ${wav.mimeType}" }
            val source = AudioSystem.getAudioInputStream(ByteArrayInputStream(wav.bytes))
            val count = source.format.channels
            val pcm = AudioFormat(source.format.sampleRate, 16, count, true, false)
            val bytes = AudioSystem.getAudioInputStream(pcm, source).readAllBytes()
            val frames = bytes.size / (2 * count)
            val channels = List(count) { c ->
                FloatArray(frames) { i ->
                    val at = (i * count + c) * 2
                    ((bytes[at].toInt() and 0xff) or (bytes[at + 1].toInt() shl 8)).toShort().toFloat()
                }
            }
            return Pcm16(source.format.sampleRate, channels)
        }
    }
}
