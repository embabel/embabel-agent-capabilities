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

import com.embabel.agent.capabilities.Availability
import com.embabel.agent.capabilities.Box
import com.embabel.agent.capabilities.Capability
import com.embabel.agent.capabilities.CapabilityUnavailableException
import com.embabel.agent.capabilities.DetectedObject
import com.embabel.agent.capabilities.DetectionRequest
import com.embabel.agent.capabilities.ImageRequest
import com.embabel.agent.capabilities.Media
import com.embabel.agent.capabilities.RerankRequest
import com.embabel.agent.capabilities.SpeechRequest
import com.embabel.agent.capabilities.TranscriptionRequest
import com.embabel.agent.capabilities.fornax.StubServer.Companion.JSON
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.fornax4j.api.Fornax
import org.fornax4j.api.FornaxConfig
import java.io.ByteArrayInputStream
import java.net.ServerSocket
import java.net.URI
import java.time.Duration
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** On a Fornax4j Server: against a stub that answers as one does, through `fornax-api`'s own server client. */
class FornaxCapabilitiesTest {

    private val server = StubServer()
    private val opened = mutableListOf<Fornax>()

    @AfterEach
    fun stop() {
        opened.forEach(Fornax::close)
        server.close()
    }

    private fun fornax(key: String? = null, url: URI = server.url): FornaxCapabilities {
        val fornax = Fornax.open(FornaxConfig.builder().server(url, key).build()).also(opened::add)
        return FornaxCapabilities(fornax, url)
    }

    private fun body(seen: StubServer.Seen) = JSON.readTree(seen.body)

    @Test
    fun `lists models with their capabilities and state`() {
        server.model("flux2-klein", "image", "image_edit", kind = "image")
        server.model("kokoro", "speech", state = "not_loaded")
        server.model("whisper-base.en", "transcription", "word_times", "language", state = "loading")
        server.model("pulling", "image", state = "downloading")

        val models = fornax(key = "secret").models()

        assertEquals(listOf("flux2-klein", "kokoro", "whisper-base.en", "pulling"), models.map { it.id })
        assertEquals(setOf(Capability.IMAGE, Capability.IMAGE_EDIT), models[0].capabilities)
        assertEquals(setOf(Capability.TRANSCRIPTION, Capability("word_times"), Capability("language")), models[2].capabilities)
        assertEquals(
            listOf(Availability.LOADED, Availability.NOT_LOADED, Availability.LOADING, Availability.NOT_LOADED),
            models.map { it.availability },
            "one being downloaded is cold",
        )
        assertEquals("image", models[0].kind)
        assertNull(models[1].kind)
        assertEquals("fornax", models[0].provider)
        assertEquals("Bearer secret", server.seen.single().headers["authorization"])
        assertEquals("GET /v1/models", "${server.seen[0].method} ${server.seen[0].path}")
    }

    @Test
    fun `says where its models run`() {
        val fornax = fornax()

        assertFalse(fornax.inProcess)
        assertEquals(server.url, fornax.server)
        assertEquals("FornaxCapabilities(${server.url})", fornax.toString())
    }

    @Test
    fun `generates images as PNGs, with the size, count, steps, guidance and seed asked for`() {
        val png = StubServer.png()
        server.model("flux2-klein", "image")
        server.json("/v1/images/generations") { """{"data": [{"b64_json": "${Base64.getEncoder().encodeToString(png)}"}]}""" }

        val images = fornax().generateImages(ImageRequest("a kiln", model = "flux2-klein", width = 512, height = 768, steps = 4, cfgScale = 1.5, seed = 7))

        assertEquals(listOf(Media.png(png)), images)
        val sent = body(server.to("/v1/images/generations").single())
        assertEquals("a kiln", sent["prompt"].asString())
        assertEquals("flux2-klein", sent["model"].asString())
        assertEquals("512x768", sent["size"].asString())
        assertEquals(1, sent["n"].asInt())
        assertEquals(4, sent["steps"].asInt())
        assertEquals(1.5, sent["cfg_scale"].asDouble())
        assertEquals(7, sent["seed"].asLong())
        assertNull(server.seen.first().headers["authorization"], "no key, no header")
        assertTrue(server.seen.none { it.path.endsWith("/download") }, "a server's models are the server's to download")
    }

