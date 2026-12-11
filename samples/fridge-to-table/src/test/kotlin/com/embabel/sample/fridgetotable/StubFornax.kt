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

import com.embabel.agent.capabilities.fornax.FornaxCapabilities
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.liberationdata.fornax.api.Fornax
import org.liberationdata.fornax.api.FornaxConfig
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.URI
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A stand-in for a Fornax4j server, answering each route the agent uses as Fornax4j Server does, with no models: the
 * routes `fornax-api`'s server client calls, and the chat route Embabel's OpenAI-compatible client calls.
 *
 * @param models the model ids `GET /v1/models` lists, with their capabilities, separated by commas
 * @param notLoaded routes that answer 409 `model_not_loaded`, as a server started with `--load explicit` does
 * @param seen what the vision model answers when asked which foods it sees
 * @param found what the vision model answers when asked for boxes round them
 * @param speech the WAV the speech model answers with
 */
class StubFornax(
    private val models: Map<String, String> = DEFAULT_MODELS,
    private val notLoaded: Set<String> = emptySet(),
    private val seen: String = SEEN,
    private val found: String = FOUND,
    private val speech: ByteArray = WAV,
) : AutoCloseable {

    /** What the vision model answers when asked which things that aren't food it sees; a test may change it. */
    @Volatile var notFoodSeen: String = "[]"

    /** What the vision model answers when asked for boxes round the things that aren't food; a test may change it. */
    @Volatile var notFoodFound: String = "[]"

    /** Whether the last question about a picture asked for what isn't food, so the boxes asked for next are for those. */
    @Volatile private var lookingForNotFood = false

    /** The text of each chat request without a picture (the recipe's, Walter's), in the order asked. */
    val prompts: MutableList<String> = CopyOnWriteArrayList()

    /** Each request's path, in the order they came. */
    val paths: MutableList<String> = CopyOnWriteArrayList()

    /** Routes that answer 500, as a server whose model failed does; a test may change them as it goes. */
    val failing: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Each request's body, by path, the latest kept. */
    val bodies: MutableMap<String, String> = mutableMapOf()

    /** The text of each question about a picture, in the order asked. */
    val questions: MutableList<String> = CopyOnWriteArrayList()

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange -> exchange.use(::answer) }
        start()
    }

    val url: URI get() = URI.create("http://127.0.0.1:${server.address.port}")

    private val opened = CopyOnWriteArrayList<Fornax>()

    /** Fornax4j's capabilities on this server, through a `Fornax` closed with it. */
    fun capabilities(): FornaxCapabilities =
        FornaxCapabilities(Fornax.open(FornaxConfig.builder().server(url).build()).also(opened::add), url)

    override fun close() {
        opened.forEach(Fornax::close)
        server.stop(0)
    }

    private fun answer(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        val body = exchange.requestBody.readAllBytes()
        paths += path
        bodies[path] = String(body, Charsets.ISO_8859_1)
        if (path in failing) {
            return exchange.reply(500, """{"error": {"message": "The model failed", "type": "server_error", "code": "internal_error"}}""")
        }
        if (path in notLoaded) {
            return exchange.reply(409, """{"error": {"message": "Not loaded", "type": "invalid_request_error", "code": "model_not_loaded"}}""")
        }
        when {
            path == "/v1/models" -> exchange.reply(200, """{"object": "list", "data": [${models.keys.joinToString { listing(it) }}]}""")
            path.startsWith("/v1/models/") -> path.removePrefix("/v1/models/").let { id ->
                if (id in models) exchange.reply(200, listing(id))
                else exchange.reply(404, """{"error": {"message": "No model $id", "type": "invalid_request_error", "code": "model_not_found"}}""")
            }
            else -> answerRoute(exchange, path)
        }
    }

    /** A model as `GET /v1/models` lists it. */
    private fun listing(id: String) =
        """{"id": "$id", "state": {"status": "loaded"}, "capabilities": [${models.getValue(id).split(',').joinToString { "\"${it.trim()}\"" }}]}"""

    private fun answerRoute(exchange: HttpExchange, path: String) {
        when (path) {
            "/v1/audio/transcriptions" -> exchange.reply(200, """{"text": " $HEARD", "language": "english", "duration": 2.5, "segments": []}""")
            "/v1/chat/completions" -> chat(bodies.getValue(path)).let { content ->
                if (JSON.readTree(bodies.getValue(path)).path("stream").asBoolean(false)) exchange.reply(200, stream(content).toByteArray(), "text/event-stream")
                else exchange.reply(200, """{"id": "chatcmpl-1", "object": "chat.completion", "created": 0, "model": "stub",
                "choices": [{"index": 0, "finish_reason": "stop", "logprobs": null,
                  "message": {"role": "assistant", "refusal": null, "content": ${quoted(content)}}}],
                "usage": {"prompt_tokens": 1, "completion_tokens": 1, "total_tokens": 2}}""")
            }
            // a score for each document, as Fornax4j gives: the third, first and fifth best, the rest nothing
            "/v1/rerank" -> exchange.reply(200, """{"results": [${
                List(JSON.readTree(bodies.getValue(path))["documents"].size()) { index ->
                    """{"index": $index, "relevance_score": ${RANKED.getOrDefault(index, 0.0)}}"""
                }.joinToString()
            }]}""")
            "/v1/images/generations" -> exchange.reply(200, """{"data": [{"b64_json": "${Base64.getEncoder().encodeToString(PICTURE)}"}]}""")
            "/v1/audio/speech" -> exchange.reply(200, speech, "audio/wav")
            else -> exchange.reply(404, """{"error": {"message": "No route $path", "code": "not_found"}}""")
        }
    }

    /**
     * For a request with a picture in it, the names of what's in it or boxes, whichever it asks for, for the foods or
     * for what isn't food; Walter's words for his prompt, with a remark on each thing that isn't food it names;
     * otherwise a recipe, as a chat model answering for Embabel would.
     */
    private fun chat(request: String): String {
        if ("image_url" in request) {
            val question = JSON.readTree(request)["messages"][0]["content"][1]["text"].asString()
            questions += question
            return when {
                question.startsWith("List the ${NotFood.KIND}") -> notFoodSeen.also { lookingForNotFood = true }
                question.startsWith("List the") -> seen.also { lookingForNotFood = false }
                lookingForNotFood -> notFoodFound
                else -> found
            }
        }
        val prompt = JSON.readTree(request)["messages"].joinToString("\n") { it["content"].let { content -> if (content.isString) content.asString() else content.toString() } }
        prompts += prompt
        if ("You are Walter" in prompt) {
            val remarks = Regex("and not food: ([^.]+)\\.").find(prompt)?.groupValues?.get(1)?.let { " Whoa, $it, man. Not dinner." }.orEmpty()
            return """{"intro": "$WALTER_INTRO", "script": "$WALTER_INTRO$remarks Beat three eggs, man."}"""
        }
        return """{"title": "Spinach and cheddar omelette", "ingredients": ["3 eggs", "a handful of spinach", "30 g cheddar"],
            "steps": ["Beat the eggs.", "Wilt the spinach.", "Cook the omelette and fold in the cheese."], "minutes": 15}"""
    }

    private fun HttpExchange.reply(status: Int, body: String) = reply(status, body.toByteArray(), "application/json")

    private fun HttpExchange.reply(status: Int, body: ByteArray, type: String) {
        responseHeaders.add("Content-Type", type)
        sendResponseHeaders(status, body.size.toLong())
        responseBody.write(body)
    }

    companion object {
        /** The sample's reranker, named by its Hugging Face file as application.yml names it. */
        const val RERANKER = "ggml-org/Qwen3-Reranker-0.6B-Q8_0-GGUF:qwen3-reranker-0.6b-q8_0.gguf"

        val DEFAULT_MODELS = mapOf(
            "qwen3-vl-4b" to "chat, vision",
            "whisper-base.en" to "transcription",
            "kokoro" to "speech",
            "z-image-turbo" to "image",
            RERANKER to "rerank",
        )

        /** The reranker's scores, by document: the third, the first and the fifth are the best three. */
        private val RANKED = mapOf(2 to 0.9, 0 to 0.5, 4 to 0.1)

        const val HEARD = "Something quick and vegetarian, please."

        /** Walter's first words, as the stub chat model writes them. */
        const val WALTER_INTRO = "Hey, eggs and spinach, man, nice."

        /** What the vision model sees in the photo. */
        const val SEEN = """["eggs", "spinach"]"""

        /** What the vision model finds: eggs and spinach, on Qwen3-VL's 0 to 1000 grid. */
        const val FOUND = """[{"bbox_2d": [100, 200, 300, 400], "label": "eggs"}, {"bbox_2d": [500, 250, 750, 600], "label": "spinach"}]"""

        /** A small PNG, to stand for a picture of the dish. */
        val PICTURE: ByteArray = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()

        /** Half a second of silence, as a WAV: speech a browser can play (the page's test plays it). */
        val WAV: ByteArray = ByteArrayOutputStream().also {
            val format = AudioFormat(8000f, 16, 1, true, false)
            AudioSystem.write(AudioInputStream(ByteArrayInputStream(ByteArray(8000)), format, 4000), AudioFileFormat.Type.WAVE, it)
        }.toByteArray()

        /** [seconds] of a pure tone at [hertz], as a WAV of 16-bit samples, at kokoro's 24 kHz unless [rate] says. */
        fun tone(hertz: Double, seconds: Double, rate: Float = 24000f, channels: Int = 1): ByteArray {
            val frames = (rate * seconds).roundToInt()
            val bytes = ByteArray(frames * 2 * channels)
            for (i in 0 until frames) {
                val value = (12000 * sin(2 * PI * hertz * i / rate)).roundToInt()
                for (c in 0 until channels) {
                    val at = (i * channels + c) * 2
                    bytes[at] = value.toByte()
                    bytes[at + 1] = (value shr 8).toByte()
                }
            }
            return ByteArrayOutputStream().also {
                AudioSystem.write(AudioInputStream(ByteArrayInputStream(bytes), AudioFormat(rate, 16, channels, true, false), frames.toLong()), AudioFileFormat.Type.WAVE, it)
            }.toByteArray()
        }

        private val JSON = jacksonObjectMapper()

        /** A chat reply as server-sent events, as a Fornax4j Server streams one to `fornax-api`. */
        private fun stream(content: String) =
            "data: {\"choices\": [{\"index\": 0, \"delta\": {\"role\": \"assistant\", \"content\": ${quoted(content)}}}]}\n\n" +
                "data: {\"choices\": [{\"index\": 0, \"delta\": {}, \"finish_reason\": \"stop\"}]}\n\ndata: [DONE]\n\n"

        private fun quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
    }
}
