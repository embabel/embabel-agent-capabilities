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
package com.embabel.agent.capabilities.tools

import com.embabel.agent.api.annotation.LlmTool
import com.embabel.agent.capabilities.CapabilityUnavailableException
import com.embabel.agent.capabilities.DetectionRequest
import com.embabel.agent.capabilities.ImageGeneration
import com.embabel.agent.capabilities.ImageRequest
import com.embabel.agent.capabilities.MediaRef
import com.embabel.agent.capabilities.MediaStore
import com.embabel.agent.capabilities.ObjectDetection
import com.embabel.agent.capabilities.SpeechRequest
import com.embabel.agent.capabilities.SpeechSynthesis
import com.embabel.agent.capabilities.Transcription
import com.embabel.agent.capabilities.TranscriptionRequest
import com.embabel.agent.capabilities.describe

/*
 * Agent tools, one class per capability, so an application offers only the ones it has.
 *
 * Each returns text for the model to read. Media goes into the MediaStore and the model gets its id. A model that
 * can't run now (not loaded, no memory) is an answer, not an exception, so that the agent can say so or try
 * something else; anything else still throws.
 */

/** Lets an agent make images. */
class ImageTools @JvmOverloads constructor(
    private val images: ImageGeneration,
    private val store: MediaStore,
    private val model: String? = null,
) {

    @LlmTool(
        name = "generate_image",
        description = "Make one or more images from a description. Returns the id of each saved PNG.",
    )
    fun generateImage(
        @LlmTool.Param("What the image shows, in detail") prompt: String,
        @LlmTool.Param("Width in pixels, a multiple of 16 (default 1024)", required = false) width: Int? = null,
        @LlmTool.Param("Height in pixels, a multiple of 16 (default 1024)", required = false) height: Int? = null,
        @LlmTool.Param("How many images, 1 to 4 (default 1)", required = false) count: Int? = null,
    ): String = unlessUnavailable {
        val request = ImageRequest(
            prompt = prompt,
            model = model,
            width = width ?: 1024,
            height = height ?: 1024,
            count = (count ?: 1).coerceIn(1, MAX_IMAGES_PER_CALL),
        )
        val saved = images.generateImages(request).map(store::save)
        "Saved ${saved.size} image(s): ${saved.ids()}"
    }

    private companion object {
        /** Fewer than a provider may allow: an agent asking for many is more often a mistake than a need. */
        const val MAX_IMAGES_PER_CALL = 4
    }
}

/** Lets an agent speak text aloud. */
class SpeechTools @JvmOverloads constructor(
    private val speech: SpeechSynthesis,
    private val store: MediaStore,
    private val model: String? = null,
) {

    @LlmTool(name = "speak", description = "Speak text aloud. Returns the id of the saved WAV.")
    fun speak(
        @LlmTool.Param("The words to speak") text: String,
        @LlmTool.Param("A voice name the speech model knows (default: its own)", required = false) voice: String? = null,
    ): String = unlessUnavailable {
        val saved = store.save(speech.speak(SpeechRequest(text = text, model = model, voice = voice)))
        "Saved speech: ${listOf(saved).ids()}"
    }
}

/** Lets an agent turn saved speech into text. */
class TranscriptionTools @JvmOverloads constructor(
    private val transcription: Transcription,
    private val store: MediaStore,
    private val model: String? = null,
) {

    @LlmTool(name = "transcribe", description = "Transcribe saved speech (a WAV) to text, by the id it was saved under.")
    fun transcribe(
        @LlmTool.Param("The id of the saved WAV") audioId: String,
        @LlmTool.Param("The spoken language as a two-letter code, such as en (default: detect it)", required = false)
        language: String? = null,
    ): String = unlessUnavailable {
        val audio = store.load(audioId) ?: return@unlessUnavailable "There is no saved audio with id $audioId"
        if (!audio.mimeType.startsWith("audio/")) return@unlessUnavailable "$audioId is ${audio.mimeType}, not audio"
        transcription.transcribe(TranscriptionRequest(audio = audio, model = model, language = language)).text
    }
}

/** Lets an agent find the objects in a saved picture, and where each one is. */
class ObjectDetectionTools @JvmOverloads constructor(
    private val detection: ObjectDetection,
    private val store: MediaStore,
    private val model: String? = null,
) {

    @LlmTool(
        name = "find_objects",
        description = "Find the objects in a saved picture (a PNG, JPEG, GIF or BMP), by the id it was saved under. " +
            "Returns each object's label and its box, in percent of the picture's width and height.",
    )
    fun findObjects(
        @LlmTool.Param("The id of the saved picture") imageId: String,
        @LlmTool.Param("What to look for, separated by commas, such as: cup, keyboard (default: every distinct object)", required = false)
        lookFor: String? = null,
    ): String = unlessUnavailable {
        val image = store.load(imageId) ?: return@unlessUnavailable "There is no saved picture with id $imageId"
        if (image.mimeType !in DetectionRequest.PICTURES) return@unlessUnavailable "$imageId is ${image.mimeType}, not a picture"
        detection.detectObjects(DetectionRequest(image, model, lookingFor(lookFor))).describe()
    }

    private companion object {
        fun lookingFor(lookFor: String?): List<String> =
            lookFor.orEmpty().split(',').map(String::trim).filter(String::isNotEmpty).distinct().take(DetectionRequest.MAX_LOOK_FOR)
    }
}

private fun List<MediaRef>.ids() = joinToString { ref ->
    ref.id + (ref.location?.let { " ($it)" } ?: "")
}

private inline fun unlessUnavailable(call: () -> String): String =
    try {
        call()
    } catch (e: CapabilityUnavailableException) {
        "Unavailable (${e.code}): ${e.message}"
    }