    @Test
    fun `a request that names no model gets the readiest that can do it`() {
        server.model("cold-image", "image", state = "not_loaded")
        server.model("kokoro", "speech")
        server.model("warm-image", "image")
        server.json("/v1/images/generations") { """{"data": [{"b64_json": "${Base64.getEncoder().encodeToString(StubServer.png())}"}]}""" }

        fornax().generateImages(ImageRequest("a kiln"))

        assertEquals("warm-image", body(server.to("/v1/images/generations").single())["model"].asString())
    }

    @Test
    fun `a request that names no model, where none can do it, is unavailable`() {
        server.model("kokoro", "speech")

        val e = assertThrows<CapabilityUnavailableException> { fornax().generateImages(ImageRequest("a kiln")) }

        assertEquals(FornaxCapabilities.NO_MODEL, e.code)
        assertTrue("has no image model" in e.message!!, e.message)
    }

    @Test
    fun `speaks text as a WAV`() {
        server.model("kokoro", "speech")
        server.answers["/v1/audio/speech"] = { StubServer.Answer(200, "audio/wav", StubServer.wav(frames = 2400, rate = 24000f)) }

        val speech = fornax().speak(SpeechRequest("hello", model = "kokoro", voice = "af_heart", speed = 1.5f))

        assertEquals(Media.WAV, speech.mimeType)
        assertEquals("RIFF", String(speech.bytes, 0, 4))
        assertEquals(0.1, WavSamples.read(speech.bytes).seconds, 1e-6)
        val sent = body(server.to("/v1/audio/speech").single())
        assertEquals("hello", sent["input"].asString())
        assertEquals("kokoro", sent["model"].asString())
        assertEquals("af_heart", sent["voice"].asString())
        assertEquals(1.5, sent["speed"].asDouble())
    }

    @Test
    fun `speech at the model's own pace leaves the speed out`() {
        server.model("kokoro", "speech")
        server.answers["/v1/audio/speech"] = { StubServer.Answer(200, "audio/wav", StubServer.wav()) }

        fornax().speak(SpeechRequest("hello"))

        val sent = body(server.to("/v1/audio/speech").single())
        assertNull(sent["speed"])
        assertNull(sent["voice"])
        assertEquals("kokoro", sent["model"].asString(), "the readiest speech model")
    }

    @Test
    fun `transcribes a WAV, with its language for a model told one, and its words as segments`() {
        server.model("whisper-base.en", "transcription", "word_times", "language")
        server.json("/v1/audio/transcriptions") {
            """{"text": " hello there", "language": "english", "duration": 1.0,
                "words": [{"word": "hello", "start": 0.0, "end": 0.4}, {"word": "there", "start": 0.5, "end": 0.9}]}"""
        }

        val transcript = fornax().transcribe(
            TranscriptionRequest(Media.wav(StubServer.wav(frames = 16000, rate = 16000f, channels = 2)), model = "whisper-base.en", language = "en", prompt = "Kiln")
        )

        assertEquals("hello there", transcript.text)
        assertEquals("en", transcript.language)
        assertEquals(1.0, transcript.durationSeconds)
        assertEquals(listOf("hello", "there"), transcript.segments.map { it.text })
        assertEquals(0.5, transcript.segments[1].start)
        val sent = server.to("/v1/audio/transcriptions").single()
        assertTrue(sent.headers["content-type"]!!.startsWith("multipart/form-data; boundary="))
        assertTrue("name=\"model\"\r\n\r\nwhisper-base.en\r\n" in sent.text, sent.text.take(400))
        assertTrue("name=\"language\"\r\n\r\nen\r\n" in sent.text)
        assertTrue("name=\"prompt\"" !in sent.text, "Fornax4j's transcriber takes no prompt")
        assertTrue("Content-Type: audio/wav" in sent.text)
    }

