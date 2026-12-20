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

import com.embabel.agent.capabilities.ImageRequest
import com.embabel.agent.capabilities.Media
import com.embabel.agent.capabilities.fornax.StubServer.Companion.JSON
import org.fornax4j.api.Fornax
import org.fornax4j.api.FornaxConfig
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.io.OutputStream
import java.util.Base64
import java.util.concurrent.CancellationException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A picture stopped part-way on a Fornax4j Server: against a stub that streams its drawing as Fornax4j Server 0.4.4
 * does, slowly, and notes when its client hangs up. The server stops drawing at its next write after that.
 */
class FornaxImageCancelTest {

    private val server = StubServer()
    private val opened = mutableListOf<Fornax>()

    /** What the stub has streamed, in order: `step N`, `image`, `done`. */
    private val streamed = CopyOnWriteArrayList<String>()

    @AfterEach
    fun stop() {
        opened.forEach(Fornax::close)
        server.close()
    }

    private fun capabilities(): FornaxCapabilities {
        server.model("flux2-klein", "image")
        val fornax = Fornax.open(FornaxConfig.builder().server(server.url).build()).also(opened::add)
        return FornaxCapabilities(fornax, server.url)
    }

    /**
     * Draws as Fornax4j Server streams a drawing: nothing for [loadMillis] (the model loading), then a progress comment
     * after each of [steps] steps [stepMillis] apart, then each of [images] as an `image_generation.completed` event, then
     * keep-alive comments for [holdMillis], then `[DONE]`.
     */
    private fun drawing(steps: Int, stepMillis: Long, loadMillis: Long = 0, holdMillis: Long = 0, images: List<ByteArray> = listOf(StubServer.png())) {
        server.answers["/v1/images/generations"] = {
            StubServer.Answer(200, "text/event-stream", ByteArray(0), write = { out ->
                Thread.sleep(loadMillis)
                for (step in 1..steps) {
                    Thread.sleep(stepMillis)
                    send(out, ": fornax progress {\"progress\":$step,\"total\":$steps,\"message\":\"Step $step of $steps\"}\n\n", "step $step")
                }
                for (png in images) {
                    val event = mapOf("type" to "image_generation.completed", "b64_json" to Base64.getEncoder().encodeToString(png))
                    send(out, "data: ${JSON.writeValueAsString(event)}\n\n", "image")
                }
                val until = System.nanoTime() + holdMillis * 1_000_000
                while (System.nanoTime() < until) {
                    Thread.sleep(20)
                    send(out, ": keep-alive\n\n", null)
                }
                send(out, "data: [DONE]\n\n", "done")
            })
        }
    }

    private fun send(out: OutputStream, text: String, what: String?) {
        out.write(text.toByteArray())
        out.flush()
        what?.let(streamed::add)
    }

    /** A call to [generateImages][FornaxCapabilities.generateImages] on a thread of its own, to be interrupted. */
    private class Call(capabilities: FornaxCapabilities, request: ImageRequest, interruptedFirst: Boolean = false) {
        @Volatile var images: List<Media>? = null
        @Volatile var failure: Throwable? = null
        @Volatile var interruptKept = false
        @Volatile var endedAt = 0L

        private val thread = Thread {
            if (interruptedFirst) Thread.currentThread().interrupt()
            try {
                images = capabilities.generateImages(request)
            } catch (e: Throwable) {
                failure = e
            }
            endedAt = System.nanoTime()
            interruptKept = Thread.currentThread().isInterrupted
        }.apply { start() }

        /** Interrupts the call, and says when. */
        fun interrupt(): Long = System.nanoTime().also { thread.interrupt() }

