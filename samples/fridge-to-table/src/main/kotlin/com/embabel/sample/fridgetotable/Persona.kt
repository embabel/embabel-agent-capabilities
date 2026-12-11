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

import com.fasterxml.jackson.annotation.JsonPropertyDescription
import org.springframework.boot.context.properties.ConfigurationProperties

/** Who reads the recipe aloud. The recipe on screen is the same for each. */
enum class Persona {
    /** The recipe read as written, in the speech model's default voice. */
    PLAIN,

    /** Walter, a laid-back cook, says the recipe his own way: the chat model writes his words from [WALTER_PROMPT]. */
    WALTER,
}

/**
 * `fridge-to-table.speech.*`: who reads the recipe aloud, and in what voice.
 *
 * @property persona plain, or walter
 * @property walterVoice the speech model's voice for Walter, or null or blank for its default; plain always uses the
 * default
 */
@ConfigurationProperties(prefix = "fridge-to-table.speech")
data class SpeechChoices(
    val persona: Persona = Persona.PLAIN,
    val walterVoice: String? = null,
) {
    /** The voice to ask for as Walter: null, for the speech model's default, when [walterVoice] is unset or blank. */
    val walterSpeaksIn: String? get() = walterVoice?.takeIf(String::isNotBlank)
}

/** What Walter says: a short line for the page, and the whole of what he reads aloud. */
data class SpokenScript(
    @field:JsonPropertyDescription("His first words, one short line, shown on the page")
    val intro: String,
    @field:JsonPropertyDescription("Everything he says aloud, starting with the intro")
    val script: String,
)

/** The prompt for Walter's words, bundled with the sample: `{{fridge}}` and `{{recipe}}` are filled in. */
const val WALTER_PROMPT = "/prompts/walter.txt"

/** The bundled prompt at [resource], with each `{{name}}` in it replaced by its value. */
fun prompt(resource: String, values: Map<String, String>): String {
    val text = checkNotNull(Persona::class.java.getResource(resource)) { "$resource is missing" }.readText()
    return values.entries.fold(text) { filled, (name, value) -> filled.replace("{{$name}}", value) }.trim()
}