    @Test
    fun `a model that detects the language itself isn't told one`() {
        server.model("qwen3-asr", "transcription")
        server.json("/v1/audio/transcriptions") { """{"text": "hello"}""" }

        val transcript = fornax().transcribe(TranscriptionRequest(Media.wav(StubServer.wav()), language = "en"))

        assertEquals("hello", transcript.text)
        assertEquals(emptyList(), transcript.segments)
        assertTrue("name=\"language\"" !in server.to("/v1/audio/transcriptions").single().text)
    }

    @Test
    fun `transcribes only WAV audio`() {
        assertThrows<IllegalArgumentException> { fornax().transcribe(TranscriptionRequest(Media.png(StubServer.png()))) }
        assertThrows<IllegalArgumentException> { fornax().transcribe(TranscriptionRequest(Media.wav("not a wav".toByteArray()))) }
        assertTrue(server.to("/v1/audio/transcriptions").isEmpty())
    }

    @Test
    fun `reranks documents, best first, keeping the best topN`() {
        server.model("qwen3-reranker-0.6b", "rerank")
        server.json("/v1/rerank") {
            """{"results": [{"index": 2, "relevance_score": 0.75}, {"index": 0, "relevance_score": 0.125}, {"index": 1, "relevance_score": 0.5}]}"""
        }

        val ranked = fornax().rerank(RerankRequest("hot kilns", listOf("a kiln", "a cat", "a hot kiln"), model = "qwen3-reranker-0.6b", topN = 2))

        assertEquals(listOf(2 to "a hot kiln", 1 to "a cat"), ranked.map { it.index to it.document })
        assertEquals(listOf(0.75, 0.5), ranked.map { it.score })
        val sent = body(server.to("/v1/rerank").single())
        assertEquals("hot kilns", sent["query"].asString())
        assertEquals(listOf("a kiln", "a cat", "a hot kiln"), sent["documents"].values().map { it.asString() })
        assertNull(sent["top_n"], "every document is scored; the best are kept here")
    }

    @Test
    fun `reranking without topN keeps every document`() {
        server.model("reranker", "rerank")
        server.json("/v1/rerank") { """{"results": [{"index": 0, "relevance_score": 0.1}, {"index": 1, "relevance_score": 0.8}]}""" }

        assertEquals(listOf(1, 0), fornax().rerank(RerankRequest("q", listOf("a", "b"))).map { it.index })
    }

    @Test
    fun `finds objects by asking a vision model for labelled boxes, the picture as a PNG`() {
        server.model("qwen3-vl-4b", "chat", "vision")
        server.chats("""[{"bbox_2d": [155, 297, 367, 562], "label": "cup"}]""")
        val jpeg = java.io.ByteArrayOutputStream().also { ImageIO.write(java.awt.image.BufferedImage(6, 3, java.awt.image.BufferedImage.TYPE_INT_RGB), "jpg", it) }.toByteArray()

        val found = fornax().detectObjects(DetectionRequest(Media(jpeg, Media.JPEG), "qwen3-vl-4b", listOf("cup", "plant")))

        assertEquals(listOf(DetectedObject("cup", Box(0.155, 0.297, 0.367, 0.562))), found)
        val sent = body(server.to("/v1/chat/completions").single())
        assertEquals("qwen3-vl-4b", sent["model"].asString())
        assertEquals(0.0, sent["temperature"].asDouble())
        assertEquals(VisionGrounding.MAX_TOKENS, sent["max_tokens"].asInt())
        val parts = sent["messages"][0]["content"]
        val url = parts[0]["image_url"]["url"].asString()
        assertTrue(url.startsWith("data:image/png;base64,"), url.take(40))
        val picture = ImageIO.read(ByteArrayInputStream(Base64.getDecoder().decode(url.substringAfter(','))))
        assertEquals(6 to 3, picture.width to picture.height)
        assertTrue("cup, plant" in parts[1]["text"].asString(), parts[1]["text"].asString())
    }

    @Test
    fun `a request that names no vision model gets the readiest one that chats and sees`() {
        server.model("qwen3-4b", "chat")
        server.model("qwen3-vl-4b", "chat", "vision")
        server.chats("[]")

        fornax().detectObjects(DetectionRequest(Media.png(StubServer.png())))

        assertEquals("qwen3-vl-4b", body(server.to("/v1/chat/completions").single())["model"].asString())
    }

