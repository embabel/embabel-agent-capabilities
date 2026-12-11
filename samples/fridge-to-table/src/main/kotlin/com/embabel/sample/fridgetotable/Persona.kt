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
import kotlin.math.abs

/** Who reads the recipe aloud. The recipe on screen is the same for each. */
enum class Persona {
    /** The recipe read as written, in the speech model's default voice. */
    PLAIN,

    /** Walter, a laid-back, slightly unhinged cook, says the recipe his own way: the chat model writes his words from [WALTER_PROMPT]. */
    WALTER,
}

/**
 * `fridge-to-table.speech.*`: who reads the recipe aloud, and in what voice.
 *
 * @property persona plain, or walter
 * @property walterVoice the speech model's voice for Walter, or null or blank for its default; plain always uses the
 * default
 * @property walterSpeed how fast Walter speaks, from 0.25 to 4 (1 is the speech model's own pace), or null for its own
 * pace; plain always reads at the model's pace
 * @property walterPitchSemitones how far Walter's voice is moved, in semitones, down when negative ([PitchShift]),
 * keeping his pace: at most [PitchShift.MAX_SEMITONES] either way, fractions too, and 0 for the voice as it is
 * @property walterEq whether Walter's voice, after its pitch shift, goes through [SpeechTone]'s EQ, which makes it
 * clearer on small speakers
 * @property walterPeakDbfs the level Walter's loudest sample is raised (or lowered) to, in dBFS, such as -1; null to
 * leave his level as it is. Plain is never equalised or raised: it is the speech model's voice as it comes.
 */
@ConfigurationProperties(prefix = "fridge-to-table.speech")
data class SpeechChoices(
    val persona: Persona = Persona.PLAIN,
    val walterVoice: String? = null,
    val walterSpeed: Float? = null,
    val walterPitchSemitones: Double = 0.0,
    val walterEq: Boolean = false,
    val walterPeakDbfs: Double? = null,
) {
    init {
        require(walterSpeed == null || walterSpeed in 0.25f..4f) { "Walter's speed is from 0.25 to 4, not $walterSpeed" }
        require(abs(walterPitchSemitones) <= PitchShift.MAX_SEMITONES) {
            "Walter's pitch shift is at most ${PitchShift.MAX_SEMITONES} semitones either way, not $walterPitchSemitones"
        }
        require(walterPeakDbfs == null || walterPeakDbfs <= 0.0) { "Walter's peak is at most 0 dBFS, not $walterPeakDbfs" }
    }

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
