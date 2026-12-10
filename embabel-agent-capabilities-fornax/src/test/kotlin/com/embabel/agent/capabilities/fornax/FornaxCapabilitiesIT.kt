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

import com.embabel.agent.capabilities.Capability
import com.embabel.agent.capabilities.CapabilityRegistry
import com.embabel.agent.capabilities.DetectionRequest
import com.embabel.agent.capabilities.ImageRequest
import com.embabel.agent.capabilities.Media
import com.embabel.agent.capabilities.RerankRequest
import com.embabel.agent.capabilities.SpeechRequest
import com.embabel.agent.capabilities.TranscriptionRequest
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.net.URI
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Against a real fornax-server, when `FORNAX_URL` is set. It needs an image, a speech and a transcription model the
 * server can run, for example:
 *
 * ```
 * fornax server -m flux2-klein -m kokoro -m whisper-base.en
 * FORNAX_URL=http://127.0.0.1:54154 mvn -Pintegration-tests verify
 * ```
 *
 * Reranking runs only when the server also has a reranker, such as `-m qwen3-reranker-0.6b`, and object detection
 * only when it has a vision model on Qwen3-VL's grid, such as `-m qwen3-vl-4b`. Its picture, `table.jpg`, was made
 * for this test with Z-Image Turbo: a mug, an apple, a pair of glasses and a potted plant on a table.
 */
@EnabledIfEnvironmentVariable(named = "FORNAX_URL", matches = ".+")
class FornaxCapabilitiesIT {

    private val fornax = FornaxCapabilities(URI.create(System.getenv("FORNAX_URL")), System.getenv("FORNAX_API_KEY"))

    @Test
    fun `lists a model for each capability`() {
        val registry = CapabilityRegistry(listOf(fornax))

        for (capability in listOf(Capability.IMAGE, Capability.SPEECH, Capability.TRANSCRIPTION))
            assertNotNull(registry.preferred(capability), "no $capability model in ${registry.models()}")
    }

    @Test
    fun `makes a PNG`() {
        val image = fornax.generateImages(ImageRequest("a red brick kiln at dusk", width = 256, height = 256, steps = 4, seed = 7)).single()

        assertEquals(Media.PNG, image.mimeType)
        assertTrue(image.bytes.copyOfRange(1, 4).contentEquals("PNG".toByteArray()), "not a PNG")
    }

    @Test
    fun `what it says, it hears`() {
        val speech = fornax.speak(SpeechRequest("The kiln is hot today."))
        assertTrue(String(speech.bytes, 0, 4) == "RIFF", "not a WAV")

        val transcript = fornax.transcribe(TranscriptionRequest(speech, language = "en"))

        assertTrue("kiln" in transcript.text.lowercase() || "hot" in transcript.text.lowercase(), "heard '${transcript.text}'")
        assertTrue(transcript.segments.isNotEmpty())
    }

    @Test
    fun `ranks the document that answers first`() {
        val reranker = CapabilityRegistry(listOf(fornax)).preferred(Capability.RERANK)
        assumeTrue(reranker != null, "the server has no reranker")

        val ranked = fornax.rerank(RerankRequest(
            "How hot does a brick kiln get?",
            listOf("Cats sleep for most of the day.", "A brick kiln fires clay at around 1000 degrees Celsius.", "Rain fell in Brisbane."),
            model = reranker!!.id,
        ))

        assertEquals(1, ranked.first().index, "ranked $ranked")
        assertEquals(3, ranked.size)
    }

    @Test
    fun `finds the objects on a table`() {
        val vision = CapabilityRegistry(listOf(fornax)).models(Capability.VISION).firstOrNull { it.id.startsWith("qwen3-vl") }
        assumeTrue(vision != null, "the server has no vision model on Qwen3-VL's grid")
        val picture = Media(checkNotNull(javaClass.getResource("/table.jpg")).readBytes(), Media.JPEG)

        val found = fornax.detectObjects(DetectionRequest(picture, vision?.id))

        val labels = found.map { it.label }
        for (expected in listOf("apple", "glasses", "plant")) assertTrue(labels.any { expected in it }, "found $labels")
        val apple = found.first { "apple" in it.label }.box
        assertTrue(apple.left > 0.4 && apple.right < 0.65, "the apple is in the middle, not at $apple")
    }
}
