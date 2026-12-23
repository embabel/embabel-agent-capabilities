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

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.embabel.agent.capabilities.CapabilityUnavailableException
import com.embabel.agent.capabilities.ImageRequest
import com.embabel.agent.capabilities.Media
import com.embabel.agent.capabilities.SpeechRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.fornax4j.api.Fornax
import org.fornax4j.api.FornaxConfig
import org.fornax4j.api.Image
import org.fornax4j.api.ModelFailedException
import org.fornax4j.api.NoDiskSpaceException
import org.fornax4j.api.NoRoomException
import org.slf4j.LoggerFactory
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** In-process: against a fake engine, found on the classpath as Fornax4j's own are. */
class FornaxInProcessTest {

    private val fornax = Fornax.open(FornaxConfig.local())
    private val capabilities = FornaxCapabilities(fornax, null)
    private val log = ListAppender<ILoggingEvent>().apply { start() }
    private val logger = LoggerFactory.getLogger(FornaxCapabilities::class.java) as Logger

    @BeforeEach
    fun listen() {
        FakeEngine.reset()
        logger.addAppender(log)
    }

    @AfterEach
    fun stop() {
        logger.detachAppender(log)
        fornax.close()
        FakeEngine.reset()
    }

    private fun logged() = log.list.map { it.formattedMessage }

    @Test
    fun `says its models run in-process`() {
        assertTrue(capabilities.inProcess)
        assertNull(capabilities.server)
        assertEquals("FornaxCapabilities(in-process)", capabilities.toString())
    }

    @Test
    fun `a model not on disk is downloaded before its first call, saying so with its size, and only once`() {
        FakeEngine.sizes["z-image-turbo"] = 7L shl 30

        capabilities.generateImages(ImageRequest("a kiln", model = "z-image-turbo", width = 8, height = 8))
        capabilities.generateImages(ImageRequest("a kiln", model = "z-image-turbo", width = 8, height = 8))

        assertEquals(listOf("z-image-turbo"), FakeEngine.downloaded)
        assertEquals(listOf("z-image-turbo", "z-image-turbo"), FakeEngine.calls)
        val lines = logged()
        assertEquals(2, lines.size, "$lines")
        assertEquals("Downloading z-image-turbo (7.0 GB) into the Hugging Face cache before its first use", lines[0])
        assertTrue(lines[1].startsWith("Downloaded z-image-turbo (7.0 GB) in "), lines[1])
    }

    @Test
    fun `a model on disk is used as it is, with nothing in the log`() {
        FakeEngine.onDisk += "kokoro"

        val speech = capabilities.speak(SpeechRequest("hello", model = "kokoro"))

        assertEquals(Media.WAV, speech.mimeType)
        assertEquals(emptyList(), FakeEngine.downloaded)
        assertEquals(emptyList(), logged())
    }

    @Test
    fun `a model named by its file's path is opened where it is, not downloaded`() {
        FakeEngine.sizes["/models/flux2-klein.gguf"] = 1L shl 30

        capabilities.generateImages(ImageRequest("a kiln", model = "/models/flux2-klein.gguf", width = 8, height = 8))

        assertEquals(emptyList(), FakeEngine.downloaded)
        assertEquals(listOf("/models/flux2-klein.gguf"), FakeEngine.calls)
    }

    @Test
    fun `a model the config puts on a server is left to the server to download, though the rest run in-process`() {
        StubServer().use { server ->
            server.model("kokoro", "speech")
            server.answers["/v1/audio/speech"] = { StubServer.Answer(200, "audio/wav", StubServer.wav()) }
            val config = FornaxConfig.builder().model("kokoro", server.url).build()
            Fornax.open(config).use { mixed ->
                val capabilities = FornaxCapabilities(mixed, config)

                assertEquals(Media.WAV, capabilities.speak(SpeechRequest("hi", model = "kokoro")).mimeType)
                assertTrue(capabilities.inProcess)
                assertEquals(emptyList(), server.seen.filter { it.path.endsWith("/download") }, "the server's model is the server's to download")
                assertEquals(emptyList(), FakeEngine.downloaded)
            }
        }
    }

    @Test
    fun `a request that names no model gets one on disk`() {
        FakeEngine.onDisk += "flux2-klein"

        assertEquals(2, capabilities.generateImages(ImageRequest("a kiln", width = 8, height = 8, count = 2)).size)
        assertEquals(listOf("flux2-klein"), FakeEngine.calls)
    }

    @Test
    fun `with none on disk, a request that names no model is unavailable, saying to name one`() {
        val e = assertThrows<CapabilityUnavailableException> { capabilities.generateImages(ImageRequest("a kiln")) }

        assertEquals(FornaxCapabilities.NO_MODEL, e.code)
        assertEquals("No image model is downloaded here: name one in the request, and it is downloaded on its first use", e.message)
    }