    @Test
    fun `for a kind of thing, the model first says what it sees, and only those are found`() {
        server.model("qwen3-vl-4b", "chat", "vision")
        server.chats(
            """["milk", "carrot"]""",
            """[{"bbox_2d": [100, 200, 300, 400], "label": "milk"}, {"bbox_2d": [500, 500, 600, 550], "label": "carrots"},
                {"bbox_2d": [700, 100, 800, 300], "label": "egg"}]""",
        )

        val found = fornax().detectObjects(DetectionRequest(Media.png(StubServer.png()), "qwen3-vl-4b", kind = "foods"))

        assertEquals(listOf("milk", "carrot"), found.map { it.label }, "named as first seen; the egg it wasn't asked for left out")
        val asked = server.to("/v1/chat/completions").map(::body)
        assertEquals(2, asked.size)
        assertTrue("List the foods you can see" in asked[0]["messages"][0]["content"][1]["text"].asString())
        assertTrue("milk, carrot." in asked[1]["messages"][0]["content"][1]["text"].asString())
        assertEquals(VisionGrounding.NAMES_MAX_TOKENS, asked[0]["max_tokens"].asInt())
        assertEquals(VisionGrounding.MAX_TOKENS, asked[1]["max_tokens"].asInt())
    }

    @Test
    fun `when the model sees nothing of the kind, it isn't asked for boxes`() {
        server.model("qwen3-vl-4b", "chat", "vision")
        server.chats("[]")

        assertEquals(emptyList(), fornax().detectObjects(DetectionRequest(Media.png(StubServer.png()), kind = "foods")))
        assertEquals(1, server.to("/v1/chat/completions").size)
    }

    @Test
    fun `a photo stored on its side is sent the way up it is shown, so the boxes are on that`() {
        server.model("qwen3-vl-4b", "chat", "vision")
        server.chats("[]")
        val turned = Media(checkNotNull(javaClass.getResource("/table-turned.jpg")).readBytes(), Media.JPEG)

        fornax().detectObjects(DetectionRequest(turned, lookFor = listOf("apple")))

        val url = body(server.to("/v1/chat/completions").single())["messages"][0]["content"][0]["image_url"]["url"].asString()
        val sent = ImageIO.read(ByteArrayInputStream(Base64.getDecoder().decode(url.substringAfter(','))))
        val stored = ImageIO.read(ByteArrayInputStream(turned.bytes))
        assertEquals(stored.height to stored.width, sent.width to sent.height, "turned a quarter, as its EXIF says")
    }

    @Test
    fun `a picture that can't be read is refused before the model is asked`() {
        server.model("qwen3-vl-4b", "chat", "vision")

        val jpeg = assertThrows<IllegalArgumentException> { fornax().detectObjects(DetectionRequest(Media(byteArrayOf(1, 2), Media.JPEG), "qwen3-vl-4b")) }
        val png = assertThrows<IllegalArgumentException> { fornax().detectObjects(DetectionRequest(Media.png(byteArrayOf(1, 2)), "qwen3-vl-4b")) }

        assertEquals("Can't read the picture as image/jpeg", jpeg.message)
        assertEquals("Can't read the picture as image/png", png.message)
        assertTrue(server.to("/v1/chat/completions").isEmpty())
    }

    @Test
    fun `a model that isn't loaded is unavailable, with its id`() {
        server.model("kokoro", "speech", state = "not_loaded")
        server.error("/v1/audio/speech", 409, "model_not_loaded", "kokoro isn't loaded", extra = mapOf("id" to "kokoro", "size_bytes" to 300000000))

        val e = assertThrows<CapabilityUnavailableException> { fornax().speak(SpeechRequest("hi", model = "kokoro")) }

        assertEquals("model_not_loaded", e.code)
        assertEquals("kokoro", e.model)
        assertEquals("kokoro isn't loaded", e.message)
    }

    @Test
    fun `no memory to load a model is unavailable`() {
        server.model("flux2-klein", "image")
        server.error("/v1/images/generations", 409, "insufficient_memory", "no room", extra = mapOf("id" to "flux2-klein"))

        val e = assertThrows<CapabilityUnavailableException> { fornax().generateImages(ImageRequest("x")) }

        assertEquals("insufficient_memory", e.code)
        assertEquals("flux2-klein", e.model)
    }

