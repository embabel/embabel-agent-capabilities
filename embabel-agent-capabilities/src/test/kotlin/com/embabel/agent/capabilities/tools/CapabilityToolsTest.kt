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

import com.embabel.agent.api.tool.Tool
import com.embabel.agent.capabilities.Box
import com.embabel.agent.capabilities.CapabilityUnavailableException
import com.embabel.agent.capabilities.DetectedObject
import com.embabel.agent.capabilities.DetectionRequest
import com.embabel.agent.capabilities.ImageGeneration
import com.embabel.agent.capabilities.ImageRequest
import com.embabel.agent.capabilities.Media
import com.embabel.agent.capabilities.MediaRef
import com.embabel.agent.capabilities.MediaStore
import com.embabel.agent.capabilities.ObjectDetection
import com.embabel.agent.capabilities.SpeechRequest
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
    fun `a saved file's location is named beside its id`() {
        val store = object : MediaStore {
            override fun save(media: Media) = MediaRef("m1", media.mimeType, media.size.toLong(), "/media/m1.wav")
            override fun load(id: String): Media? = null
        }

        assertEquals("Saved speech: m1 (/media/m1.wav)", SpeechTools(SpeechSynthesis { Media.wav(byteArrayOf(1)) }, store).speak("hi", null))
    }

    @Test
    fun `image tool caps how many images an agent can ask for`() {
        val requests = mutableListOf<ImageRequest>()
        val tools = ImageTools(ImageGeneration { r -> requests += r; emptyList() }, MemoryStore())
        tools.generateImage("x", null, null, 50)
        tools.generateImage("x", null, null, 0)

        assertEquals(listOf(4, 1), requests.map { it.count })
    }

    @Test
    fun `speech tool saves the WAV`() {
        val store = MemoryStore()
        var asked: SpeechRequest? = null
        val answer = SpeechTools(SpeechSynthesis { asked = it; Media.wav(it.text.toByteArray()) }, store, "kokoro").speak("hello", "af_heart")

        assertEquals("Saved speech: m1", answer)
        assertEquals(SpeechRequest("hello", "kokoro", "af_heart"), asked)
        assertEquals("hello", String(store.saved.getValue("m1").bytes))
    }

    @Test
    fun `transcription tool reads saved audio by id`() {
        val store = MemoryStore()
        val ref = store.save(Media.wav(byteArrayOf(1)))
        var asked: TranscriptionRequest? = null
        val tools = TranscriptionTools(Transcription { asked = it; Transcript("hello there") }, store, "whisper")

        assertEquals("hello there", tools.transcribe(ref.id, "en"))
        assertEquals(TranscriptionRequest(Media.wav(byteArrayOf(1)), "whisper", "en"), asked)
        assertTrue(tools.transcribe("nope", null).startsWith("There is no saved audio"))
    }

    @Test
    fun `transcription tool says so when the id is not audio`() {
        val store = MemoryStore()
        val image = store.save(Media.png(byteArrayOf(1)))
        val tools = TranscriptionTools(Transcription { throw IllegalArgumentException("not audio") }, store)

        assertTrue(tools.transcribe(image.id, null).startsWith("${image.id} is image/png, not audio"))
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

    @Test
    fun `each tools class is an Embabel tool an agent can call without its optional arguments`() {
        val requests = mutableListOf<ImageRequest>()
        val store = MemoryStore()
        val image = Tool.fromInstance(ImageTools(ImageGeneration { r -> requests += r; listOf(Media.png(byteArrayOf(1))) }, store)).single()
        val speak = Tool.fromInstance(SpeechTools(SpeechSynthesis { Media.wav(byteArrayOf(2)) }, store)).single()
        val transcribe = Tool.fromInstance(TranscriptionTools(Transcription { Transcript("heard") }, store)).single()

        assertEquals(listOf("generate_image", "speak", "transcribe"), listOf(image, speak, transcribe).map { it.definition.name })
        image.call("""{"prompt": "a kiln"}""")
        assertEquals(ImageRequest("a kiln"), requests.single())
        speak.call("""{"text": "hi"}""")
        assertTrue("heard" in transcribe.call("""{"audioId": "m2"}""").toString())
    }

    @Test
    fun `object detection tool finds objects in a saved picture and says where they are`() {
        val store = MemoryStore()
        val picture = store.save(Media(byteArrayOf(1), Media.JPEG))
        var asked: DetectionRequest? = null
        val tools = ObjectDetectionTools(
            ObjectDetection { asked = it; listOf(DetectedObject("cup", Box(0.155, 0.297, 0.367, 0.562)), DetectedObject("apple", Box(0.4, 0.5, 0.6, 0.7), 0.9)) },
            store,
            "qwen3-vl-4b",
        )

        val answer = tools.findObjects(picture.id, " cup, apple ,, cup")

        assertEquals("cup: left 16%, top 30%, right 37%, bottom 56%\napple: left 40%, top 50%, right 60%, bottom 70%, score 0.90", answer)
        assertEquals(DetectionRequest(Media(byteArrayOf(1), Media.JPEG), "qwen3-vl-4b", listOf("cup", "apple")), asked)
    }

    @Test
    fun `object detection tool says so when there is no picture, or nothing is found, or the model can't run`() {
        val store = MemoryStore()
        val audio = store.save(Media.wav(byteArrayOf(1)))
        val picture = store.save(Media.png(byteArrayOf(1)))

        assertTrue(ObjectDetectionTools(ObjectDetection { emptyList() }, store).findObjects("nope").startsWith("There is no saved picture"))
        assertEquals("${audio.id} is audio/wav, not a picture", ObjectDetectionTools(ObjectDetection { emptyList() }, store).findObjects(audio.id))
        assertEquals("No objects found.", ObjectDetectionTools(ObjectDetection { emptyList() }, store).findObjects(picture.id))
        val unavailable = ObjectDetectionTools(ObjectDetection { throw CapabilityUnavailableException("model_not_loaded", "qwen3-vl-4b isn't loaded") }, store)
        assertEquals("Unavailable (model_not_loaded): qwen3-vl-4b isn't loaded", unavailable.findObjects(picture.id))
    }

    @Test
    fun `object detection tool is an Embabel tool callable without what to look for`() {
        val store = MemoryStore()
        val picture = store.save(Media.png(byteArrayOf(1)))
        val asked = mutableListOf<DetectionRequest>()
        val find = Tool.fromInstance(ObjectDetectionTools(ObjectDetection { asked += it; emptyList() }, store)).single()

        assertEquals("find_objects", find.definition.name)
        find.call("""{"imageId": "${picture.id}"}""")
        assertEquals(emptyList(), asked.single().lookFor)
    }
}
