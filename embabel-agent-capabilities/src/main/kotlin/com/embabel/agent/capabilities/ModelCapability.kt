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
package com.embabel.agent.capabilities

import java.util.Locale

/**
 * The root of every capability interface: one thing a model provider can do, with a real method.
 *
 * A provider implements the capabilities it offers, as many as it has. Callers depend on the capability they need,
 * not on a provider class. Chat and embeddings stay on Embabel Agent's own `LlmService` and `EmbeddingService`.
 *
 * embabel-agent#1585 proposes the same root for Embabel Agent itself, `com.embabel.common.ai.model.ModelCapability`.
 * If a release ships it, the capability interfaces here should extend that one, and this one go.
 */
interface ModelCapability

/** Makes images from a text description. */
fun interface ImageGeneration : ModelCapability {

    /** The images, as PNGs, in the order the provider made them. */
    fun generateImages(request: ImageRequest): List<Media>
}

/**
 * @property model the model to use, or null for the provider's default image model
 * @property count how many images to make, from 1 to 8
 * @property steps sampling steps, or null for the model's own
 * @property cfgScale guidance scale, or null for the model's own
 * @property seed for repeatable images, or null for a random one
 */
data class ImageRequest @JvmOverloads constructor(
    val prompt: String,
    val model: String? = null,
    val width: Int = 1024,
    val height: Int = 1024,
    val count: Int = 1,
    val steps: Int? = null,
    val cfgScale: Double? = null,
    val seed: Long? = null,
) {
    init {
        require(prompt.isNotBlank()) { "An image needs a prompt" }
        require(width > 0 && height > 0) { "Width and height must be positive, not ${width}x$height" }
        require(count in 1..MAX_IMAGES) { "Count must be from 1 to $MAX_IMAGES, not $count" }
    }

    companion object {
        const val MAX_IMAGES = 8
    }
}

/** Speaks text aloud. */
fun interface SpeechSynthesis : ModelCapability {

    /** The speech, as a WAV. */
    fun speak(request: SpeechRequest): Media
}

/**
 * @property model the model to use, or null for the provider's default speech model
 * @property voice a voice the model knows, or null for its default
 * @property speed from 0.25 to 4, or null for the model's own pace
 */
data class SpeechRequest @JvmOverloads constructor(
    val text: String,
    val model: String? = null,
    val voice: String? = null,
    val speed: Float? = null,
) {
    init {
        require(text.isNotBlank()) { "Speech needs text" }
        require(speed == null || speed in 0.25f..4f) { "Speed must be from 0.25 to 4, not $speed" }
    }
}

/** Turns speech into text. */
fun interface Transcription : ModelCapability {

    fun transcribe(request: TranscriptionRequest): Transcript
}

/**
 * @property audio the speech to transcribe
 * @property model the model to use, or null for the provider's default transcription model
 * @property language the spoken language as an ISO-639-1 code, or null to detect it
 * @property prompt words that may help, such as names and terms, or null
 */
data class TranscriptionRequest @JvmOverloads constructor(
    val audio: Media,
    val model: String? = null,
    val language: String? = null,
    val prompt: String? = null,
)

/**
 * @property language the language the model heard, as the provider names it, or null if it doesn't say
 * @property durationSeconds the audio's length, or null if the provider doesn't say
 */
data class Transcript(
    val text: String,
    val language: String? = null,
    val durationSeconds: Double? = null,
    val segments: List<Segment> = emptyList(),
) {
    /** A stretch of the transcript, with its start and end in seconds. */
    data class Segment(val start: Double, val end: Double, val text: String)
}

/**
 * Orders documents by how well each answers a query, as a reranker model scores them.
 *
 * A retrieval step, called from code (after a vector search, say), so it has no agent tool.
 */
fun interface Reranking : ModelCapability {

    /** The documents, best first, at most [RerankRequest.topN] of them. */
    fun rerank(request: RerankRequest): List<RankedDocument>
}

/**
 * @property documents the texts to score, from 1 to [MAX_DOCUMENTS]
 * @property model the reranker to use, or null for the provider's default
 * @property topN how many of the best to return, or null for all
 */
data class RerankRequest @JvmOverloads constructor(
    val query: String,
    val documents: List<String>,
    val model: String? = null,
    val topN: Int? = null,
) {
    init {
        require(query.isNotBlank()) { "Reranking needs a query" }
        require(documents.size in 1..MAX_DOCUMENTS) { "Documents must number from 1 to $MAX_DOCUMENTS, not ${documents.size}" }
        require(topN == null || topN > 0) { "topN must be positive, not $topN" }
    }

    companion object {
        /** The most a request may carry: Fornax4j's cap, and Cohere's. */
        const val MAX_DOCUMENTS = 1000
    }
}

/**
 * @property index the document's position in [RerankRequest.documents]
 * @property score the reranker's relevance score; higher is better, and only comparable within one request
 */
data class RankedDocument(val index: Int, val document: String, val score: Double)

/**
 * Finds the objects in a picture and where each one is, so they can be named and marked on it.
 *
 * A provider may answer with a vision-language model asked for labelled boxes, or with a detection model; callers
 * don't need to know which. Boxes are on the picture as it is shown: a JPEG whose EXIF says to turn it is turned
 * ([Media.upright]) before the model reads it.
 */
