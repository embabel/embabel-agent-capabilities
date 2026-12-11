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
import com.embabel.agent.capabilities.CapabilityUnavailableException
import com.embabel.agent.capabilities.CapableModel
import com.embabel.agent.capabilities.DetectedObject
import com.embabel.agent.capabilities.DetectionRequest
import com.embabel.agent.capabilities.ImageGeneration
import com.embabel.agent.capabilities.ImageRequest
import com.embabel.agent.capabilities.Media
import com.embabel.agent.capabilities.ModelSource
import com.embabel.agent.capabilities.ObjectDetection
import com.embabel.agent.capabilities.RankedDocument
import com.embabel.agent.capabilities.RerankRequest
import com.embabel.agent.capabilities.Reranking
import com.embabel.agent.capabilities.SpeechRequest
import com.embabel.agent.capabilities.SpeechSynthesis
import com.embabel.agent.capabilities.Transcript
import com.embabel.agent.capabilities.Transcription
import com.embabel.agent.capabilities.TranscriptionRequest
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpResponse.BodyHandlers
import java.time.Duration
import java.util.Base64
import java.util.UUID
import java.util.function.Supplier

/**
 * A Fornax4j server's images, speech, transcription, reranking and object detection, and its list of models.
 *
 * One provider, several capabilities: this implements each one the server offers. It talks to the server's
 * OpenAI-compatible routes (`/v1/images/generations`, `/v1/audio/speech`, `/v1/audio/transcriptions`) and its
 * `/v1/rerank`, in the shape llama-server, Jina and Cohere use, and reads `GET /v1/models` for what each model can do
 * and whether it is loaded. Objects are found by a vision model on `/v1/chat/completions`, asked for labelled boxes
 * ([VisionGrounding]), after being asked what it sees when the request names a kind of thing.
 *
 * A model that can't run now (409 `model_not_loaded` on a server started with `--load explicit`, or 409
 * `insufficient_memory`) is a [CapabilityUnavailableException]. Any other error answer is a [FornaxException].
 *
 * @param url the server's address, such as `http://127.0.0.1:54154`
 * @param apiKey the server's key, asked before each call, or null if it has none; a server that is restarted with a
 *   new key is then reached without making this again
 * @param requestTimeout how long one call may take; an image or a long transcription can take minutes
 */
