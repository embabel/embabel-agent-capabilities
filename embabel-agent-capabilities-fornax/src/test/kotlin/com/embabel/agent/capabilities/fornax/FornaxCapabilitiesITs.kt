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
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.liberationdata.fornax.api.Fornax
import org.liberationdata.fornax.api.FornaxConfig
import java.net.URI
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The live tests, the same in both places a model can run: on a Fornax4j Server ([FornaxServerIT]) and in-process
 * ([FornaxInProcessIT]). Each needs an image, a speech and a transcription model, and runs reranking only with a
 * reranker, and object detection only with a vision model on Qwen3-VL's grid (`qwen3-vl-4b`). Its picture,
 * `table.jpg`, was made for this test with Z-Image Turbo: a mug, an apple, a pair of glasses and a potted plant on a
 * table.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class FornaxCapabilitiesContract(config: FornaxConfig) {

    private val opened = Fornax.open(config)
    protected val fornax = FornaxCapabilities(opened, config.server())
    private val registry = CapabilityRegistry(listOf(fornax))

    /** The model for [capability] to use, or null for the readiest. */
    protected open fun model(capability: Capability): String? = null

    @AfterAll
    fun close() = opened.close()

    @Test
    fun `lists a model for each capability`() {
        for (capability in listOf(Capability.IMAGE, Capability.SPEECH, Capability.TRANSCRIPTION))
            assertNotNull(registry.preferred(capability), "no $capability model in ${registry.models()}")
    }

    @Test
    fun `makes a PNG`() {
        val image = fornax.generateImages(
            ImageRequest("a red brick kiln at dusk", model = model(Capability.IMAGE), width = 256, height = 256, steps = 4, seed = 7)
        ).single()

        assertEquals(Media.PNG, image.mimeType)
        assertTrue(image.bytes.copyOfRange(1, 4).contentEquals("PNG".toByteArray()), "not a PNG")
    }

    @Test
    fun `what it says, it hears`() {
        val speech = fornax.speak(SpeechRequest("The kiln is hot today.", model = model(Capability.SPEECH)))
        assertTrue(String(speech.bytes, 0, 4) == "RIFF", "not a WAV")

        val transcript = fornax.transcribe(TranscriptionRequest(speech, model = model(Capability.TRANSCRIPTION), language = "en"))

        assertTrue("kiln" in transcript.text.lowercase() || "hot" in transcript.text.lowercase(), "heard '${transcript.text}'")
        assertTrue(transcript.segments.isNotEmpty(), "no words timed")
        assertTrue(transcript.durationSeconds!! > 0.5, "lasted ${transcript.durationSeconds} s")
    }

    @Test
    fun `ranks the document that answers first`() {
        val rerankers = registry.models(Capability.RERANK)
        val reranker = model(Capability.RERANK)
            ?: (rerankers.firstOrNull { "0.6b" in it.id.lowercase() } ?: rerankers.firstOrNull())?.id
        assumeTrue(reranker != null, "no reranker")

        val ranked = fornax.rerank(RerankRequest(
            "How hot does a brick kiln get?",
            listOf("Cats sleep for most of the day.", "A brick kiln fires clay at around 1000 degrees Celsius.", "Rain fell in Brisbane."),
            model = reranker,
            topN = 2,
        ))

        assertEquals(1, ranked.first().index, "ranked $ranked")
        assertEquals(2, ranked.size)
    }

    @Test
    fun `finds the objects on a table`() {
        val vision = registry.models(Capability.VISION).firstOrNull { it.id.startsWith("qwen3-vl") }
        assumeTrue(vision != null, "no vision model on Qwen3-VL's grid")
        val picture = Media(checkNotNull(javaClass.getResource("/table.jpg")).readBytes(), Media.JPEG)

        val found = fornax.detectObjects(DetectionRequest(picture, vision?.id))

        val labels = found.map { it.label }
        for (expected in listOf("apple", "glasses", "plant")) assertTrue(labels.any { expected in it }, "found $labels")
        val apple = found.first { "apple" in it.label }.box
        assertTrue(apple.left > 0.4 && apple.right < 0.65, "the apple is in the middle, not at $apple")
    }
}

/**
 * On a Fornax4j Server, when `FORNAX_URL` is set (and `FORNAX_API_KEY`, if it has a key), started with the models the
 * tests use:
 *
 * ```
 * fornax server -m flux2-klein -m kokoro -m whisper-base.en -m qwen3-vl-4b   # plus a reranker for its test
 * FORNAX_URL=http://127.0.0.1:54154 mvn -Pintegration-tests verify
 * ```
 */
@EnabledIfEnvironmentVariable(named = "FORNAX_URL", matches = ".+")
class FornaxServerIT : FornaxCapabilitiesContract(
    FornaxConfig.builder().server(URI.create(System.getenv("FORNAX_URL")), System.getenv("FORNAX_API_KEY")).build()
)

/**
 * In-process, on this machine's GPU, when `FORNAX_IN_PROCESS=true`: with the models the tests name, which are
 * downloaded first if they aren't on disk (flux2-klein, kokoro, whisper-base.en and the 0.6B Qwen3 reranker, named by
 * its Hugging Face file since Fornax4j's catalog has none; qwen3-vl-4b is used only if it is on disk). Loads them into the test's JVM, so run it alone on the GPU:
 *
 * ```
 * FORNAX_IN_PROCESS=true mvn -Pintegration-tests verify
 * ```
 */
@EnabledIfEnvironmentVariable(named = "FORNAX_IN_PROCESS", matches = "true")
class FornaxInProcessIT : FornaxCapabilitiesContract(FornaxConfig.local()) {

    override fun model(capability: Capability): String? = when (capability) {
        Capability.IMAGE -> "flux2-klein"
        Capability.SPEECH -> "kokoro"
        Capability.TRANSCRIPTION -> "whisper-base.en"
        Capability.RERANK -> "ggml-org/Qwen3-Reranker-0.6B-Q8_0-GGUF:qwen3-reranker-0.6b-q8_0.gguf"
        else -> null
    }
}
