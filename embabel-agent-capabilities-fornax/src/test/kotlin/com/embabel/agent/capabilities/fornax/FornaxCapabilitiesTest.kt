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
import com.embabel.agent.capabilities.Capability
import com.embabel.agent.capabilities.Box
import com.embabel.agent.capabilities.CapabilityUnavailableException
import com.embabel.agent.capabilities.DetectedObject
import com.embabel.agent.capabilities.DetectionRequest
import com.embabel.agent.capabilities.ImageRequest
import com.embabel.agent.capabilities.Media
import com.embabel.agent.capabilities.RankedDocument
import com.embabel.agent.capabilities.RerankRequest
import com.embabel.agent.capabilities.SpeechRequest
import com.embabel.agent.capabilities.Transcript
import com.embabel.agent.capabilities.TranscriptionRequest
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.net.URI
import java.util.Base64
import java.util.function.Supplier
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Against a stub that answers as fornax-server's routes do. */
class FornaxCapabilitiesTest {

    private data class Seen(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray)

    private val json = jacksonObjectMapper()
    private val seen = mutableListOf<Seen>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    @AfterEach
    fun stop() = server.stop(0)

    /** Answers every request with [status], [type] and [body]. */
    private fun answering(status: Int, type: String, body: ByteArray, key: String? = null): FornaxCapabilities =
        answering(status, type, key) { body }

    /** Answers each request with [status], [type] and the next [body]. */
    private fun answering(status: Int, type: String, key: String? = null, body: () -> ByteArray): FornaxCapabilities {
        server.createContext("/") { ex ->
            seen += Seen(
                ex.requestMethod, ex.requestURI.path,
                ex.requestHeaders.mapValues { it.value.first() }.mapKeys { it.key.lowercase() },
                ex.requestBody.readAllBytes(),
            )
            val answer = body()
            ex.responseHeaders.add("Content-Type", type)
            ex.sendResponseHeaders(status, answer.size.toLong())
            ex.responseBody.use { it.write(answer) }
        }
        server.start()
        return FornaxCapabilities(URI.create("http://127.0.0.1:${server.address.port}/"), key)
    }

    private fun answeringJson(status: Int, body: String, key: String? = null) =
        answering(status, "application/json", body.toByteArray(), key)

    /** Answers each chat completion with the next of [contents], as a model's message. */
    private fun answeringChats(vararg contents: String): FornaxCapabilities {
        val next = contents.iterator()
        return answering(200, "application/json") {
            json.writeValueAsBytes(mapOf("choices" to listOf(mapOf("message" to mapOf("role" to "assistant", "content" to next.next())))))
        }
    }

    private fun prompt(request: Seen) = json.readTree(request.body)["messages"][0]["content"][1]["text"].asString()

    @Test
    fun `lists models with their capabilities and state`() {
        val fornax = answeringJson(200, """
            {"object": "list", "data": [
              {"id": "flux2-klein", "kind": "image", "state": {"status": "loaded"}, "capabilities": ["image", "image_edit"]},
              {"id": "kokoro", "kind": "speech", "state": {"status": "not_loaded"}, "capabilities": ["speech"]},
              {"id": "whisper", "state": {"status": "loading", "progress": 0.5}, "capabilities": ["transcription", "Odd"]},
              {"kind": "no id, so left out"}
            ]}
        """, key = "secret")

        val models = fornax.models()

        assertEquals(listOf("flux2-klein", "kokoro", "whisper"), models.map { it.id })
        assertEquals(setOf(Capability.IMAGE, Capability.IMAGE_EDIT), models[0].capabilities)
        assertEquals(listOf(Availability.LOADED, Availability.NOT_LOADED, Availability.LOADING), models.map { it.availability })
        assertEquals(setOf(Capability.TRANSCRIPTION, Capability("odd")), models[2].capabilities)
        assertEquals("image", models[0].kind)
        assertNull(models[2].kind)
        assertEquals("fornax", models[0].provider)
        assertEquals("Bearer secret", seen.single().headers["authorization"])
        assertEquals("GET /v1/models", "${seen[0].method} ${seen[0].path}")
    }

    @Test
    fun `a model whose state is missing or unknown has unknown availability`() {
        val fornax = answeringJson(200, """
            {"data": [{"id": "a", "capabilities": ["image"]}, {"id": "b", "state": {"status": "failed"}, "capabilities": ["image"]}]}
        """)

        assertEquals(listOf(Availability.UNKNOWN, Availability.UNKNOWN), fornax.models().map { it.availability })
    }

