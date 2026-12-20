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
import org.fornax4j.api.HubAccessDeniedException
import org.fornax4j.api.ModelFailedException
import org.fornax4j.api.ModelRefusedException
import org.fornax4j.api.NoDiskSpaceException
import org.fornax4j.api.NoRoomException
import org.fornax4j.api.NotLoadedException
import org.fornax4j.api.ServerFailedException
import org.fornax4j.api.ServerRefusedException
import org.fornax4j.api.ServerUnreachableException
import org.fornax4j.api.UnexpectedReplyException
import org.fornax4j.api.UnknownModelException
import org.fornax4j.api.UnsupportedCapabilityException
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future

/**
 * Fornax4j's exceptions as this library's, in one place, the same in-process and from a Fornax4j Server: a model that
 * can't run now is a [CapabilityUnavailableException], with the code a Fornax4j Server gives it; any other error from
 * Fornax4j is a [FornaxException], with Fornax4j's own as its cause. A cancellation or an interruption stays as it is.
 */
internal object FornaxErrors {

    /** Not loaded, on a server that loads models only when told to. */
    const val MODEL_NOT_LOADED = "model_not_loaded"

    /** Not the memory free to load the model. */
    const val INSUFFICIENT_MEMORY = "insufficient_memory"

    /** Not the disk free to download the model. */
    const val INSUFFICIENT_DISK = "insufficient_disk"

    /** [call]'s answer, or its exception [translate]d. */
    inline fun <T> calling(call: () -> T): T =
        try {
            call()
        } catch (e: RuntimeException) {
            throw translate(e)
        }

    /**
     * The answer of the future [start] gives, waited for on the calling thread, its failure [translate]d. A thread
     * interrupted before the call, while it waits, or by the time the answer comes fails with a [CancellationException]
     * naming [what], its interrupt kept: the future is cancelled, which stops the work at its next step (in-process, or
     * on a Fornax4j Server that streams it), and nothing is started for a thread interrupted already. So an interrupted
     * call never answers, even when its answer had just come; a failure that came first is thrown as itself. A future
     * cancelled elsewhere is a [CancellationException] too. An [Error] is thrown as it is, as [calling] leaves one.
     */
    fun <T> awaiting(what: String, start: () -> Future<T>): T {
        if (Thread.currentThread().isInterrupted) throw interrupted(what)
        val future = calling(start)
        try {
            val answer = future.get()
            if (!Thread.currentThread().isInterrupted) return answer
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: ExecutionException) {
            val cause = e.cause ?: e
            throw cause as? Error ?: translate(cause)
        }
        future.cancel(true)
        throw interrupted(what)
    }

    private fun interrupted(what: String) = CancellationException("Interrupted while waiting for $what")

    fun translate(e: Throwable): RuntimeException = when (e) {
        is CapabilityUnavailableException, is FornaxException, is CancellationException -> e as RuntimeException
        is NotLoadedException -> CapabilityUnavailableException(MODEL_NOT_LOADED, e.message.orEmpty(), e.model())
        is NoRoomException -> CapabilityUnavailableException(INSUFFICIENT_MEMORY, e.message.orEmpty(), e.model())
        is NoDiskSpaceException -> CapabilityUnavailableException(INSUFFICIENT_DISK, e.message.orEmpty(), e.model())
        is ModelFailedException -> failure(e, FornaxException.MODEL_FAILED)
        is UnknownModelException -> failure(e, FornaxException.MODEL_NOT_FOUND, param = "model")
        is ModelRefusedException, is UnsupportedCapabilityException -> failure(e, FornaxException.MODEL_REFUSED, param = "model")
        is HubAccessDeniedException -> failure(e, FornaxException.HUB_ACCESS_DENIED)
        is UnexpectedReplyException -> failure(e, FornaxException.UNEXPECTED_REPLY)
        is ServerUnreachableException -> failure(e, FornaxException.SERVER_UNREACHABLE)
        is ServerRefusedException -> failure(e, FornaxException.SERVER_REFUSED, e.status())
        is ServerFailedException -> FornaxException(e.status(), e.code(), e.serverMessage() ?: e.message.orEmpty(), null, e)
        is IllegalArgumentException -> failure(e, FornaxException.INVALID_REQUEST)
        is RuntimeException -> failure(e, null)
        else -> failure(e, null)
    }

    private fun failure(e: Throwable, code: String?, status: Int = 0, param: String? = null) =
        FornaxException(status, code, e.message ?: e.javaClass.simpleName, param, e)
}