        fun join(): Call {
            thread.join(10_000)
            check(!thread.isAlive) { "the call didn't end" }
            return this
        }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val until = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            check(System.nanoTime() < until) { "waited 10 s for $what" }
            Thread.sleep(5)
        }
    }

    private fun millis(from: Long, to: Long) = (to - from) / 1_000_000

    @Test
    fun `a picture interrupted part-way fails as cancelled at once, keeps the interrupt, and hangs up so the server stops`() {
        drawing(steps = 100, stepMillis = 50)
        val call = Call(capabilities(), ImageRequest("a kiln", model = "flux2-klein", steps = 100))
        waitFor("step 3") { "step 3" in streamed }

        val interrupted = call.interrupt()
        call.join()

        assertIs<CancellationException>(call.failure, call.failure?.stackTraceToString())
        assertTrue(call.interruptKept, "the interrupt was swallowed")
        assertNull(call.images)
        assertTrue(millis(interrupted, call.endedAt) < 1_000, "the call took ${millis(interrupted, call.endedAt)} ms to end")
        waitFor("the server to find its client gone") { server.hungUp.isNotEmpty() }
        assertTrue(millis(interrupted, server.hungUp.single()) < 2_000, "the server drew on ${millis(interrupted, server.hungUp.single())} ms")
        assertFalse("image" in streamed, "the server drew to the end")
        assertTrue(streamed.size < 50, "the server drew on to ${streamed.last()}")
    }

    @Test
    fun `a picture interrupted before its first step fails as cancelled at once, and hangs up`() {
        drawing(steps = 20, stepMillis = 50, loadMillis = 600)
        val call = Call(capabilities(), ImageRequest("a kiln", model = "flux2-klein"))
        waitFor("the request") { server.to("/v1/images/generations").isNotEmpty() }
        Thread.sleep(100)

        val interrupted = call.interrupt()
        call.join()

        assertIs<CancellationException>(call.failure)
        assertTrue(call.interruptKept, "the interrupt was swallowed")
        assertTrue(millis(interrupted, call.endedAt) < 400, "the call waited ${millis(interrupted, call.endedAt)} ms for the model to load")
        waitFor("the server to find its client gone") { server.hungUp.isNotEmpty() }
        assertFalse("image" in streamed, "the server drew to the end")
        assertTrue(streamed.size <= 2, "the server drew on to ${streamed.lastOrNull()}")
    }

    @Test
    fun `a picture interrupted once its image has come, before the reply ends, returns no images, as the cancel wins`() {
        drawing(steps = 3, stepMillis = 20, holdMillis = 5_000)
        val call = Call(capabilities(), ImageRequest("a kiln", model = "flux2-klein"))
        waitFor("the image") { "image" in streamed }
        Thread.sleep(100)

        call.interrupt()
        call.join()

        assertIs<CancellationException>(call.failure)
        assertTrue(call.interruptKept, "the interrupt was swallowed")
        assertNull(call.images)
        waitFor("the server to find its client gone") { server.hungUp.isNotEmpty() }
        assertFalse("done" in streamed, "the reply was read to its end")
    }

    @Test
    fun `a thread interrupted before the call asks for no picture`() {
        drawing(steps = 3, stepMillis = 20)
        val capabilities = capabilities()

        val call = Call(capabilities, ImageRequest("a kiln", model = "flux2-klein"), interruptedFirst = true).join()

        assertIs<CancellationException>(call.failure)
        assertTrue(call.interruptKept, "the interrupt was swallowed")
        assertTrue(server.to("/v1/images/generations").isEmpty(), "a picture was asked for")
    }

    @Test
    fun `a streamed drawing returns its images in order, as a whole reply's were`() {
        val first = StubServer.png(4, 2)
        val second = StubServer.png(8, 4)
        drawing(steps = 4, stepMillis = 10, images = listOf(first, second))

        val images = capabilities().generateImages(ImageRequest("a kiln", model = "flux2-klein", count = 2, steps = 4))

        assertEquals(listOf(Media.png(first), Media.png(second)), images)
        assertEquals(listOf("step 1", "step 2", "step 3", "step 4", "image", "image", "done"), streamed)
        val sent = JSON.readTree(server.to("/v1/images/generations").single().body)
        assertTrue(sent["stream"].asBoolean(), "the drawing wasn't asked to stream, so it couldn't be stopped")
        assertEquals(2, sent["n"].asInt())
        assertTrue(server.hungUp.isEmpty())
    }

    @Test
    fun `a model that fails part-way through a streamed drawing is a Fornax error`() {
        server.answers["/v1/images/generations"] = {
            StubServer.Answer(200, "text/event-stream", ByteArray(0), write = { out ->
                send(out, ": fornax progress {\"progress\":1,\"total\":4,\"message\":\"Step 1 of 4\"}\n\n", "step 1")
                val error = mapOf("error" to mapOf("message" to "a computation in the model failed part-way", "type" to "server_error", "code" to "model_failed"))
                send(out, "data: ${JSON.writeValueAsString(error)}\n\n", "error")
            })
        }

        val call = Call(capabilities(), ImageRequest("a kiln", model = "flux2-klein")).join()

        val failure = assertIs<FornaxException>(call.failure)
        assertEquals(FornaxException.MODEL_FAILED, failure.code)
        assertFalse(call.interruptKept)
    }
}