    @Test
    fun `generates images from base64 PNGs`() {
        val png = byteArrayOf(-119, 80, 78, 71)
        val fornax = answeringJson(200, """{"data": [{"b64_json": "${Base64.getEncoder().encodeToString(png)}"}], "output_format": "png"}""")

        val images = fornax.generateImages(ImageRequest("a kiln", model = "flux2-klein", width = 512, height = 768, count = 1, seed = 7))

        assertEquals(listOf(Media.png(png)), images)
        val sent = json.readTree(seen.single().body)
        assertEquals("/v1/images/generations", seen.single().path)
        assertEquals("a kiln", sent["prompt"].asString())
        assertEquals("flux2-klein", sent["model"].asString())
        assertEquals("512x768", sent["size"].asString())
        assertEquals(1, sent["n"].asInt())
        assertEquals(7, sent["seed"].asLong())
        assertEquals("b64_json", sent["response_format"].asString())
        assertNull(sent["steps"], "left out, so the model's own")
        assertNull(seen.single().headers["authorization"], "no key, no header")
    }

    @Test
    fun `sends steps and guidance when given`() {
        val fornax = answeringJson(200, """{"data": []}""")

        fornax.generateImages(ImageRequest("a kiln", steps = 4, cfgScale = 1.5))

        val sent = json.readTree(seen.single().body)
        assertEquals(4, sent["steps"].asInt())
        assertEquals(1.5, sent["cfg_scale"].asDouble())
        assertNull(sent["model"], "left out, so the server's default image model")
    }

    @Test
    fun `speaks text as a WAV`() {
        val wav = "RIFF....WAVE".toByteArray()
        val fornax = answering(200, "audio/wav", wav)

        val speech = fornax.speak(SpeechRequest("hello", voice = "af_heart", speed = 1.5f))

        assertEquals(Media.wav(wav), speech)
        val sent = json.readTree(seen.single().body)
        assertEquals("/v1/audio/speech", seen.single().path)
        assertEquals("hello", sent["input"].asString())
        assertEquals("af_heart", sent["voice"].asString())
        assertEquals(1.5, sent["speed"].asDouble())
        assertEquals("wav", sent["response_format"].asString())
        assertNull(sent["model"], "left out, so the server's default speech model")
    }

    @Test
    fun `transcribes a WAV sent as multipart`() {
        val fornax = answeringJson(200, """
            {"task": "transcribe", "language": "english", "duration": 2.5, "text": "hello there",
             "segments": [{"id": 0, "start": 0.0, "end": 2.5, "text": " hello there"}], "words": []}
        """)

        val transcript = fornax.transcribe(TranscriptionRequest(Media.wav("RIFF-audio".toByteArray()), model = "whisper", language = "en", prompt = "Kiln"))

        assertEquals("hello there", transcript.text)
        assertEquals("english", transcript.language)
        assertEquals(2.5, transcript.durationSeconds)
        assertEquals(" hello there", transcript.segments.single().text)
        val sent = String(seen.single().body)
        assertTrue(seen.single().headers["content-type"]!!.startsWith("multipart/form-data; boundary="))
        assertTrue("filename=\"audio.wav\"\r\nContent-Type: audio/wav\r\n\r\nRIFF-audio\r\n" in sent)
        assertTrue("name=\"response_format\"\r\n\r\nverbose_json\r\n" in sent)
        assertTrue("name=\"model\"\r\n\r\nwhisper\r\n" in sent)
        assertTrue("name=\"language\"\r\n\r\nen\r\n" in sent)
        assertTrue("name=\"prompt\"\r\n\r\nKiln\r\n" in sent)
    }

    @Test
    fun `a transcript the provider says little about has no language, duration or segments`() {
        val fornax = answeringJson(200, """{"text": "hello"}""")

        val transcript = fornax.transcribe(TranscriptionRequest(Media.wav("RIFF".toByteArray())))

        assertEquals(Transcript("hello"), transcript)
        val sent = String(seen.single().body)
        assertTrue("name=\"model\"" !in sent, "left out, so the server's default transcription model")
    }

    @Test
    fun `an address without a trailing slash, or with a path, still reaches the routes under it`() {
        answeringJson(200, """{"data": []}""")

        FornaxCapabilities(URI.create("http://127.0.0.1:${server.address.port}")).models()
        FornaxCapabilities(URI.create("http://127.0.0.1:${server.address.port}/proxy")).models()

        assertEquals(listOf("/v1/models", "/proxy/v1/models"), seen.map { it.path })
    }

    @Test
    fun `transcribes only WAV audio`() {
        val fornax = FornaxCapabilities(FornaxCapabilities.DEFAULT_URL)

        assertThrows<IllegalArgumentException> { fornax.transcribe(TranscriptionRequest(Media.png(byteArrayOf(1)))) }
    }

