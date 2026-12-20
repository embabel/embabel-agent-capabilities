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

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.fornax4j.api.HubAccessDeniedException
import org.fornax4j.api.ServerFailedException
import org.fornax4j.api.UnexpectedReplyException
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The errors the provider's tests don't reach through a stub server or the fake engine. */
class FornaxErrorsTest {

    private fun translated(e: Throwable) = FornaxErrors.translate(e) as FornaxException

    @Test
    fun `a gated or private model on Hugging Face says so`() {
        val e = translated(HubAccessDeniedException("gated", "org/model"))

        assertEquals(FornaxException.HUB_ACCESS_DENIED, e.code)
        assertEquals("gated", e.message)
    }

    @Test
    fun `a server answering something else says so`() {
        assertEquals(FornaxException.UNEXPECTED_REPLY, translated(UnexpectedReplyException("http://127.0.0.1:1", "sent HTML")).code)
    }

    @Test
    fun `a request refused as it is says so`() {
        val e = translated(IllegalArgumentException("not a size"))

        assertEquals(FornaxException.INVALID_REQUEST, e.code)
        assertEquals(0, e.status)
    }

    @Test
    fun `a server failure without its own words keeps its status and code`() {
        val e = translated(ServerFailedException("http://127.0.0.1:1", 502, null, null))

        assertEquals(502, e.status)
        assertEquals(null, e.code)
        assertEquals("http://127.0.0.1:1: HTTP 502", e.message)
    }

    @Test
    fun `a checked exception, as a failed download's cause, is a Fornax error with no code`() {
        val cause = java.io.IOException("disk gone")
        val e = translated(cause)

        assertEquals(null, e.code)
        assertSame(cause, e.cause)
    }

    @Test
    fun `a cancellation stays as it is`() {
        val cancelled = CancellationException()

        assertSame(cancelled, FornaxErrors.translate(cancelled))
    }

    @Test
    fun `an answer that comes to a thread interrupted by then is dropped, as cancelled, the interrupt kept`() {
        val answered = CompletableFuture.completedFuture("an image")

        try {
            assertThrows<CancellationException> {
                FornaxErrors.awaiting<String>("an image") { Thread.currentThread().interrupt(); answered }
            }
            assertTrue(Thread.currentThread().isInterrupted, "the interrupt was swallowed")
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `a thread interrupted before the call starts nothing, and is cancelled, the interrupt kept`() {
        var started = false

        try {
            Thread.currentThread().interrupt()
            assertThrows<CancellationException> {
                FornaxErrors.awaiting<String>("an image") { started = true; CompletableFuture.completedFuture("an image") }
            }
            assertTrue(Thread.currentThread().isInterrupted, "the interrupt was swallowed")
        } finally {
            Thread.interrupted()
        }
        assertFalse(started, "work was started for a thread interrupted already")
    }

    @Test
    fun `a failure waited for is translated, from the future's wrapper`() {
        val e = assertThrows<FornaxException> {
            FornaxErrors.awaiting<String>("an image") { CompletableFuture.failedFuture<String>(UnexpectedReplyException("http://127.0.0.1:1", "sent HTML")) }
        }

        assertEquals(FornaxException.UNEXPECTED_REPLY, e.code)
    }

    @Test
    fun `an error waited for is thrown as itself, as a blocking call's is, not as a Fornax error`() {
        val error = AssertionError("a native call broke")

        val e = assertThrows<AssertionError> {
            FornaxErrors.awaiting<String>("an image") { CompletableFuture.failedFuture<String>(error) }
        }

        assertSame(error, e)
    }

    @Test
    fun `a future cancelled elsewhere is a cancellation, the thread not interrupted`() {
        assertThrows<CancellationException> {
            FornaxErrors.awaiting<String>("an image") { CompletableFuture<String>().apply { cancel(true) } }
        }
        assertFalse(Thread.currentThread().isInterrupted)
    }
}
