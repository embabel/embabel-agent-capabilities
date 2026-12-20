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

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem

/**
 * A stand-in for a Fornax4j Server, answering the routes `fornax-api`'s server client calls: `GET /v1/models` and
 * `/v1/models/{id}` from [models], and each other route from [answers], by its path. A route with no answer is a 404.
 */
class StubServer : AutoCloseable {

    data class Seen(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray) {
        val text: String get() = String(body, Charsets.ISO_8859_1)
    }

    /**
     * An answer: its status, content type and body. With a [stallMillis], the body is sent as far as it goes and the
     * reply then stays open that long, without a byte: a server that stalls mid-reply. With a [write], the body is
     * what that writes, sent as it goes (chunked), after the [body]: a reply streamed while the work is done. A write
     * that fails is the client hanging up, and is [hungUp].
     */
    data class Answer(
        val status: Int,
        val type: String,
        val body: ByteArray,
        val stallMillis: Long = 0,
        val write: ((OutputStream) -> Unit)? = null,
    )

    /** Each model the server lists, as its JSON listing: by its id. */
    val models: MutableMap<String, String> = linkedMapOf()

    /** The answer to each route, by path, made afresh for each request. */
    val answers: MutableMap<String, (Seen) -> Answer> = mutableMapOf()

    /** Every request, in the order they came. */
    val seen: MutableList<Seen> = CopyOnWriteArrayList()

    /** When ([System.nanoTime]) each streamed reply found its client gone: a write that failed. */
    val hungUp: MutableList<Long> = CopyOnWriteArrayList()

    /** A thread for each request, so that a streamed reply holds up no other. */
    private val threads = Executors.newCachedThreadPool()

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange -> exchange.use(::answer) }
        executor = threads
        start()
    }

    val url: URI get() = URI.create("http://127.0.0.1:${server.address.port}")

    /** The requests to [path], other than for the model's listing. */
    fun to(path: String) = seen.filter { it.path == path }

    /** Lists a model with these capabilities, in this state. */
    fun model(id: String, vararg capabilities: String, state: String = "loaded", kind: String? = null) {
        models[id] = JSON.writeValueAsString(
            mapOf("id" to id, "capabilities" to capabilities.toList(), "state" to mapOf("status" to state)) +
                (kind?.let { mapOf("kind" to it) } ?: emptyMap())
        )
    }

    fun json(path: String, status: Int = 200, body: () -> String) {
        answers[path] = { Answer(status, "application/json", body().toByteArray()) }
    }

    /** Answers chat completions as a stream of server-sent events, each reply the next of [contents]. */
    fun chats(vararg contents: String) {
        val next = contents.iterator()
        answers["/v1/chat/completions"] = { Answer(200, "text/event-stream", stream(next.next()).toByteArray()) }
    }

    /** An error answer, in Fornax4j Server's shape, with [extra] fields beside the error. */
    fun error(path: String, status: Int, code: String?, message: String, param: String? = null, extra: Map<String, Any> = emptyMap()) {
        answers[path] = {
            Answer(status, "application/json", JSON.writeValueAsBytes(
                mapOf("error" to mapOf("message" to message, "type" to "invalid_request_error", "param" to param, "code" to code)) + extra
            ))
        }
    }

    override fun close() {
        server.stop(0)
        threads.shutdownNow()
    }

    private fun answer(exchange: HttpExchange) {
        val request = Seen(
            exchange.requestMethod, exchange.requestURI.path,
            exchange.requestHeaders.mapValues { it.value.first() }.mapKeys { it.key.lowercase() },
            exchange.requestBody.readAllBytes(),
        )
        seen += request
        val path = request.path
        val answer = answers[path]?.invoke(request) ?: when {
            path == "/v1/models" -> Answer(200, "application/json", """{"object": "list", "data": [${models.values.joinToString()}]}""".toByteArray())
            path.startsWith("/v1/models/") && path.removePrefix("/v1/models/") in models ->
                Answer(200, "application/json", models.getValue(path.removePrefix("/v1/models/")).toByteArray())
            path.startsWith("/v1/models/") -> Answer(404, "application/json",
                """{"error": {"message": "no model ${path.removePrefix("/v1/models/")}", "type": "invalid_request_error", "code": "model_not_found"}}""".toByteArray())
            else -> Answer(404, "application/json", """{"error": {"message": "no route $path", "code": "not_found"}}""".toByteArray())
        }
        exchange.responseHeaders.add("Content-Type", answer.type)
        answer.write?.let { write ->
            exchange.sendResponseHeaders(answer.status, 0)
            try {
                exchange.responseBody.write(answer.body)
                write(exchange.responseBody)
            } catch (_: IOException) {
                hungUp += System.nanoTime()
            }
            return
        }
        exchange.sendResponseHeaders(answer.status, if (answer.stallMillis > 0) 0 else answer.body.size.toLong())
        exchange.responseBody.write(answer.body)
        if (answer.stallMillis > 0) {
            exchange.responseBody.flush()
            Thread.sleep(answer.stallMillis)
        }
    }

    companion object {
        val JSON = jacksonObjectMapper()

        /** A chat reply as a stream of chunks, as a Fornax4j Server streams one. */
        fun stream(content: String): String =
            "data: " + JSON.writeValueAsString(mapOf("choices" to listOf(mapOf("index" to 0, "delta" to mapOf("role" to "assistant", "content" to content))))) + "\n\n" +
                "data: " + JSON.writeValueAsString(mapOf("choices" to listOf(mapOf("index" to 0, "delta" to emptyMap<String, Any>(), "finish_reason" to "stop")))) + "\n\n" +
                "data: [DONE]\n\n"

        /** A PNG [width] by [height]. */
        fun png(width: Int = 4, height: Int = 2): ByteArray =
            ByteArrayOutputStream().also { ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()

        /** [frames] of 16-bit audio at [rate], each sample [value], as a WAV. */
        fun wav(frames: Int = 8000, rate: Float = 8000f, channels: Int = 1, value: Short = 0): ByteArray {
            val bytes = ByteArray(frames * channels * 2)
            for (i in 0 until frames * channels) {
                bytes[2 * i] = value.toInt().toByte()
                bytes[2 * i + 1] = (value.toInt() shr 8).toByte()
            }
            return ByteArrayOutputStream().also {
                AudioSystem.write(AudioInputStream(ByteArrayInputStream(bytes), AudioFormat(rate, 16, channels, true, false), frames.toLong()), AudioFileFormat.Type.WAVE, it)
            }.toByteArray()
        }
    }
}