    @Test
    fun `reranks documents, best first, with their text`() {
        val fornax = answeringJson(200, """
            {"model": "qwen3-reranker-0.6b", "results": [{"index": 2, "relevance_score": 0.93}, {"index": 0, "relevance_score": 0.12}],
             "usage": {"prompt_tokens": 40, "total_tokens": 40}}
        """)

        val ranked = fornax.rerank(RerankRequest("hot kilns", listOf("a kiln", "a cat", "a hot kiln"), model = "qwen3-reranker-0.6b", topN = 2))

        assertEquals(listOf(RankedDocument(2, "a hot kiln", 0.93), RankedDocument(0, "a kiln", 0.12)), ranked)
        val sent = json.readTree(seen.single().body)
        assertEquals("POST /v1/rerank", "${seen[0].method} ${seen[0].path}")
        assertEquals("hot kilns", sent["query"].asString())
        assertEquals(listOf("a kiln", "a cat", "a hot kiln"), sent["documents"].values().map { it.asString() })
        assertEquals("qwen3-reranker-0.6b", sent["model"].asString())
        assertEquals(2, sent["top_n"].asInt())
    }

    @Test
    fun `reranking leaves out the model and top_n when not given, and sorts what comes back`() {
        val fornax = answeringJson(200, """{"results": [{"index": 0, "relevance_score": 0.1}, {"index": 1, "relevance_score": 0.8}]}""")

        val ranked = fornax.rerank(RerankRequest("q", listOf("a", "b")))

        assertEquals(listOf(1, 0), ranked.map { it.index })
        val sent = json.readTree(seen.single().body)
        assertNull(sent["model"])
        assertNull(sent["top_n"])
    }

    @Test
    fun `a ranking that names a document it wasn't sent is an error`() {
        val fornax = answeringJson(200, """{"results": [{"index": 5, "relevance_score": 0.5}]}""")

        assertThrows<IllegalStateException> { fornax.rerank(RerankRequest("q", listOf("a"))) }
    }

    @Test
    fun `a model that isn't a reranker is the server's 400`() {
        val fornax = answeringJson(400, """{"error": {"message": "kokoro is not a reranker", "type": "invalid_request_error", "param": "model", "code": null}}""")

        val e = assertThrows<FornaxException> { fornax.rerank(RerankRequest("q", listOf("a"), model = "kokoro")) }
        assertEquals(400, e.status)
        assertEquals("model", e.param)
    }

    @Test
    fun `finds objects by asking a vision model for labelled boxes on chat completions`() {
        val fornax = answeringJson(200, """
            {"choices": [{"message": {"role": "assistant", "content": "[{\"bbox_2d\": [155, 297, 367, 562], \"label\": \"cup\"}]"}}]}
        """)

        val found = fornax.detectObjects(DetectionRequest(Media(byteArrayOf(1, 2), Media.JPEG), "qwen3-vl-4b", listOf("cup", "plant")))

        assertEquals(listOf(DetectedObject("cup", Box(0.155, 0.297, 0.367, 0.562))), found)
        assertEquals("/v1/chat/completions", seen.single().path)
        val sent = json.readTree(seen.single().body)
        assertEquals("qwen3-vl-4b", sent["model"].asString())
        assertEquals(0, sent["temperature"].asInt())
        val parts = sent["messages"][0]["content"]
        assertEquals("data:image/jpeg;base64,AQI=", parts[0]["image_url"]["url"].asString())
        assertTrue("cup, plant" in parts[1]["text"].asString(), parts[1]["text"].asString())
    }

    @Test
    fun `for a kind of thing, the model first says what it sees, and only those are found`() {
        val fornax = answeringChats(
            """["milk", "carrot"]""",
            """[{"bbox_2d": [100, 200, 300, 400], "label": "milk"}, {"bbox_2d": [500, 500, 600, 550], "label": "carrots"},
                {"bbox_2d": [700, 100, 800, 300], "label": "egg"}]""",
        )

        val found = fornax.detectObjects(DetectionRequest(Media(byteArrayOf(1, 2), Media.JPEG), "qwen3-vl-4b", kind = "foods"))

        assertEquals(listOf("milk", "carrot"), found.map { it.label }, "named as first seen; the egg it wasn't asked for left out")
        assertEquals(2, seen.size)
        val asked = prompt(seen[0])
        assertTrue("List the foods you can see" in asked, asked)
        val located = prompt(seen[1])
        assertTrue("milk, carrot." in located, located)
        for (request in seen) {
            val sent = json.readTree(request.body)
            assertEquals("qwen3-vl-4b", sent["model"].asString())
            assertEquals("data:image/jpeg;base64,AQI=", sent["messages"][0]["content"][0]["image_url"]["url"].asString())
        }
        assertEquals(VisionGrounding.NAMES_MAX_TOKENS, json.readTree(seen[0].body)["max_tokens"].asInt())
        assertEquals(VisionGrounding.MAX_TOKENS, json.readTree(seen[1].body)["max_tokens"].asInt())
    }

