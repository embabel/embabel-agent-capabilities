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

import com.embabel.agent.capabilities.CapabilityUnavailableException
import com.embabel.common.ai.model.PricingModel
import org.fornax4j.api.Capability
import org.fornax4j.api.Embedder
import org.fornax4j.api.Embeddings
import org.fornax4j.api.ModelFailedException
import org.fornax4j.api.NoRoomException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FornaxEmbeddingServiceTest {

    /**
     * An [Embedder] whose vector for a text is `[length, index, 0]`, counting each call and each close. With [release]
     * set, a call counts [started] down and then blocks until [release] is counted down, so a test can close the
     * service under a running embed; with [failure] set, a call throws it.
     */
    private class FakeEmbedder(
        private val id: String = "bge-m3",
        private val started: CountDownLatch? = null,
        private val release: CountDownLatch? = null,
        @Volatile var failure: RuntimeException? = null,
    ) : Embedder, AutoCloseable {
        val calls = CopyOnWriteArrayList<List<String>>()
        val closes = AtomicInteger()

        override fun id() = id
        override fun capabilities(): Set<Capability> = setOf(Capability.EMBEDDING)

        override fun embed(texts: List<String>): Embeddings {
            calls += texts
            started?.countDown()
            release?.await()
            failure?.let { throw it }
            return Embeddings(Array(texts.size) { floatArrayOf(texts[it].length.toFloat(), it.toFloat(), 0f) }, texts.size)
        }

        override fun close() {
            closes.incrementAndGet()
        }
    }

    private fun service(
        embedder: Embedder,
        dimensions: Int? = null,
        owned: Boolean = true,
        closeWait: Duration = FornaxEmbeddingService.CLOSE_WAIT,
    ) = FornaxEmbeddingService(embedder, dimensions, owned, closeWait)

    private fun startEmbed(service: FornaxEmbeddingService): CompletableFuture<FloatArray> =
        CompletableFuture.supplyAsync { service.embed("hello") }

    /**
     * Waits until [thread] is parked with a timeout: here, `close` waiting for a running embed. A fixed sleep could let
     * the test go on before close has started waiting.
     */
    private fun awaitTimedWaiting(thread: Thread) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (thread.state != Thread.State.TIMED_WAITING) {
            assertTrue(System.nanoTime() < deadline, "close did not start waiting (state ${thread.state})")
            Thread.sleep(10)
        }
    }

    @Test
    fun `embeds pass through to the embedder, with its name, the provider and the dimensions`() {
        val embedder = FakeEmbedder()
        val service = service(embedder)

        assertContentEquals(floatArrayOf(5f, 0f, 0f), service.embed("hello"))
        val batch = service.embed(listOf("a", "bb"))
        assertEquals(2, batch.size)
        assertContentEquals(floatArrayOf(1f, 0f, 0f), batch[0])
        assertContentEquals(floatArrayOf(2f, 1f, 0f), batch[1])
        assertEquals(listOf(listOf("hello"), listOf("a", "bb")), embedder.calls)
        assertEquals(3, service.dimensions)
        assertEquals("bge-m3", service.name)
        assertEquals("fornax", service.provider)
        assertEquals(FornaxCapabilities.PROVIDER, service.provider)
        assertSame(PricingModel.ALL_YOU_CAN_EAT, service.pricingModel)
    }

    @Test
    fun `dimensions given are not asked of the model`() {
        val embedder = FakeEmbedder()
        assertEquals(1024, service(embedder, dimensions = 1024).dimensions)
        assertTrue(embedder.calls.isEmpty())
    }

    @Test
    fun `dimensions given must be positive`() {
        assertThrows<IllegalArgumentException> { FornaxEmbeddingService(FakeEmbedder(), 0) }
    }

    @Test
    fun `dimensions not given are learned from the first vector, once`() {
        val embedder = FakeEmbedder()
        val service = service(embedder)
        assertEquals(3, service.dimensions)
        assertEquals(3, service.dimensions)
        assertEquals(1, embedder.calls.size)
        service.embed("x")
        assertEquals(2, embedder.calls.size)
    }

    @Test
    fun `a failed dimensions probe is not remembered, so the next read asks again`() {
        val embedder = FakeEmbedder(failure = ModelFailedException("the GPU stopped"))
        val service = service(embedder)
        assertThrows<FornaxException> { service.dimensions }

        embedder.failure = null
        assertEquals(3, service.dimensions)
        assertEquals(2, embedder.calls.size)
    }

    /** An [Embedder] answering every call with [vectors], whatever the texts. */
    private fun answering(vararg vectors: FloatArray) = object : Embedder {
        override fun id() = "bge-m3"
        override fun capabilities(): Set<Capability> = setOf(Capability.EMBEDDING)
        override fun embed(texts: List<String>) = Embeddings(arrayOf(*vectors), texts.size)
    }

    @Test
    fun `vectors not of the dimensions given are refused, not passed on as if they fit`() {
        val service = service(answering(floatArrayOf(1f, 2f, 3f)), dimensions = 1024)
        val e = assertThrows<FornaxException> { service.embed("hello") }
        assertEquals(FornaxException.UNEXPECTED_REPLY, e.code)
        assertEquals("bge-m3 embedded a vector of 3, not of its 1024 dimensions", e.message)
        assertEquals(1024, service.dimensions)
    }

    @Test
    fun `vectors of different lengths in one batch are refused`() {
        val service = service(answering(floatArrayOf(1f, 2f, 3f), floatArrayOf(1f, 2f)))
        val e = assertThrows<FornaxException> { service.embed(listOf("a", "b")) }
        assertEquals(FornaxException.UNEXPECTED_REPLY, e.code)
    }

    @Test
    fun `a vector count not matching the texts is refused, and one text with none is not a NoSuchElementException`() {
        val many = assertThrows<FornaxException> { service(answering(floatArrayOf(1f), floatArrayOf(2f))).embed("hello") }
        assertEquals(FornaxException.UNEXPECTED_REPLY, many.code)
        assertEquals("bge-m3 embedded 2 vectors for 1 texts", many.message)

        val none = assertThrows<FornaxException> { service(answering()).embed("hello") }
        assertEquals(FornaxException.UNEXPECTED_REPLY, none.code)
    }

    @Test
    fun `no texts embed nothing and ask nothing of the model`() {
        val embedder = FakeEmbedder()
        assertEquals(emptyList(), service(embedder).embed(emptyList()))
        assertTrue(embedder.calls.isEmpty())
    }

    @Test
    fun `Fornax4j's errors are this library's`() {
        val embedder = FakeEmbedder(failure = ModelFailedException("the GPU stopped"))
        val failed = assertThrows<FornaxException> { service(embedder).embed("hello") }
        assertEquals(FornaxException.MODEL_FAILED, failed.code)

        embedder.failure = NoRoomException("no room for bge-m3", "bge-m3", 2L shl 30, 1L shl 30, emptyList())
        val unavailable = assertThrows<CapabilityUnavailableException> { service(embedder).embed("hello") }
        assertEquals(FornaxErrors.INSUFFICIENT_MEMORY, unavailable.code)
    }

    @Test
    fun `close waits for an embed in flight, then closes the embedder`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val embedder = FakeEmbedder(started = started, release = release)
        val service = service(embedder, closeWait = Duration.ofSeconds(10))
        val embed = startEmbed(service)
        assertTrue(started.await(5, TimeUnit.SECONDS), "embed did not reach the embedder")

        val close = Thread { service.close() }.apply { start() }
        awaitTimedWaiting(close)
        assertEquals(0, embedder.closes.get())
        // an embed started while close waits is refused, rather than holding close up
        assertThrows<IllegalStateException> { service.embed("late") }

        release.countDown()
        assertContentEquals(floatArrayOf(5f, 0f, 0f), embed.get(5, TimeUnit.SECONDS))
        close.join(5_000)
        assertFalse(close.isAlive, "close did not return after the embed finished")
        assertEquals(1, embedder.closes.get())
        assertEquals(1, embedder.calls.size)
    }

    @Test
    fun `an embed after close is refused, before the model is asked`() {
        val embedder = FakeEmbedder()
        val service = service(embedder)
        service.close()

        val single = assertThrows<IllegalStateException> { service.embed("hello") }
        assertEquals("The Fornax4j embedding service for bge-m3 is closed", single.message)
        assertThrows<IllegalStateException> { service.embed(listOf("a", "b")) }
        assertThrows<IllegalStateException> { service.embed(emptyList()) }
        assertThrows<IllegalStateException> { service.dimensions }
        assertTrue(embedder.calls.isEmpty())
    }

    @Test
    fun `close gives up after its bound and leaves the embedder open`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val embedder = FakeEmbedder(started = started, release = release)
        val bound = Duration.ofMillis(300)
        val service = service(embedder, closeWait = bound)
        val embed = startEmbed(service)
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS), "embed did not reach the embedder")
            val start = System.nanoTime()
            service.close()
            val elapsed = Duration.ofNanos(System.nanoTime() - start)
            assertTrue(elapsed >= bound.minusMillis(50), "close returned after $elapsed, before the bound")
            assertTrue(elapsed < Duration.ofSeconds(3), "close took $elapsed, far past the bound")
            assertEquals(0, embedder.closes.get())
        } finally {
            release.countDown()
        }
        embed.get(5, TimeUnit.SECONDS)
        // the late embed finishing doesn't close it either
        assertEquals(0, embedder.closes.get())
        assertThrows<IllegalStateException> { service.embed("again") }
    }

    @Test
    fun `a second close does nothing`() {
        val embedder = FakeEmbedder()
        val service = service(embedder)
        service.close()
        service.close()
        assertEquals(1, embedder.closes.get())
    }

    @Test
    fun `close interrupted while it waits leaves the embedder open and keeps the interrupt`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val embedder = FakeEmbedder(started = started, release = release)
        val service = service(embedder, closeWait = Duration.ofSeconds(10))
        val embed = startEmbed(service)
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS), "embed did not reach the embedder")
            val interruptKept = CompletableFuture<Boolean>()
            val closer = Thread {
                service.close()
                interruptKept.complete(Thread.currentThread().isInterrupted)
            }
            closer.start()
            awaitTimedWaiting(closer)
            closer.interrupt()
            assertTrue(interruptKept.get(5, TimeUnit.SECONDS), "the interrupt was lost")
            assertEquals(0, embedder.closes.get())
            assertThrows<IllegalStateException> { service.embed("after") }
        } finally {
            release.countDown()
        }
        embed.get(5, TimeUnit.SECONDS)
        assertEquals(0, embedder.closes.get())
    }

    @Test
    fun `an embed that throws is no longer counted as in flight`() {
        val embedder = FakeEmbedder(failure = ModelFailedException("the GPU stopped"))
        val service = service(embedder, closeWait = Duration.ofSeconds(10))
        assertThrows<FornaxException> { service.embed("hello") }

        val start = System.nanoTime()
        service.close()
        assertTrue(Duration.ofNanos(System.nanoTime() - start) < Duration.ofSeconds(2), "close waited for an embed that had failed")
        assertEquals(1, embedder.closes.get())
    }

    @Test
    fun `an embedder the service doesn't own is left open, as its Fornax closes it`() {
        val embedder = FakeEmbedder()
        val service = service(embedder, owned = false)
        service.embed("hello")
        service.close()
        assertEquals(0, embedder.closes.get())
        assertThrows<IllegalStateException> { service.embed("hello") }
    }

    @Test
    fun `the public constructor doesn't own the embedder, as Fornax4j's handles are its Fornax's`() {
        val embedder = FakeEmbedder()
        FornaxEmbeddingService(embedder).close()
        assertEquals(0, embedder.closes.get())
    }
}
