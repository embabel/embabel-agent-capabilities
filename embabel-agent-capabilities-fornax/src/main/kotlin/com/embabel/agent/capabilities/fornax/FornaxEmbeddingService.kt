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

import com.embabel.common.ai.model.EmbeddingService
import com.embabel.common.ai.model.EmbeddingServiceMetadata
import com.embabel.common.ai.model.PricingModel
import org.fornax4j.api.Embedder
import org.slf4j.LoggerFactory
import tools.jackson.databind.annotation.JsonSerialize
import java.time.Duration
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Embabel Agent's [EmbeddingService] over a Fornax4j [Embedder]: text embedded by a model Fornax4j runs, in-process
 * or on a Fornax4j Server. Its [name] is the model's id, its [provider] `fornax`, as for the other capabilities.
 *
 * [dimensions] are the length of the model's vectors. Fornax4j doesn't list them without running the model, so unless
 * they are given, they are learned from the first vector embedded, and read before any embed, they embed one text to
 * find out. Vectors of other lengths than those, or not one for each text, are refused as a [FornaxException]
 * ([FornaxException.UNEXPECTED_REPLY]), as dimensions given wrong would be.
 *
 * Fornax4j's errors are this library's ([FornaxErrors]): a model that can't run now is a
 * [com.embabel.agent.capabilities.CapabilityUnavailableException], any other a [FornaxException].
 *
 * Thread-safe, as the [Embedder] is: embeds run side by side. [close] refuses new embeds, with an
 * [IllegalStateException], waits for those already running, up to [CLOSE_WAIT], and then closes the [Embedder], if the
 * service owns it and it is [AutoCloseable]. A handle from [org.fornax4j.api.Fornax.embedder] isn't: it is a view onto
 * a model its `Fornax` loads, and unloads when it closes, so closing this service before its `Fornax` (as Spring does,
 * this depending on that) lets embeds finish before their model goes.
 */
@JsonSerialize(`as` = EmbeddingServiceMetadata::class)
class FornaxEmbeddingService internal constructor(
    private val embedder: Embedder,
    dimensions: Int?,
    private val owned: Boolean,
    private val closeWait: Duration,
) : EmbeddingService, AutoCloseable {

    /**
     * Over an [embedder] the caller keeps, and closes, if it is closeable: one from
     * [org.fornax4j.api.Fornax.embedder] is closed with its `Fornax`.
     *
     * @param dimensions the length of the model's vectors, if known: else learned from the first one
     */
    @JvmOverloads
    constructor(embedder: Embedder, dimensions: Int? = null) : this(embedder, dimensions, false, CLOSE_WAIT)

    init {
        require(dimensions == null || dimensions > 0) { "dimensions must be positive, not $dimensions" }
    }

    override val name: String = embedder.id()

    override val provider: String = FornaxCapabilities.PROVIDER

    /** Nothing per token: the models run on hardware the application has. */
    override val pricingModel: PricingModel = PricingModel.ALL_YOU_CAN_EAT

    @Volatile
    private var learned: Int? = dimensions

    override val dimensions: Int
        get() = learned ?: embed(PROBE).first().size

    private val lock = ReentrantLock()
    private val idle = lock.newCondition()
    private var closing = false
    private var inFlight = 0

    override fun embed(text: String): FloatArray = embed(listOf(text)).first()

    override fun embed(texts: List<String>): List<FloatArray> {
        lock.withLock {
            check(!closing) { "The Fornax4j embedding service for $name is closed" }
            inFlight++
        }
        try {
            if (texts.isEmpty()) return emptyList() // Fornax4j refuses none
            val vectors = FornaxErrors.calling { embedder.embed(texts) }.vectors().toList()
            if (vectors.size != texts.size) throw unexpected("$name embedded ${vectors.size} vectors for ${texts.size} texts")
            val dimensions = learned ?: vectors.first().size
            vectors.find { it.size != dimensions }?.let {
                throw unexpected("$name embedded a vector of ${it.size}, not of its $dimensions dimensions")
            }
            learned = dimensions
            return vectors
        } finally {
            lock.withLock {
                inFlight--
                if (inFlight == 0) idle.signalAll()
            }
        }
    }

    private fun unexpected(message: String) = FornaxException(0, FornaxException.UNEXPECTED_REPLY, message, null)

    /**
     * Refuses new embeds, waits up to [CLOSE_WAIT] for those running to finish, then closes the [Embedder] if the
     * service owns it and it is closeable. If embeds still run when the wait runs out, or the calling thread is
     * interrupted while it waits (the interrupt is kept), the [Embedder] is left open, with a warning, rather than
     * closed under a running call. New embeds are refused either way. Idempotent and thread-safe.
     */
    override fun close() {
        val drained = lock.withLock {
            if (closing) return
            closing = true
            awaitIdle()
        }
        if (!drained) {
            logger.warn(
                "The Fornax4j embedding service for {} still had embeds running when close stopped waiting (after up to {}); " +
                    "leaving its model open rather than closing it under a running call",
                name, closeWait,
            )
            return
        }
        if (owned) (embedder as? AutoCloseable)?.close()
    }

    /** Waits, holding [lock], until no embed is in flight, [closeWait] runs out, or the thread is interrupted. */
    private fun awaitIdle(): Boolean {
        var remaining = closeWait.toNanos()
        while (inFlight > 0 && remaining > 0) {
            try {
                remaining = idle.awaitNanos(remaining)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
        return inFlight == 0
    }

    override fun toString() = "FornaxEmbeddingService($name)"

    companion object {

        /**
         * How long [close] waits for embeds already running. An embed is one batch, which takes well under a second
         * on a GPU for a batch of passages, or a few seconds where the model has first to load: long enough for that,
         * and short enough not to hold up an application's shutdown, which waits for each bean closing in turn.
         */
        @JvmField
        val CLOSE_WAIT: Duration = Duration.ofSeconds(5)

        /** The text embedded to learn the dimensions when nothing has been embedded yet. */
        private val PROBE = listOf("dimensions")

        private val logger = LoggerFactory.getLogger(FornaxEmbeddingService::class.java)
    }
}
