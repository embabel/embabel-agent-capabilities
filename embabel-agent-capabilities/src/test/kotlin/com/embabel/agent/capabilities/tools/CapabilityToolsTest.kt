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
package com.embabel.agent.capabilities.tools

import com.embabel.agent.capabilities.CapabilityUnavailableException
import com.embabel.agent.capabilities.ImageGeneration
import com.embabel.agent.capabilities.ImageRequest
import com.embabel.agent.capabilities.Media
import com.embabel.agent.capabilities.MediaRef
import com.embabel.agent.capabilities.MediaStore
import com.embabel.agent.capabilities.SpeechSynthesis
import com.embabel.agent.capabilities.Transcript
import com.embabel.agent.capabilities.Transcription
import com.embabel.agent.capabilities.TranscriptionRequest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CapabilityToolsTest {

    /** Keeps media in memory under ids m1, m2, ... */
    private class MemoryStore : MediaStore {
        val saved = linkedMapOf<String, Media>()
        override fun save(media: Media) = MediaRef("m${saved.size + 1}", media.mimeType, media.size.toLong()).also { saved[it.id] = media }
        override fun load(id: String) = saved[id]
    }

    @Test
    fun `image tool saves each image and names its id`() {
        val requests = mutableListOf<ImageRequest>()
        val store = MemoryStore()
        val tools = ImageTools(ImageGeneration { r -> requests += r; List(r.count) { Media.png(byteArrayOf(it.toByte())) } }, store, "flux2-klein")

        val answer = tools.generateImage("a kiln at dusk", 512, null, 2)

        assertEquals("Saved 2 image(s): m1, m2", answer)
        assertEquals(ImageRequest("a kiln at dusk", "flux2-klein", 512, 1024, 2), requests.single())
    }

    @Test
    fun `image tool caps how many images an agent can ask for`() {
        val requests = mutableListOf<ImageRequest>()
        ImageTools(ImageGeneration { r -> requests += r; emptyList() }, MemoryStore()).generateImage("x", null, null, 50)

        assertEquals(4, requests.single().count)
    }

    @Test
    fun `speech tool saves the WAV`() {
        val store = MemoryStore()
        val answer = SpeechTools(SpeechSynthesis { Media.wav(it.text.toByteArray()) }, store).speak("hello", null)

        assertEquals("Saved speech: m1", answer)
        assertEquals("hello", String(store.saved.getValue("m1").bytes))
    }

    @Test
    fun `transcription tool reads saved audio by id`() {
        val store = MemoryStore()
        val ref = store.save(Media.wav(byteArrayOf(1)))
        var asked: TranscriptionRequest? = null
        val tools = TranscriptionTools(Transcription { asked = it; Transcript("hello there") }, store)

        assertEquals("hello there", tools.transcribe(ref.id, "en"))
        assertEquals("en", asked?.language)
        assertTrue(tools.transcribe("nope", null).startsWith("There is no saved audio"))
    }

    @Test
    fun `a model that can't run now is an answer, not an exception`() {
        val tools = SpeechTools(SpeechSynthesis { throw CapabilityUnavailableException("model_not_loaded", "kokoro isn't loaded", "kokoro") }, MemoryStore())

        assertEquals("Unavailable (model_not_loaded): kokoro isn't loaded", tools.speak("hi", null))
    }

    @Test
    fun `other failures still throw`() {
        val tools = SpeechTools(SpeechSynthesis { throw IllegalStateException("boom") }, MemoryStore())

        assertThrows<IllegalStateException> { tools.speak("hi", null) }
    }
}
