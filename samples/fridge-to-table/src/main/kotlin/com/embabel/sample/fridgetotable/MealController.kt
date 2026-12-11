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

import com.embabel.agent.api.invocation.AgentInvocation
import com.embabel.agent.capabilities.DetectionRequest
import com.embabel.agent.capabilities.Media
import com.embabel.agent.capabilities.MediaStore
import com.embabel.agent.core.AgentPlatform
import com.embabel.agent.core.ProcessOptions
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.time.Duration
import java.util.concurrent.CompletionException

/**
 * The agent over HTTP.
 *
 * - `POST /api/runs` starts a run: a `photo` (PNG, JPEG, GIF or BMP), up to [FridgePhotos.MAX] of them, and a `voice`
 *   note (WAV) or a typed `request`. It answers `{"id": ...}` at once.
 * - `GET /api/runs/{id}/events` streams the run's progress ([Run]).
 * - `GET /api/media/{id}` serves a picture or a recording the run saved.
 */
@RestController
@RequestMapping("/api")
class MealController(
    private val platform: AgentPlatform,
    private val store: MediaStore,
    private val models: Models,
    private val runs: Runs,
) {

    private val logger = LoggerFactory.getLogger(MealController::class.java)

    @PostMapping("/runs", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun start(
        @RequestParam("photo") photos: List<MultipartFile>,
        @RequestParam(required = false) voice: MultipartFile?,
        @RequestParam(required = false) request: String?,
    ): ResponseEntity<Map<String, String>> {
        if (photos.size > FridgePhotos.MAX)
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "At most ${FridgePhotos.MAX} photos, not ${photos.size}")
        // Each turned the way up it is shown, once, so the boxes found, the marked photo and the photo served all agree
        val pictures = photos.mapIndexed { i, photo ->
            media(photo, DetectionRequest.PICTURES, if (photos.size == 1) "photo" else "photo (${i + 1} of ${photos.size})").upright()
        }
        val spoken = voice?.takeUnless(MultipartFile::isEmpty)?.let { media(it, setOf(Media.WAV), "voice note") }
        val fridge = FridgePhotos(pictures.map { FridgePhoto(it, store.save(it).id) })

        val run = runs.start()
        val steps = models.bySteps()
        steps.forEach { (step, model) -> run.step(StepEvent(step, "waiting", model)) }
        val asked: Any = spoken?.let(::VoiceNote) ?: typedOrNothing(request).also {
            val why = if (it.text.isEmpty()) "Nothing asked, so planning from the fridge alone" else "Typed, so there was nothing to write down"
            run.step(StepEvent(Step.TRANSCRIBE.action, "skipped", steps.getValue(Step.TRANSCRIBE.action), why))
        }

        AgentInvocation.builder(platform)
            .options(ProcessOptions(listeners = listOf(StepListener(run, steps))))
            .build(ServedMeal::class.java)
            .runAsync(fridge, asked)
            .whenComplete { process, failure ->
                val served = process?.last(ServedMeal::class.java)
                if (served != null) run.finished(served)
                else {
                    logger.warn("Run {} stopped before its end", run.id, failure)
                    // The future wraps what the action threw: the page shows that one's message
                    val cause = (failure as? CompletionException)?.cause ?: failure
                    run.failed(cause?.message)
                }
            }
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(mapOf("id" to run.id))
    }

    @GetMapping("/runs/{id}/events", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun events(@PathVariable id: String): SseEmitter {
        val run = runs[id] ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "No run $id")
        return SseEmitter(EVENTS_TIMEOUT.toMillis()).also(run::subscribe)
    }

    @GetMapping("/media/{id}")
    fun media(@PathVariable id: String): ResponseEntity<ByteArray> {
        val media = store.load(id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "No media $id")
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(media.mimeType)).body(media.bytes)
    }

    /** The typed request; with neither a voice note nor typed text, nothing was asked, and the source says so. */
    private fun typedOrNothing(request: String?): Request {
        val text = request.orEmpty().trim()
        return Request(text, if (text.isEmpty()) "None" else "Typed")
    }

    private fun media(file: MultipartFile, types: Set<String>, what: String): Media {
        val type = file.contentType?.substringBefore(';')?.trim()?.lowercase()?.let { ALIASES[it] ?: it }
        if (file.isEmpty) throw ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "The $what is empty")
        if (type !in types)
            throw ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "The $what must be one of $types, not $type")
        return Media(file.bytes, type!!)
    }

    private companion object {
        /** Other names browsers give the same types. */
        val ALIASES = mapOf("image/jpg" to Media.JPEG, "audio/x-wav" to Media.WAV, "audio/wave" to Media.WAV)

        /** Long enough for a cold start of every model. */
        val EVENTS_TIMEOUT: Duration = Duration.ofMinutes(15)
    }
}