    @Test
    fun `a download that fails says so, and is tried again on the next call`() {
        FakeEngine.sizes["kokoro"] = 300L shl 20
        FakeEngine.failure = NoDiskSpaceException("no room on disk for kokoro", "kokoro")

        val e = assertThrows<CapabilityUnavailableException> { capabilities.speak(SpeechRequest("hi", model = "kokoro")) }
        assertEquals("insufficient_disk", e.code)
        assertEquals("Downloading kokoro (300 MB) into the Hugging Face cache before its first use", logged().first())
        assertTrue(logged().last().startsWith("Couldn't download kokoro: "), logged().last())

        FakeEngine.failure = null
        capabilities.speak(SpeechRequest("hi", model = "kokoro"))
        assertEquals(listOf("kokoro", "kokoro"), FakeEngine.downloaded)
    }

    @Test
    fun `no memory for a model is unavailable`() {
        FakeEngine.onDisk += "flux2-klein"
        FakeEngine.failure = NoRoomException("flux2-klein doesn't fit", "flux2-klein", 10, 5, emptyList())

        val e = assertThrows<CapabilityUnavailableException> { capabilities.generateImages(ImageRequest("x", model = "flux2-klein")) }

        assertEquals("insufficient_memory", e.code)
        assertEquals("flux2-klein", e.model)
    }

    @Test
    fun `a model that failed part-way is a Fornax error, the same as from a server, and isn't tried again`() {
        FakeEngine.onDisk += "flux2-klein"
        FakeEngine.failure = ModelFailedException(ModelFailedException.FAILED)

        val e = assertThrows<FornaxException> { capabilities.generateImages(ImageRequest("x", model = "flux2-klein")) }

        assertEquals(FornaxException.MODEL_FAILED, e.code)
        assertEquals(0, e.status)
        assertEquals(listOf("flux2-klein"), FakeEngine.calls)
    }

    @Test
    fun `a picture interrupted part-way is cancelled, which stops the engine, and the interrupt is kept`() {
        FakeEngine.onDisk += "flux2-klein"
        val drawing = CompletableFuture<List<Image>>().also { FakeEngine.drawing = it }
        var failure: Throwable? = null
        var interruptKept = false
        val call = Thread {
            try {
                capabilities.generateImages(ImageRequest("x", model = "flux2-klein"))
            } catch (e: Throwable) {
                failure = e
            }
            interruptKept = Thread.currentThread().isInterrupted
        }.apply { start() }
        while (FakeEngine.calls.isEmpty()) Thread.sleep(5)

        call.interrupt()
        call.join(10_000)

        assertIs<CancellationException>(failure)
        assertTrue(interruptKept, "the interrupt was swallowed")
        assertTrue(drawing.isCancelled, "the engine draws on")
    }

    @Test
    fun `a model no engine here runs is a Fornax error naming it`() {
        val e = assertThrows<FornaxException> { capabilities.speak(SpeechRequest("hi", model = "nobody")) }

        assertEquals(FornaxException.MODEL_NOT_FOUND, e.code)
    }

    @Test
    fun `a capability no engine here has says which module to add`() {
        val e = assertThrows<FornaxException> { capabilities.transcribe(com.embabel.agent.capabilities.TranscriptionRequest(Media.wav(StubServer.wav()), model = "whisper-base.en")) }

        assertTrue("org.fornax4j:fornax-whisper" in e.message!!, e.message)
    }

    @Test
    fun `an embedding service opens its model on the first embed, downloading it first, once`() {
        FakeEngine.sizes["bge-m3"] = 1L shl 30

        val embeddings = capabilities.embeddingService("bge-m3")
        assertEquals(emptyList(), FakeEngine.opened, "opened before any embed")
        assertEquals("bge-m3", embeddings.name)

        assertEquals(listOf(5f, 0f, 0f, 0f), embeddings.embed("hello").toList())
        assertEquals(2, embeddings.embed(listOf("a", "b")).size)
        assertEquals(4, embeddings.dimensions)

        assertEquals(listOf("bge-m3"), FakeEngine.opened)
        assertEquals(listOf("bge-m3"), FakeEngine.downloaded)
        assertEquals(listOf("bge-m3", "bge-m3"), FakeEngine.calls)
        assertEquals("Downloading bge-m3 (1.0 GB) into the Hugging Face cache before its first use", logged().first())
    }

    @Test
    fun `an embedding service for a model there isn't fails on its embed, as this library's error, not before`() {
        val embeddings = capabilities.embeddingService("no-such-model", dimensions = 8)
        assertEquals(8, embeddings.dimensions)

        val e = assertThrows<FornaxException> { embeddings.embed("hello") }
        assertEquals(FornaxException.MODEL_NOT_FOUND, e.code)
        assertEquals(emptyList(), FakeEngine.calls)
    }

    @Test
    fun `an embedding model that failed to open is opened again on the next embed`() {
        val embeddings = capabilities.embeddingService("bge-m3")
        assertThrows<FornaxException> { embeddings.embed("hello") }

        FakeEngine.onDisk += "bge-m3"
        assertEquals(listOf(5f, 0f, 0f, 0f), embeddings.embed("hello").toList())
    }
}
