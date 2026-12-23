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

import org.fornax4j.api.Capability
import org.fornax4j.api.Download
import org.fornax4j.api.DownloadProgress
import org.fornax4j.api.Embedder
import org.fornax4j.api.Embeddings
import org.fornax4j.api.FornaxConfig
import org.fornax4j.api.Image
import org.fornax4j.api.ImageMaker
import org.fornax4j.api.ImageRequest
import org.fornax4j.api.Model
import org.fornax4j.api.ModelInfo
import org.fornax4j.api.Progress
import org.fornax4j.api.Speaker
import org.fornax4j.api.Speech
import org.fornax4j.api.spi.LocalProvider
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.function.Consumer

/**
 * An in-process engine for tests, found as Fornax4j finds its own engines (`META-INF/services`): it draws images,
 * speaks and embeds, with the models [Companion.onDisk] lists, downloading others as [Companion.sizes] says, and throwing
 * [Companion.failure] from each call when it is set.
 */
class FakeEngine : LocalProvider {

    class Factory : LocalProvider.Factory {
        override fun create(config: FornaxConfig, shared: LocalProvider.Shared): LocalProvider = FakeEngine()
    }

    override fun capabilities(): Set<Capability> = setOf(Capability.IMAGE, Capability.SPEECH, Capability.EMBEDDING)

    override fun open(id: String): Model? {
        opened += id
        return if (id in sizes || id in onDisk) FakeModel(id) else null
    }

    override fun models(): List<ModelInfo> = onDisk.map { ModelInfo(it, setOf(Capability.IMAGE), ModelInfo.State.NOT_LOADED, 0, 1, sizes[it] ?: 1, false) }

    override fun download(id: String, progress: Consumer<DownloadProgress>): Download? {
        if (id in onDisk) return Download.done(ModelInfo(id, setOf(Capability.IMAGE)))
        val size = sizes[id] ?: return null
        downloaded += id
        progress.accept(DownloadProgress(id, 0, size))
        failure?.let { return Download(id, CompletableFuture.failedFuture(it), {}) }
        progress.accept(DownloadProgress(id, size, size))
        onDisk += id
        return Download.done(ModelInfo(id, setOf(Capability.IMAGE), ModelInfo.State.NOT_LOADED, 0, size, size, false))
    }

    override fun close() {}

    private class FakeModel(private val id: String) : ImageMaker, Speaker, Embedder {
        override fun id() = id
        override fun capabilities(): Set<Capability> = setOf(Capability.IMAGE, Capability.SPEECH, Capability.EMBEDDING)

        override fun generate(request: ImageRequest): List<Image> {
            calls += id
            failure?.let { throw it }
            return List(request.n()) { Image.of(StubServer.png(request.width(), request.height())) }
        }

        /** [generate]'s answer, or its failure, as a future; or, when [drawing] is set, that, after the call is counted. */
        override fun generateAsync(request: ImageRequest, progress: Consumer<Progress>): CompletableFuture<List<Image>> {
            drawing?.let { calls += id; return it }
            return try {
                CompletableFuture.completedFuture(generate(request))
            } catch (e: RuntimeException) {
                CompletableFuture.failedFuture(e)
            }
        }

        override fun speak(text: String, voice: String?, speed: Float): Speech {
            calls += id
            failure?.let { throw it }
            return Speech(FloatArray(2400), 24000)
        }

        /** A vector of 4 for each text: its length, then zeros. */
        override fun embed(texts: List<String>): Embeddings {
            calls += id
            failure?.let { throw it }
            return Embeddings(Array(texts.size) { floatArrayOf(texts[it].length.toFloat(), 0f, 0f, 0f) }, texts.size)
        }
    }

    companion object {
        /** The models on disk, by id. */
        val onDisk: MutableSet<String> = mutableSetOf()

        /** The models that can be downloaded, and their sizes. */
        val sizes: MutableMap<String, Long> = mutableMapOf()

        /** The models downloaded, in order. */
        val downloaded: MutableList<String> = CopyOnWriteArrayList()

        /** The models opened, in order. */
        val opened: MutableList<String> = CopyOnWriteArrayList()

        /** The models called, in order. */
        val calls: MutableList<String> = CopyOnWriteArrayList()

        /** What each call throws, when set. */
        @Volatile var failure: RuntimeException? = null

        /** A drawing under way, which each image call answers with when set: done, or cancelled, by whoever holds it. */
        @Volatile var drawing: CompletableFuture<List<Image>>? = null

        fun reset() {
            onDisk.clear()
            sizes.clear()
            downloaded.clear()
            opened.clear()
            calls.clear()
            failure = null
            drawing = null
        }
    }
}
