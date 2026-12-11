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
package com.embabel.sample.fridgetotable

import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID

/** The app's HTTP API as a page uses it: start a run, read its events, fetch its media. */
class RunClient(private val base: String, private val timeout: Duration = Duration.ofSeconds(30)) {

    /** One server-sent event: its name and its data. */
    data class Event(val name: String, val json: JsonNode)

    private val http = HttpClient.newHttpClient()
    private val json = jacksonObjectMapper()

    /** Starts a run and answers its id. [more] are photos after the first, each sent as another `photo` part. */
    fun start(
        photo: Pair<ByteArray, String>,
        voice: Pair<ByteArray, String>? = null,
        request: String? = null,
        more: List<Pair<ByteArray, String>> = emptyList(),
    ): String {
        val response = post(listOf(photo) + more, voice, request)
        check(response.statusCode() == 202) { "Starting a run answered ${response.statusCode()}: ${String(response.body())}" }
        return json.readTree(response.body())["id"].asString()
    }

    fun startStatus(
        photo: Pair<ByteArray, String>,
        voice: Pair<ByteArray, String>? = null,
        request: String? = null,
        more: List<Pair<ByteArray, String>> = emptyList(),
    ) = post(listOf(photo) + more, voice, request).statusCode()

    /** The status of a start with no `photo` part at all. */
    fun startStatusWithNoPhoto(request: String) = post(emptyList(), null, request).statusCode()

    /** Why starting a run was refused: the `message` of the app's JSON error. */
    fun refusal(
        photo: Pair<ByteArray, String>,
        voice: Pair<ByteArray, String>? = null,
        request: String? = null,
        more: List<Pair<ByteArray, String>> = emptyList(),
    ): String =
        String(post(listOf(photo) + more, voice, request).body()).let { body -> json.readTree(body)["message"]?.asString() ?: error("No message in: $body") }

    /** The run's events, read until its last one (a `picture`, `pictureFailed` or `failed`). */
    fun events(run: String): List<Event> {
        val response = http.send(
            HttpRequest.newBuilder(URI.create("$base/api/runs/$run/events")).timeout(timeout).build(),
            HttpResponse.BodyHandlers.ofLines(),
        )
        check(response.statusCode() == 200) { "The events answered ${response.statusCode()}" }
        val events = mutableListOf<Event>()
        var name = "message"
        response.body().use { lines ->
            for (line in lines) {
                when {
                    line.startsWith("event:") -> name = line.removePrefix("event:").trim()
                    line.startsWith("data:") -> events += Event(name, json.readTree(line.removePrefix("data:")))
                }
            }
        }
        return events
    }

    /** The media's MIME type, checking it can be fetched. */
    fun media(id: String): String = fetch(id).headers().firstValue("Content-Type").orElse("")

    /** The media's bytes. */
    fun mediaBytes(id: String): ByteArray = fetch(id).body()

    private fun fetch(id: String): HttpResponse<ByteArray> {
        val response = http.send(HttpRequest.newBuilder(URI.create("$base/api/media/$id")).build(), HttpResponse.BodyHandlers.ofByteArray())
        check(response.statusCode() == 200 && response.body().isNotEmpty()) { "Media $id answered ${response.statusCode()}" }
        return response
    }

    fun status(path: String): Int =
        http.send(HttpRequest.newBuilder(URI.create(base + path)).build(), HttpResponse.BodyHandlers.discarding()).statusCode()

    private fun post(photos: List<Pair<ByteArray, String>>, voice: Pair<ByteArray, String>?, request: String?): HttpResponse<ByteArray> {
        val boundary = "run-" + UUID.randomUUID()
        val body = ByteArrayOutputStream()
        fun part(name: String, content: ByteArray, type: String?, file: String?) {
            body.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"".toByteArray())
            if (file != null) body.write("; filename=\"$file\"".toByteArray())
            if (type != null) body.write("\r\nContent-Type: $type".toByteArray())
            body.write("\r\n\r\n".toByteArray())
            body.write(content)
            body.write("\r\n".toByteArray())
        }
        photos.forEachIndexed { i, photo -> part("photo", photo.first, photo.second, "photo-${i + 1}") }
        voice?.let { part("voice", it.first, it.second, "voice.wav") }
        request?.let { part("request", it.toByteArray(), null, null) }
        body.write("--$boundary--\r\n".toByteArray())
        return http.send(
            HttpRequest.newBuilder(URI.create("$base/api/runs"))
                .header("Content-Type", "multipart/form-data; boundary=$boundary")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build(),
            HttpResponse.BodyHandlers.ofByteArray(),
        )
    }
}
