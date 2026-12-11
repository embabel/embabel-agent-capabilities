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

import com.embabel.agent.capabilities.Box
import com.embabel.agent.capabilities.DetectedObject
import com.embabel.agent.capabilities.DetectionRequest
import tools.jackson.core.JacksonException
import tools.jackson.core.JsonToken
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

/**
 * Object detection by a vision-language model: the prompts that ask it what it sees and for labelled boxes, and the
 * reading of its answers.
 *
 * Written for Qwen3-VL, which answers grounding questions with `[{"bbox_2d": [x1, y1, x2, y2], "label": ...}]` on a
 * 0 to 1000 grid over the picture, whatever its size. A model on another grid (Qwen2.5-VL used pixels) would put its
 * boxes in the wrong place, so this is for models that use Qwen3-VL's. Its boxes carry no score.
 */
internal object VisionGrounding {

    /** Enough for a few dozen boxes. */
    const val MAX_TOKENS = 2048

    /** Enough for a list of [DetectionRequest.MAX_LOOK_FOR] short names. */
    const val NAMES_MAX_TOKENS = 512

    /** The grid a box's corners are on. */
    private const val GRID = 1000.0

    /** The longest name kept from a list of what the model sees: a name, not a sentence. */
    private const val MAX_NAME = 40

    fun prompt(lookFor: List<String>): String {
        val what = if (lookFor.isEmpty()) "every distinct object in this picture"
        else "each of these in this picture, every one you can see: ${lookFor.joinToString(", ")}"
        return """Locate $what. Answer only with JSON: a list of {"bbox_2d": [x1, y1, x2, y2], "label": "name"}, """ +
            "with a short, lowercase label for each. Answer [] if there is nothing to find."
    }

    /** Asks which things of a [kind] (`foods`, say) the picture holds, by name. */
    fun namesPrompt(kind: String): String =
        "List the ${kind.trim()} you can see in this picture. Answer only with JSON: a list of short, lowercase names, " +
            "each one once. Answer [] if you see none."

    /**
     * The names in the model's [answer] to [namesPrompt]: the first JSON list in it, read leniently, since a model may
     * wrap it in a code fence or a sentence, and one entry at a time, so an answer cut short keeps the names before the
     * cut.
     * Each is trimmed and lowercased; one that isn't a string, is blank, is longer than a short name, or repeats an
     * earlier one is left out, and at most [DetectionRequest.MAX_LOOK_FOR] are kept.
     */
    fun names(answer: String, json: ObjectMapper): List<String> =
        entries(answer, json)
            .mapNotNull { entry -> entry.takeIf { it.isString }?.asString()?.let(::plain) }
            .filter { it.isNotEmpty() && it.length <= MAX_NAME }
            .distinct()
            .take(DetectionRequest.MAX_LOOK_FOR)

    /**
     * The objects in the model's [answer]: each JSON object in it with a label and a usable box, read leniently, since
     * a model may wrap its list in a code fence or a sentence, or break the list part way (Qwen3-VL 4B sometimes writes
     * a stray `"x1, y1, x2, y2", "label"]` among its entries). An entry without a label or a usable box is left out,
     * as is one that repeats an earlier entry exactly; an answer with none is no objects. An answer cut short at
     * [MAX_TOKENS] keeps the entries before the cut.
     */
    fun objects(answer: String, json: ObjectMapper): List<DetectedObject> {
        val reader = json.readerFor(JsonNode::class.java).without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        return generateSequence(answer.indexOf('{').takeIf { it >= 0 }) { at -> answer.indexOf('{', at + 1).takeIf { it >= 0 } }
            .mapNotNull { at ->
                try {
                    reader.readValue<JsonNode>(answer.substring(at))
                } catch (_: JacksonException) {
                    null // not JSON from here, or cut short
                }
            }
            .mapNotNull(::detected)
            .distinct()
            .toList()
    }

    /**
     * Which of the [names] an object's [label] is, as a model may write it: in any case and spacing, and in the
     * singular or the plural (`carrots` for `carrot`, `tomato` for `tomatoes`). Null when it is none of them.
     */
    fun nameOf(label: String, names: List<String>): String? {
        val said = plain(label)
        return names.firstOrNull { name ->
            val asked = plain(name)
            said == asked || PLURALS.any { said == asked + it || asked == said + it }
        }
    }

    private fun plain(name: String) = name.trim().replace(SPACES, " ").lowercase()

    /** The entries of the first JSON list in [answer], one at a time, as far as it reads as JSON. */
    private fun entries(answer: String, json: ObjectMapper): List<JsonNode> {
        val start = answer.indexOf('[')
        if (start < 0) return emptyList()
        val entries = mutableListOf<JsonNode>()
        val entry = json.readerFor(JsonNode::class.java).without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        try {
            json.createParser(answer.substring(start)).use { parser ->
                parser.nextToken()
                while (parser.nextToken().let { it != null && it != JsonToken.END_ARRAY }) entries.add(entry.readValue(parser))
            }
        } catch (_: JacksonException) {
            // Not JSON from here on, or cut short: the entries read so far are the answer.
        }
        return entries
    }

    private fun detected(entry: JsonNode): DetectedObject? {
        val label = entry.path("label").takeIf { it.isString }?.asString()?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val corners = entry.path("bbox_2d").takeIf { it.isArray && it.size() == 4 && it.values().all(JsonNode::isNumber) }
            ?.values()?.map { (it.asDouble() / GRID).coerceIn(0.0, 1.0) } ?: return null
        val (left, top, right, bottom) = corners
        if (left >= right || top >= bottom) return null
        return DetectedObject(label, Box(left, top, right, bottom))
    }

    private val SPACES = Regex("\\s+")

    private val PLURALS = listOf("s", "es")
}
