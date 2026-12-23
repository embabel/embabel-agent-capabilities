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
import org.fornax4j.api.Chat
import org.fornax4j.api.ChatRequest
import org.fornax4j.api.Embedder
import org.fornax4j.api.Embeddings
import org.fornax4j.api.Fornax
import org.fornax4j.api.FornaxConfig
import org.fornax4j.api.Message
import org.fornax4j.api.ModelInfo
import org.fornax4j.api.Ranking
import org.slf4j.LoggerFactory
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.imageio.ImageIO
import org.fornax4j.api.Capability as Trait
import org.fornax4j.api.Image as FornaxImage
import org.fornax4j.api.ImageRequest as FornaxImageRequest

/**
 * Fornax4j's images, speech, transcription, reranking and object detection, and its list of models, through its
 * `fornax-api`: the same calls whether the models run in-process, in this JVM, or on a Fornax4j Server. Where they run
 * is the [Fornax]'s config ([org.fornax4j.api.FornaxConfig]): `FornaxConfig.local()` for in-process,
 * `FornaxConfig.builder().server(uri, apiKey).build()` for a server.
 *
 * One provider, several capabilities: this implements each one Fornax4j offers. Objects are found by a vision model
 * through chat, asked for labelled boxes ([VisionGrounding]), after being asked what it sees when the request names a
 * kind of thing. Embeddings are Embabel Agent's own [com.embabel.common.ai.model.EmbeddingService], which
 * [embeddingService] gives for one model.
 *
 * A request that names no model gets the readiest one that can do it ([models]: loaded, then loading, then cold).
 * In-process, a model that isn't on disk yet is downloaded into the Hugging Face cache before its first call, with a
 * line in the log naming it and its size before the download, and one when it is done; on a server, the server
 * decides.
 *
 * A model that can't run now (not loaded on a server that loads only on request, too big for the memory free, or too
 * big for the disk) is a [CapabilityUnavailableException]. Fornax4j's other errors are a [FornaxException], once, with
 * Fornax4j's own exception as its cause: a model that failed part-way ([FornaxException.MODEL_FAILED]) is reloaded by
 * Fornax4j on the next call, and isn't tried again here.
 *
 * The [fornax] is the caller's: one per application, as each keeps its own memory budget. This never closes it.
 *
 * @param fornax where the models are
 * @param server the Fornax4j Server the [fornax]'s config sends models to, or null when they run in-process: what
 *   [inProcess] says, and what the log and the errors name
 * @param serverFor the server a model runs on, or null for one run in-process: a config can put some models on a
 *   server other than its default, or keep some in-process beside one, and only those in-process are downloaded here
 */