fun interface ObjectDetection : ModelCapability {

    /** What was found, in the order the model gave it; empty when it found nothing. */
    fun detectObjects(request: DetectionRequest): List<DetectedObject>
}

/**
 * @property image the picture, as a PNG, JPEG, GIF or BMP
 * @property model the model to use, or null for the provider's default
 * @property lookFor what to look for, such as `cup` or `keyboard`; empty to find every distinct object
 * @property kind instead of [lookFor], the kind of thing to find, in the plural, such as `foods` or `tools`: the model
 *   first names the things of that kind it sees, at most [MAX_LOOK_FOR], and then finds only those. Use it when the
 *   picture may hold any of many things: a model asked to find a thing by name tends to box something for it, even
 *   when it isn't there. Null to look for [lookFor], or for every distinct object.
 */
data class DetectionRequest @JvmOverloads constructor(
    val image: Media,
    val model: String? = null,
    val lookFor: List<String> = emptyList(),
    val kind: String? = null,
) {
    init {
        require(image.mimeType in PICTURES) { "Objects are found in a PNG, JPEG, GIF or BMP, not ${image.mimeType}" }
        require(lookFor.size <= MAX_LOOK_FOR) { "Look for at most $MAX_LOOK_FOR things at once, not ${lookFor.size}" }
        require(lookFor.none(String::isBlank)) { "What to look for can't be blank" }
        require(kind == null || kind.isNotBlank()) { "The kind of thing to find can't be blank" }
        require(kind == null || lookFor.isEmpty()) { "Look for named things or for a kind of thing, not both" }
    }

    companion object {
        /** The picture types every provider here can read. */
        @JvmField val PICTURES = setOf(Media.PNG, Media.JPEG, Media.GIF, Media.BMP)

        const val MAX_LOOK_FOR = 20

        /**
         * What to look for, from a list separated by commas such as an agent writes (`cup, keyboard`): each trimmed,
         * blanks and repeats left out, and at most [MAX_LOOK_FOR]. Empty for null or blank, which finds everything.
         */
        @JvmStatic
        fun lookingFor(commaSeparated: String?): List<String> =
            commaSeparated.orEmpty().split(',').map(String::trim).filter(String::isNotEmpty).distinct().take(MAX_LOOK_FOR)
    }
}

/**
 * One object found in a picture.
 *
 * @property label what it is, in the model's words
 * @property box where it is
 * @property score the model's confidence from 0 to 1, or null when it doesn't give one (a vision-language model doesn't)
 */
data class DetectedObject @JvmOverloads constructor(
    val label: String,
    val box: Box,
    val score: Double? = null,
) {
    init {
        require(label.isNotBlank()) { "An object needs a label" }
        require(score == null || score in 0.0..1.0) { "A score is from 0 to 1, not $score" }
    }

    companion object {
        private val SPACES = Regex("\\s+")
        private val PLURALS = listOf("s", "es")

        /**
         * Whether two labels name the same kind of thing, as models write them: in any case and spacing, and in the
         * singular or the plural (`carrot` and `Carrots`, `tomato` and `tomatoes`). Nothing else is the same:
         * `pepper` and `green pepper` are two kinds.
         */
        @JvmStatic
        fun sameKind(a: String, b: String): Boolean {
            val x = plain(a)
            val y = plain(b)
            return x == y || PLURALS.any { x == y + it || y == x + it }
        }

        /** A label as [sameKind] compares it: trimmed, each run of spaces as one, in lower case. */
        @JvmStatic
        fun plain(label: String): String = label.trim().replace(SPACES, " ").lowercase()
    }
}

/**
 * A rectangle in a picture, as fractions of its width and height from the top left corner, so it can be drawn over
 * the picture at any size.
 */
data class Box(val left: Double, val top: Double, val right: Double, val bottom: Double) {

    init {
        require(left in 0.0..1.0 && top in 0.0..1.0 && right in 0.0..1.0 && bottom in 0.0..1.0) {
            "A box is in fractions from 0 to 1, not ($left, $top, $right, $bottom)"
        }
        require(left < right && top < bottom) { "A box has a positive width and height, not ($left, $top, $right, $bottom)" }
    }
}

/**
 * The objects as an agent reads them: each label and where it is, in percent of the picture's width and height.
 * One line per object, so a model can count and refer to them.
 */
fun List<DetectedObject>.describe(): String =
    if (isEmpty()) "No objects found."
    else joinToString("\n") { found ->
        val box = found.box
        val score = found.score?.let { ", score %.2f".format(Locale.ROOT, it) } ?: ""
        "%s: left %d%%, top %d%%, right %d%%, bottom %d%%%s".format(
            Locale.ROOT, found.label, percent(box.left), percent(box.top), percent(box.right), percent(box.bottom), score,
        )
    }

private fun percent(fraction: Double) = Math.round(fraction * 100).toInt()

/**
 * Thrown when a capability's model can't run now, for a reason that a caller (or an agent) can act on:
 * it isn't loaded, or there isn't the memory to load it. Retrying the same call won't help until that changes.
 *
 * @property code the provider's reason, such as `model_not_loaded` or `insufficient_memory`
 * @property model the model that couldn't run, if known
 */
class CapabilityUnavailableException(
    val code: String,
    message: String,
    val model: String? = null,
) : RuntimeException(message)
