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

import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.UnsupportedAudioFileException

/** A WAV's samples, as Fornax4j's transcriber takes them: one channel of floats from -1 to 1, at the WAV's own rate. */
internal class WavSamples private constructor(val samples: FloatArray, val rate: Int) {

    val seconds: Double get() = samples.size / rate.toDouble()

    companion object {

        /**
         * Reads a WAV of any sample size the JDK reads (8, 16, 24 or 32-bit PCM, or floats), its channels averaged
         * into one.
         *
         * @throws IllegalArgumentException for bytes that aren't a WAV the JDK can read
         */
        fun read(wav: ByteArray): WavSamples = try {
            AudioSystem.getAudioInputStream(ByteArrayInputStream(wav)).use { source ->
                val format = source.format
                val channels = format.channels
                val floats = AudioFormat(AudioFormat.Encoding.PCM_FLOAT, format.sampleRate, 32, channels, 4 * channels, format.sampleRate, false)
                val bytes = (if (format.matches(floats)) source else AudioSystem.getAudioInputStream(floats, source)).use { it.readAllBytes() }
                val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                val frames = buffer.remaining() / channels
                val samples = FloatArray(frames) { frame ->
                    var sum = 0f
                    for (c in 0 until channels) sum += buffer.get(frame * channels + c)
                    sum / channels
                }
                require(format.sampleRate > 0) { "The WAV has no sample rate" }
                WavSamples(samples, format.sampleRate.toInt())
            }
        } catch (e: UnsupportedAudioFileException) {
            throw IllegalArgumentException("Can't read the audio as a WAV: ${e.message}", e)
        } catch (e: IOException) {
            throw IllegalArgumentException("Can't read the audio as a WAV: ${e.message}", e)
        }
    }
}