class FornaxCapabilities(
    url: URI,
    private val apiKey: Supplier<String?>,
    private val requestTimeout: Duration = Duration.ofMinutes(10),
    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(),
    private val json: ObjectMapper = jacksonObjectMapper(),
) : ImageGeneration, SpeechSynthesis, Transcription, Reranking, ObjectDetection, ModelSource {

    /** A server with one key for its lifetime, or none. */
    @JvmOverloads
    constructor(
        url: URI,
        apiKey: String? = null,
        requestTimeout: Duration = Duration.ofMinutes(10),
        http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(),
        json: ObjectMapper = jacksonObjectMapper(),
    ) : this(url, Supplier { apiKey }, requestTimeout, http, json)

    private val base: URI = URI.create(url.toString().trimEnd('/') + "/")

    override fun models(): List<CapableModel> =
        send(get("v1/models")).path("data").mapNotNull(::capableModel)

    override fun generateImages(request: ImageRequest): List<Media> {
        val body = json.createObjectNode().apply {
            put("prompt", request.prompt)
            request.model?.let { put("model", it) }
            put("n", request.count)
            put("size", "${request.width}x${request.height}")
            request.steps?.let { put("steps", it) }
            request.cfgScale?.let { put("cfg_scale", it) }
            request.seed?.let { put("seed", it) }
            put("response_format", "b64_json")
        }
        return send(post("v1/images/generations", body)).path("data").values()
            .map { Media.png(Base64.getDecoder().decode(it.path("b64_json").asString())) }
    }

    override fun speak(request: SpeechRequest): Media {
        val body = json.createObjectNode().apply {
            put("input", request.text)
            request.model?.let { put("model", it) }
            request.voice?.let { put("voice", it) }
            request.speed?.let { put("speed", it) }
            put("response_format", "wav")
        }
        return Media.wav(sendForBytes(post("v1/audio/speech", body)))
    }

    override fun transcribe(request: TranscriptionRequest): Transcript {
        require(request.audio.mimeType == Media.WAV) { "Fornax transcribes WAV audio, not ${request.audio.mimeType}" }
        val form = Multipart()
            .file("file", "audio.wav", Media.WAV, request.audio.bytes)
            .field("response_format", "verbose_json")
        request.model?.let { form.field("model", it) }
        request.language?.let { form.field("language", it) }
        request.prompt?.let { form.field("prompt", it) }
        val answer = send(
            authorized(HttpRequest.newBuilder(base.resolve("v1/audio/transcriptions")))
                .header("Content-Type", form.contentType)
                .POST(BodyPublishers.ofByteArray(form.bytes()))
                .build()
        )
        return Transcript(
            text = answer.path("text").asString(),
            language = answer.path("language").textOrNull(),
            durationSeconds = answer.path("duration").takeIf { it.isNumber }?.asDouble(),
            segments = answer.path("segments").values().map {
                Transcript.Segment(it.path("start").asDouble(), it.path("end").asDouble(), it.path("text").asString())
            },
        )
    }

    override fun rerank(request: RerankRequest): List<RankedDocument> {
        val body = json.createObjectNode().apply {
            put("query", request.query)
            putArray("documents").apply { request.documents.forEach(::add) }
            request.model?.let { put("model", it) }
            request.topN?.let { put("top_n", it) }
        }
        return send(post("v1/rerank", body)).path("results").values()
            .map {
                val index = it.path("index").asInt(-1)
                val document = checkNotNull(request.documents.getOrNull(index)) {
                    "Fornax ranked document $index of ${request.documents.size}"
                }
                RankedDocument(index, document, it.path("relevance_score").asDouble())
            }
            .sortedByDescending { it.score }
    }

    /**
     * Asks the vision model for labelled boxes. For a [DetectionRequest.kind], it first asks the model which things of
     * that kind it sees, then for boxes round only those, and keeps only boxes labelled with one of their names, each
     * labelled with that name as the model first gave it: two calls, and none for boxes when the model sees nothing of
     * the kind.
     *
     * A photo whose EXIF says to turn it is turned first ([Media.upright]), since the model reads only the stored
     * pixels: the boxes are then on the photo as it is shown.
     */
    override fun detectObjects(request: DetectionRequest): List<DetectedObject> {
        val turned = request.image.upright()
        return if (turned === request.image) detect(request) else detect(request.copy(image = turned))
    }

    private fun detect(request: DetectionRequest): List<DetectedObject> {
        val kind = request.kind ?: return boxes(request, request.lookFor)
        val seen = VisionGrounding.names(look(request, VisionGrounding.namesPrompt(kind), VisionGrounding.NAMES_MAX_TOKENS), json)
        if (seen.isEmpty()) return emptyList()
        return boxes(request, seen).mapNotNull { found -> VisionGrounding.nameOf(found.label, seen)?.let { found.copy(label = it) } }
            .distinct() // `carrot` and `carrots` in one place are now the same label
    }

    private fun boxes(request: DetectionRequest, lookFor: List<String>) =
        VisionGrounding.objects(look(request, VisionGrounding.prompt(lookFor), VisionGrounding.MAX_TOKENS), json)

    /** The vision model's answer to [question] about the request's picture. */
    private fun look(request: DetectionRequest, question: String, maxTokens: Int): String {
        val picture = "data:${request.image.mimeType};base64," + Base64.getEncoder().encodeToString(request.image.bytes)
        val body = json.createObjectNode().apply {
            request.model?.let { put("model", it) }
            put("temperature", 0)
            put("max_tokens", maxTokens)
            putArray("messages").addObject().apply {
                put("role", "user")
                putArray("content").apply {
                    addObject().put("type", "image_url").putObject("image_url").put("url", picture)
                    addObject().put("type", "text").put("text", question)
                }
            }
        }
        return send(post("v1/chat/completions", body)).path("choices").path(0).path("message").path("content").textOrNull().orEmpty()
    }

    override fun toString() = "FornaxCapabilities($base)"

    private fun capableModel(model: JsonNode): CapableModel? {
        val id = model.path("id").textOrNull() ?: return null
        val capabilities = model.path("capabilities")
            .mapNotNull { it.textOrNull()?.lowercase()?.takeIf(String::isNotBlank)?.let(::Capability) }
            .toSet()
        val availability = when (model.path("state").path("status").asString()) {
            "loaded" -> Availability.LOADED
            "loading" -> Availability.LOADING
            "not_loaded" -> Availability.NOT_LOADED
            else -> Availability.UNKNOWN
        }
        return CapableModel(id, PROVIDER, capabilities, availability, model.path("kind").textOrNull())
    }

    private fun get(path: String) = authorized(HttpRequest.newBuilder(base.resolve(path))).GET().build()

    private fun post(path: String, body: JsonNode) =
        authorized(HttpRequest.newBuilder(base.resolve(path)))
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofByteArray(json.writeValueAsBytes(body)))
            .build()

    private fun authorized(builder: HttpRequest.Builder) = builder.timeout(requestTimeout).apply {
        apiKey.get()?.takeIf(String::isNotBlank)?.let { header("Authorization", "Bearer $it") }
    }

    private fun send(request: HttpRequest): JsonNode = json.readTree(sendForBytes(request))

    private fun sendForBytes(request: HttpRequest): ByteArray {
        val response = http.send(request, BodyHandlers.ofByteArray())
        if (response.statusCode() in 200..299) return response.body()
        throw failure(response.statusCode(), response.body())
    }

    /** The server's error, as `{"error": {"message", "type", "param", "code"}}` says it. */
    private fun failure(status: Int, body: ByteArray): RuntimeException {
        val error = runCatching { json.readTree(body).path("error") }.getOrNull()
        val code = error?.path("code")?.textOrNull()
        val message = error?.path("message")?.textOrNull() ?: "Fornax answered $status"
        val model = runCatching { json.readTree(body).path("id").textOrNull() }.getOrNull()
        return if (status == 409 && code in UNAVAILABLE) CapabilityUnavailableException(code!!, message, model)
        else FornaxException(status, code, message, error?.path("param")?.textOrNull())
    }

    companion object {
        const val PROVIDER = "fornax"

        /** fornax-server's default address. */
        @JvmField val DEFAULT_URL: URI = URI.create("http://127.0.0.1:54154")

        private val UNAVAILABLE = setOf("model_not_loaded", "insufficient_memory")
    }
}

/** An error answer from a Fornax server that isn't about the model being unavailable. */
class FornaxException(
    val status: Int,
    val code: String?,
    message: String,
    val param: String?,
) : RuntimeException(message)

private fun JsonNode.textOrNull(): String? = if (isString) asString() else null

/** A multipart/form-data body. */
private class Multipart {

    private val boundary = "fornax-" + UUID.randomUUID()
    private val out = ByteArrayOutputStream()

    val contentType = "multipart/form-data; boundary=$boundary"

    fun field(name: String, value: String) = apply {
        part("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
        out.write(value.toByteArray())
        out.write(CRLF)
    }

    fun file(name: String, filename: String, type: String, bytes: ByteArray) = apply {
        part("Content-Disposition: form-data; name=\"$name\"; filename=\"$filename\"\r\nContent-Type: $type\r\n\r\n")
        out.write(bytes)
        out.write(CRLF)
    }

    fun bytes(): ByteArray = out.toByteArray() + "--$boundary--\r\n".toByteArray()

    private fun part(headers: String) = out.write("--$boundary\r\n$headers".toByteArray())

    private companion object {
        val CRLF = "\r\n".toByteArray()
    }
}