class FornaxCapabilities private constructor(
    private val fornax: Fornax,
    val server: URI?,
    private val serverFor: (String) -> URI?,
    private val json: ObjectMapper,
) : ImageGeneration, SpeechSynthesis, Transcription, Reranking, ObjectDetection, ModelSource {

    /** Every model on [server], or every one in-process when it is null. */
    @JvmOverloads
    constructor(fornax: Fornax, server: URI?, json: ObjectMapper = jacksonObjectMapper()) : this(fornax, server, { server }, json)

    /** Each model where the [fornax]'s [config] puts it: give the config the [fornax] was opened with. */
    @JvmOverloads
    constructor(fornax: Fornax, config: FornaxConfig, json: ObjectMapper = jacksonObjectMapper()) :
        this(fornax, config.server(), config::serverFor, json)

    private val logger = LoggerFactory.getLogger(FornaxCapabilities::class.java)

    /** Each model downloaded, or being downloaded, before its first in-process call: one download, however many ask. */
    private val downloads = ConcurrentHashMap<String, CompletableFuture<*>>()

    /** Whether the models run in this JVM rather than on a Fornax4j Server. */
    val inProcess: Boolean get() = server == null

    /** The models Fornax4j has: in-process, those on disk; on a server, those it serves. */
    override fun models(): List<CapableModel> = FornaxErrors.calling { fornax.models() }.map(::capableModel)

    /**
     * Drawn off the calling thread, which waits: interrupting it (as cancelling a job does) fails the call at once with
     * a [java.util.concurrent.CancellationException], the interrupt kept, and stops the drawing at its next step,
     * in-process or on a Fornax4j Server, which streams it (0.4.4 and later; an older one draws on to the end). An
     * interrupted call returns no images, even ones that had just come ([FornaxErrors.awaiting]).
     */
    override fun generateImages(request: ImageRequest): List<Media> {
        val maker = model(request.model, Trait.IMAGE) { fornax.imageMaker(it) }
        val asked = FornaxImageRequest(
            request.prompt, request.width, request.height, request.count, request.steps, request.cfgScale, request.seed,
        )
        return FornaxErrors.awaiting("${maker.id()}'s images") { maker.generateAsync(asked) }.map { Media.png(it.png()) }
    }

    override fun speak(request: SpeechRequest): Media {
        val speaker = model(request.model, Trait.SPEECH) { fornax.speaker(it) }
        // 0 is the model's own pace, to Fornax4j
        return Media.wav(FornaxErrors.calling { speaker.speak(request.text, request.voice, request.speed ?: 0f) }.wav())
    }

    /**
     * The audio's language goes to a model that is told one ([Trait.LANGUAGE], Whisper's), and is left out for one
     * that detects it itself and refuses any (Qwen3-ASR). Fornax4j's transcriber takes no [TranscriptionRequest.prompt],
     * so that is left out too. The segments are the words, each with its times, for a model that times them
     * ([Trait.WORD_TIMES]); none for one that doesn't.
     */
    override fun transcribe(request: TranscriptionRequest): Transcript {
        require(request.audio.mimeType == Media.WAV) { "Fornax transcribes WAV audio, not ${request.audio.mimeType}" }
        val audio = WavSamples.read(request.audio.bytes)
        val transcriber = model(request.model, Trait.TRANSCRIPTION) { fornax.transcriber(it) }
        val language = request.language?.takeIf { Trait.LANGUAGE in transcriber.capabilities() }
        val heard = FornaxErrors.calling { transcriber.transcribe(audio.samples, audio.rate, language) }
        return Transcript(
            text = heard.text(),
            language = heard.language(),
            durationSeconds = audio.seconds,
            segments = heard.words().map { Transcript.Segment(it.start(), it.end(), it.text()) },
        )
    }

    /** Fornax4j scores every document; the best [RerankRequest.topN] of them are kept here. */
    override fun rerank(request: RerankRequest): List<RankedDocument> {
        val reranker = model(request.model, Trait.RERANK) { fornax.reranker(it) }
        val ranked = FornaxErrors.calling { reranker.rerank(request.query, request.documents) }.scores()
            .sortedWith(Ranking.BEST_FIRST)
            .map {
                val document = checkNotNull(request.documents.getOrNull(it.index())) {
                    "Fornax ranked document ${it.index()} of ${request.documents.size}"
                }
                RankedDocument(it.index(), document, it.score().toDouble())
            }
        return request.topN?.let(ranked::take) ?: ranked
    }

    /**
     * Asks the vision model for labelled boxes. For a [DetectionRequest.kind], it first asks the model which things of
     * that kind it sees, then for boxes round only those, and keeps only boxes labelled with one of their names, each
     * labelled with that name as the model first gave it: two calls, and none for boxes when the model sees nothing of
     * the kind.
     *
     * A photo whose EXIF says to turn it is turned first ([Media.upright]), since the model reads only the stored
     * pixels: the boxes are then on the photo as it is shown. The model is given it as a PNG, the one picture type
     * Fornax4j's chat takes.
     */
    override fun detectObjects(request: DetectionRequest): List<DetectedObject> {
        val chat = model(request.model, Trait.CHAT, Trait.VISION) { fornax.chat(it) }
        val picture = png(request.image.upright())
        val kind = request.kind ?: return boxes(chat, picture, request.lookFor)
        val seen = VisionGrounding.names(look(chat, picture, VisionGrounding.namesPrompt(kind), VisionGrounding.NAMES_MAX_TOKENS), json)
        if (seen.isEmpty()) return emptyList()
        return boxes(chat, picture, seen).mapNotNull { found -> VisionGrounding.nameOf(found.label, seen)?.let { found.copy(label = it) } }
            .distinct() // `carrot` and `carrots` in one place are now the same label
    }

    private fun boxes(chat: Chat, picture: FornaxImage, lookFor: List<String>) =
        VisionGrounding.objects(look(chat, picture, VisionGrounding.prompt(lookFor), VisionGrounding.MAX_TOKENS), json)

    /** The vision model's answer to [question] about the [picture]. */
    private fun look(chat: Chat, picture: FornaxImage, question: String, maxTokens: Int): String {
        val asked = ChatRequest.of(listOf(Message.user(question, listOf(picture))))
            .withTemperature(0.0)
            .withMaxTokens(maxTokens)
        return FornaxErrors.calling { chat.chat(asked) {} }.text()
    }

    /**
     * Embabel Agent's embedding service over the Fornax4j embedding [model] (such as `bge-m3`), with the [dimensions]
     * of its vectors if known ([FornaxEmbeddingService]). The model is opened on the first embed, not now, so that an
     * application starts while its Fornax4j Server is down; in-process, it is downloaded before its first embed, as
     * the other capabilities' models are, saying so in the log. It belongs to the [fornax], which unloads it when it
     * closes: closing the service lets the embeds running finish first.
     */
    @JvmOverloads
    fun embeddingService(model: String, dimensions: Int? = null): FornaxEmbeddingService =
        FornaxEmbeddingService(EmbedderOnFirstCall(model), dimensions)

    /** The embedding model [id], opened on its first call, and in-process on disk before each. */
    private inner class EmbedderOnFirstCall(private val id: String) : Embedder {
        @Volatile
        private var opened: Embedder? = null

        private fun opened(): Embedder = opened ?: FornaxErrors.calling { fornax.embedder(id) }.also { opened = it }

        override fun id() = id

        override fun capabilities(): Set<Trait> = opened().capabilities()

        override fun embed(texts: List<String>): Embeddings {
            val embedder = opened()
            onDisk(id)
            return embedder.embed(texts)
        }
    }

    override fun toString() = "FornaxCapabilities(${server ?: "in-process"})"

    /**
     * The model [requested], or the readiest one that has every one of [traits], opened by [open] (which says first
     * if no engine here has the trait), and then on disk: in-process, a model not yet downloaded is downloaded now.
     */
    private fun <T> model(requested: String?, vararg traits: Trait, open: (String) -> T): T {
        val id = requested ?: readiest(*traits)
        val model = FornaxErrors.calling { open(id) }
        onDisk(id)
        return model
    }

    private fun readiest(vararg traits: Trait): String =
        FornaxErrors.calling { fornax.models(*traits) }.minByOrNull { READINESS.indexOf(it.state()) }?.id()
            ?: throw CapabilityUnavailableException(
                NO_MODEL,
                if (inProcess) "No ${traits.joinToString(" and ") { it.name.lowercase() }} model is downloaded here: name " +
                    "one in the request, and it is downloaded on its first use"
                else "The Fornax4j Server at $server has no ${traits.joinToString(" and ") { it.name.lowercase() }} model",
            )

    /**
     * In-process, waits for the model to be on disk, downloading it first if it isn't: Fornax4j would download it on
     * the first call anyway, but this says so in the log, with its size, rather than leaving the call silent for
     * minutes. One download however many calls ask; asked again after one that failed. A path names a file, which
     * isn't downloaded. On a server, nothing: the server decides.
     */
    private fun onDisk(id: String) {
        if (serverFor(id) != null || isPath(id)) return
        val ready = downloads.computeIfAbsent(id, ::download)
        try {
            ready.join()
        } catch (e: CompletionException) {
            downloads.remove(id, ready)
            throw FornaxErrors.translate(e.cause ?: e)
        }
    }

    private fun download(id: String): CompletableFuture<*> {
        val announced = AtomicBoolean()
        val started = System.nanoTime()
        val download = FornaxErrors.calling {
            fornax.download(id) { progress ->
                if (announced.compareAndSet(false, true))
                    logger.info("Downloading {} ({}) into the Hugging Face cache before its first use", id, size(progress.totalBytes()))
            }
        }
        return download.result().whenComplete { model, failure ->
            if (!announced.get()) return@whenComplete // on disk already: nothing was downloaded
            if (failure == null) logger.info(
                "Downloaded {} ({}) in {} s", id, size(model.diskBytes()), (System.nanoTime() - started) / 1_000_000_000,
            )
            else logger.warn("Couldn't download {}: {}", id, (failure.cause ?: failure).message)
        }
    }

    private fun capableModel(model: ModelInfo) = CapableModel(
        model.id(),
        PROVIDER,
        model.capabilities().mapTo(mutableSetOf()) { Capability(it.name.lowercase(Locale.ROOT)) },
        when (model.state()) {
            ModelInfo.State.LOADED -> Availability.LOADED
            ModelInfo.State.LOADING -> Availability.LOADING
            ModelInfo.State.NOT_LOADED, ModelInfo.State.DOWNLOADING -> Availability.NOT_LOADED
        },
        model.kind(),
    )

    companion object {
        const val PROVIDER = "fornax"

        /** Fornax4j Server's default address. */
        @JvmField val DEFAULT_URL: URI = URI.create("http://127.0.0.1:54154")

        /** [CapabilityUnavailableException.code] when a request names no model and none here can do it. */
        const val NO_MODEL = "no_model"

        /** Most ready first: a request that names no model gets the first state here that a model is in. */
        private val READINESS = listOf(
            ModelInfo.State.LOADED, ModelInfo.State.LOADING, ModelInfo.State.NOT_LOADED, ModelInfo.State.DOWNLOADING,
        )

        private fun size(bytes: Long) = when {
            bytes < 0 -> "size not known"
            bytes >= 1L shl 30 -> String.format(Locale.ROOT, "%.1f GB", bytes / (1L shl 30).toDouble())
            else -> String.format(Locale.ROOT, "%d MB", (bytes + (1L shl 19)) shr 20)
        }

        /** Whether a model id is a file's path, which Fornax4j opens where it is, rather than a name to download. */
        private fun isPath(id: String) =
            id.startsWith("/") || id.startsWith(".") || id.startsWith("~") || id.contains('\\') || id.matches(Regex("^[A-Za-z]:.*"))

        /** The picture as a PNG: as it is, if it is one, else read and written again as one. */
        private fun png(picture: Media): FornaxImage {
            val unreadable = { IllegalArgumentException("Can't read the picture as ${picture.mimeType}") }
            if (picture.mimeType == Media.PNG) {
                return try {
                    FornaxImage.of(picture.bytes)
                } catch (_: IllegalArgumentException) {
                    throw unreadable()
                }
            }
            val read = ImageIO.read(ByteArrayInputStream(picture.bytes)) ?: throw unreadable()
            return FornaxImage.of(ByteArrayOutputStream().also { ImageIO.write(read, "png", it) }.toByteArray())
        }
    }
}

