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
import tools.jackson.core.JacksonException
import tools.jackson.core.JsonToken
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

/**
 * Object detection by a vision-language model: the prompt that asks it for labelled boxes, and the reading of its
 * answer.
 *
 * Written for Qwen3-VL, which answers grounding questions with `[{"bbox_2d": [x1, y1, x2, y2], "label": ...}]` on a
 * 0 to 1000 grid over the picture, whatever its size. A model on another grid (Qwen2.5-VL used pixels) would put its
 * boxes in the wrong place, so this is for models that use Qwen3-VL's.
 */
internal object VisionGrounding {

    /** Enough for a few dozen boxes. */
    const val MAX_TOKENS = 2048

    /** The grid a box's corners are on. */
    private const val GRID = 1000.0

    fun prompt(lookFor: List<String>): String {
        val what = if (lookFor.isEmpty()) "every distinct object in this picture"
        else "each of these in this picture, every one you can see: ${lookFor.joinToString(", ")}"
        return """Locate $what. Answer only with JSON: a list of {"bbox_2d": [x1, y1, x2, y2], "label": "name"}, """ +
            "with a short, lowercase label for each. Answer [] if there is nothing to find."
    }

    /**
     * The objects in the model's [answer]: the first JSON list in it, read leniently, since a model may wrap it in a
     * code fence or a sentence. An entry without a label or a usable box is left out; an answer with no list is none.
     * The list is read one entry at a time, so an answer cut short at [MAX_TOKENS] keeps the entries before the cut.
     */
    fun objects(answer: String, json: ObjectMapper): List<DetectedObject> {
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
        return entries.mapNotNull(::detected)
    }

    private fun detected(entry: JsonNode): DetectedObject? {
        val label = entry.path("label").takeIf { it.isString }?.asString()?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val corners = entry.path("bbox_2d").takeIf { it.isArray && it.size() == 4 && it.values().all(JsonNode::isNumber) }
            ?.values()?.map { (it.asDouble() / GRID).coerceIn(0.0, 1.0) } ?: return null
        val (left, top, right, bottom) = corners
        if (left >= right || top >= bottom) return null
        return DetectedObject(label, Box(left, top, right, bottom))
    }
}
