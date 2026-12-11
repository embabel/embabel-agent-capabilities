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

import org.liberationdata.fornax.api.Capability
import org.liberationdata.fornax.api.Download
import org.liberationdata.fornax.api.DownloadProgress
import org.liberationdata.fornax.api.FornaxConfig
import org.liberationdata.fornax.api.Image
import org.liberationdata.fornax.api.ImageMaker
import org.liberationdata.fornax.api.ImageRequest
import org.liberationdata.fornax.api.Model
import org.liberationdata.fornax.api.ModelInfo
import org.liberationdata.fornax.api.Speaker
import org.liberationdata.fornax.api.Speech
import org.liberationdata.fornax.api.spi.LocalProvider
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.function.Consumer

/**
 * An in-process engine for tests, found as Fornax4j finds its own engines (`META-INF/services`): it draws images and
 * speaks, with the models [Companion.onDisk] lists, downloading others as [Companion.sizes] says, and throwing
 * [Companion.failure] from each call when it is set.
 */
class FakeEngine : LocalProvider {

    class Factory : LocalProvider.Factory {
        override fun create(config: FornaxConfig, shared: LocalProvider.Shared): LocalProvider = FakeEngine()
    }

    override fun capabilities(): Set<Capability> = setOf(Capability.IMAGE, Capability.SPEECH)

    override fun open(id: String): Model? = if (id in sizes || id in onDisk) FakeModel(id) else null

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

    private class FakeModel(private val id: String) : ImageMaker, Speaker {
        override fun id() = id
        override fun capabilities(): Set<Capability> = setOf(Capability.IMAGE, Capability.SPEECH)

        override fun generate(request: ImageRequest): List<Image> {
            calls += id
            failure?.let { throw it }
            return List(request.n()) { Image.of(StubServer.png(request.width(), request.height())) }
        }

        override fun generateAsync(request: ImageRequest): CompletableFuture<List<Image>> = CompletableFuture.completedFuture(generate(request))

        override fun speak(text: String, voice: String?, speed: Float): Speech {
            calls += id
            failure?.let { throw it }
            return Speech(FloatArray(2400), 24000)
        }
    }

    companion object {
        /** The models on disk, by id. */
        val onDisk: MutableSet<String> = mutableSetOf()

        /** The models that can be downloaded, and their sizes. */
        val sizes: MutableMap<String, Long> = mutableMapOf()

        /** The models downloaded, in order. */
        val downloaded: MutableList<String> = CopyOnWriteArrayList()

        /** The models called, in order. */
        val calls: MutableList<String> = CopyOnWriteArrayList()

        /** What each call throws, when set. */
        @Volatile var failure: RuntimeException? = null

        fun reset() {
            onDisk.clear()
            sizes.clear()
            downloaded.clear()
            calls.clear()
            failure = null
        }
    }
}