    @Test
    fun `a box named two ways for the same thing is kept once for a kind`() {
        val fornax = answeringChats(
            """["carrot"]""",
            """[{"bbox_2d": [100, 200, 300, 400], "label": "carrot"}, {"bbox_2d": [100, 200, 300, 400], "label": "carrots"}]""",
        )

        val found = fornax.detectObjects(DetectionRequest(Media.png(byteArrayOf(1)), kind = "foods"))

        assertEquals(listOf("carrot"), found.map { it.label })
    }

    @Test
    fun `a photo stored on its side is sent the way up it is shown, so the boxes are on that`() {
        val fornax = answeringChats("[]")
        val turned = Media(checkNotNull(javaClass.getResource("/table-turned.jpg")).readBytes(), Media.JPEG)

        fornax.detectObjects(DetectionRequest(turned, lookFor = listOf("apple")))

        val url = json.readTree(seen.single().body)["messages"][0]["content"][0]["image_url"]["url"].asString()
        assertTrue(url.startsWith("data:image/jpeg;base64,"), url.take(40))
        val sent = ImageIO.read(ByteArrayInputStream(Base64.getDecoder().decode(url.substringAfter(','))))
        val stored = ImageIO.read(ByteArrayInputStream(turned.bytes))
        assertEquals(stored.height to stored.width, sent.width to sent.height, "turned a quarter, as its EXIF says")
    }

    @Test
    fun `when the model sees nothing of the kind, it isn't asked for boxes`() {
        val fornax = answeringChats("[]")

        assertEquals(emptyList(), fornax.detectObjects(DetectionRequest(Media.png(byteArrayOf(1)), kind = "foods")))
        assertEquals(1, seen.size)
    }

    @Test
    fun `an answer with no list of boxes is no objects`() {
        val fornax = answeringJson(200, """{"choices": [{"message": {"role": "assistant", "content": "I see a table."}}]}""")

        assertEquals(emptyList(), fornax.detectObjects(DetectionRequest(Media.png(byteArrayOf(1)))))
        assertNull(json.readTree(seen.single().body)["model"], "left out, so the server's default")
    }

    @Test
    fun `the key is asked before each call, so a new one is used at once`() {
        var key: String? = "first"
        server.createContext("/") { ex ->
            seen += Seen(ex.requestMethod, ex.requestURI.path, ex.requestHeaders.mapValues { it.value.first() }.mapKeys { it.key.lowercase() }, byteArrayOf())
            val body = """{"data": []}""".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        val fornax = FornaxCapabilities(URI.create("http://127.0.0.1:${server.address.port}"), Supplier { key })

        fornax.models()
        key = "second"
        fornax.models()
        key = null
        fornax.models()
        key = " "
        fornax.models()

        assertEquals(listOf("Bearer first", "Bearer second", null, null), seen.map { it.headers["authorization"] })
    }

    @Test
    fun `a model that isn't loaded is unavailable, with its id`() {
        val fornax = answeringJson(409, """
            {"error": {"message": "kokoro isn't loaded", "type": "invalid_request_error", "param": null, "code": "model_not_loaded"},
             "id": "kokoro", "pinned": false, "size_bytes": 300000000}
        """)

        val e = assertThrows<CapabilityUnavailableException> { fornax.speak(SpeechRequest("hi", model = "kokoro")) }

        assertEquals("model_not_loaded", e.code)
        assertEquals("kokoro", e.model)
        assertEquals("kokoro isn't loaded", e.message)
    }

    @Test
    fun `no memory to load a model is unavailable`() {
        val fornax = answeringJson(409, """{"error": {"message": "no room", "type": "server_error", "code": "insufficient_memory"}}""")

        assertEquals("insufficient_memory", assertThrows<CapabilityUnavailableException> { fornax.generateImages(ImageRequest("x")) }.code)
    }

    @Test
    fun `a 409 for another reason is a Fornax error, not unavailable`() {
        val fornax = answeringJson(409, """{"error": {"message": "pinning would pass the budget", "type": "invalid_request_error", "code": "pin_budget"}}""")

        assertEquals(409, assertThrows<FornaxException> { fornax.speak(SpeechRequest("hi")) }.status)
    }

    @Test
    fun `other errors say the server's status, code and param`() {
        val fornax = answeringJson(400, """{"error": {"message": "size must be WIDTHxHEIGHT", "type": "invalid_request_error", "param": "size", "code": null}}""")

        val e = assertThrows<FornaxException> { fornax.generateImages(ImageRequest("x")) }

        assertEquals(400, e.status)
        assertEquals("size", e.param)
        assertNull(e.code)
        assertEquals("size must be WIDTHxHEIGHT", e.message)
    }

    @Test
    fun `an error that isn't JSON still says the status`() {
        val fornax = answering(502, "text/plain", "bad gateway".toByteArray())

        assertEquals("Fornax answered 502", assertThrows<FornaxException> { fornax.models() }.message)
    }
}