    @Test
    fun `a model that failed part-way is a Fornax error, and isn't tried again`() {
        server.model("flux2-klein", "image")
        server.error("/v1/images/generations", 503, "model_failed", "a computation in the model failed part-way")

        val e = assertThrows<FornaxException> { fornax().generateImages(ImageRequest("x")) }

        assertEquals(FornaxException.MODEL_FAILED, e.code)
        assertEquals(1, server.to("/v1/images/generations").size)
        assertEquals("org.fornax4j.api.ModelFailedException", e.cause!!.javaClass.name)
    }

    @Test
    fun `a model the server hasn't is a Fornax error naming the model`() {
        val e = assertThrows<FornaxException> { fornax().speak(SpeechRequest("hi", model = "nobody")) }

        assertEquals(FornaxException.MODEL_NOT_FOUND, e.code)
        assertEquals("model", e.param)
    }

    @Test
    fun `a model that can't do what it's asked is refused before any request`() {
        server.model("kokoro", "speech")

        val e = assertThrows<FornaxException> { fornax().rerank(RerankRequest("q", listOf("a"), model = "kokoro")) }

        assertEquals(FornaxException.MODEL_REFUSED, e.code)
        assertTrue(server.to("/v1/rerank").isEmpty())
    }

    @Test
    fun `other server errors keep its status and code`() {
        server.model("flux2-klein", "image")
        server.error("/v1/images/generations", 500, "internal_error", "it broke")

        val e = assertThrows<FornaxException> { fornax().generateImages(ImageRequest("x")) }

        assertEquals(500, e.status)
        assertEquals("internal_error", e.code)
        assertEquals("it broke", e.message)
    }

    @Test
    fun `a refused key is a Fornax error with the server's status`() {
        server.error("/v1/models", 401, null, "no")

        val e = assertThrows<FornaxException> { fornax(key = "wrong").models() }

        assertEquals(401, e.status)
        assertEquals(FornaxException.SERVER_REFUSED, e.code)
    }

    @Test
    fun `a server that can't be reached is a Fornax error naming it`() {
        val nobody = ServerSocket(0).use { URI.create("http://127.0.0.1:${it.localPort}") }

        val e = assertThrows<FornaxException> { fornax(url = nobody).models() }

        assertEquals(FornaxException.SERVER_UNREACHABLE, e.code)
        assertEquals(0, e.status)
    }

    @Test
    fun `a server that doesn't answer within the config's timeout is a Fornax error naming the bound`() {
        server.answers["/v1/models"] = { Thread.sleep(2_000); StubServer.Answer(200, "application/json", """{"data": []}""".toByteArray()) }
        val config = FornaxConfig.builder().server(server.url).requestTimeout(Duration.ofMillis(250)).build()
        val fornax = Fornax.open(config).also(opened::add)

        val e = assertThrows<FornaxException> { FornaxCapabilities(fornax, config).models() }

        assertEquals(FornaxException.SERVER_UNREACHABLE, e.code)
        assertEquals(0, e.status)
        assertTrue("250 ms" in e.message!!, e.message)
    }

    @Test
    fun `a reply that stalls past the config's read timeout is a Fornax error naming the bound`() {
        server.model("qwen3-vl-4b", "chat", "vision")
        server.answers["/v1/chat/completions"] = {
            StubServer.Answer(200, "text/event-stream", "data: ".toByteArray(), stallMillis = 3_000)
        }
        val config = FornaxConfig.builder().server(server.url).readTimeout(Duration.ofMillis(250)).build()
        val fornax = Fornax.open(config).also(opened::add)
        val png = Media(StubServer.png(), Media.PNG)

        val e = assertThrows<FornaxException> {
            FornaxCapabilities(fornax, config).detectObjects(DetectionRequest(png, "qwen3-vl-4b", listOf("cup")))
        }

        assertEquals(FornaxException.SERVER_UNREACHABLE, e.code)
        assertEquals(0, e.status)
        assertTrue("250 ms" in e.message!!, e.message)
    }
}