/**
 * An error from Fornax4j that isn't about the model being unavailable: [FornaxErrors] made it from Fornax4j's own,
 * which is its cause.
 *
 * @property status the Fornax4j Server's HTTP status, or 0 where there is none: in-process, or a server not reached
 * @property code what went wrong, as a stable word: the server's error code where it gave one, else one of this
 *   class's constants, or null where neither says
 * @property param the request's field it was about, where known
 */
class FornaxException @JvmOverloads constructor(
    val status: Int,
    val code: String?,
    message: String,
    val param: String?,
    cause: Throwable? = null,
) : RuntimeException(message, cause) {

    companion object {
        /** A computation in the model failed part-way: Fornax4j loads it again on the next call. Not worth retrying. */
        const val MODEL_FAILED = "model_failed"

        /** No model by that name, here or on the server. */
        const val MODEL_NOT_FOUND = "model_not_found"

        /** The model can't do what was asked of it (a speech model asked to rerank). */
        const val MODEL_REFUSED = "model_refused"

        /**
         * The Fornax4j Server can't be reached, or was waited for past one of its config's timeouts (to connect, for
         * a reply to begin, or for the next byte of one), which the message names.
         */
        const val SERVER_UNREACHABLE = "server_unreachable"

        /** The Fornax4j Server refused the key (a 401 or 403). */
        const val SERVER_REFUSED = "server_refused"

        /** The Fornax4j Server answered with something that isn't what was asked for. */
        const val UNEXPECTED_REPLY = "unexpected_reply"

        /** Hugging Face won't give the model's files (gated or private). */
        const val HUB_ACCESS_DENIED = "hub_access_denied"

        /** The request was refused as it is. */
        const val INVALID_REQUEST = "invalid_request"
    }
}
