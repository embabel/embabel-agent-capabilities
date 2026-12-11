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

import com.embabel.agent.capabilities.Capability
import com.embabel.agent.capabilities.CapabilityRegistry
import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.InetAddress
import java.net.URI

/** The agent's steps: each action, and the capability its model needs. */
enum class Step(val action: String, val capability: Capability) {
    TRANSCRIBE("transcribeRequest", Capability.TRANSCRIPTION),
    FIND("findIngredients", Capability.VISION),
    TIPS("pickTips", Capability.RERANK),
    PLAN("planRecipe", Capability.CHAT),
    DRAW("drawDish", Capability.IMAGE),
    READ("readAloud", Capability.SPEECH),
}

/**
 * `fridge-to-table.models.*`: the model for each step, by the id its provider lists it under. A step with no model
 * set uses the readiest model on the Fornax4j server that can do it.
 */
@ConfigurationProperties(prefix = "fridge-to-table.models")
data class ModelChoices(
    /** The chat model that writes the recipe: any model Embabel has configured. */
    val chat: String,
    /** A vision model on Qwen3-VL's grid, which finds the ingredients. */
    val detection: String? = null,
    val transcription: String? = null,
    val reranker: String? = null,
    val image: String? = null,
    val speech: String? = null,
) {
    fun chosen(step: Step): String? = when (step) {
        Step.TRANSCRIBE -> transcription
        Step.FIND -> detection
        Step.TIPS -> reranker
        Step.PLAN -> chat
        Step.DRAW -> image
        Step.READ -> speech
    }
}

/**
 * `fridge-to-table.dish.*`: how the dish's picture is drawn. The sampling steps are what the picture costs, far more
 * than its size: on a Fornax4j server, flux2-klein at 768×768 and 12 steps (what Fornax4j Studio uses for it) takes
 * about 150 s on one test machine, where 512×512 at the model's own default took about 250 s.
 *
 * @property size the picture's width and height, in pixels
 * @property steps sampling steps, or null for the model's own default
 */
@ConfigurationProperties(prefix = "fridge-to-table.dish")
data class DishSettings(val size: Int = 768, val steps: Int? = 12) {
    init {
        require(size > 0) { "fridge-to-table.dish.size must be positive, not $size" }
        require(steps == null || steps > 0) { "fridge-to-table.dish.steps must be positive, not $steps" }
    }
}

/**
 * The model each step uses, and how to name it: "qwen3-vl-4b, on this computer".
 *
 * @param fornaxUrl the Fornax4j server's address, to say where its models run
 */
class Models(
    private val choices: ModelChoices,
    private val registry: CapabilityRegistry,
    fornaxUrl: URI?,
) {

    private val where: String = when {
        fornaxUrl?.host == null -> "on the Fornax4j server"
        isThisComputer(fornaxUrl.host) -> "on this computer"
        else -> "on ${fornaxUrl.host}"
    }

    /**
     * The model for [step], or why there is none: the one chosen if the Fornax4j server has it, or else the
     * readiest one there that can do the step. The chat model is always the one chosen, since Embabel serves it.
     */
    fun forStep(step: Step): Choice {
        val chosen = choices.chosen(step)
        if (step == Step.PLAN) return Choice(chosen, named(chosen!!), null)
        val models = registry.models()
        return when {
            chosen == null -> registry.preferred(step.capability)?.id
                ?.let { Choice(it, "$it, $where", null) }
                ?: Choice(null, "none", "there is no ${step.capability} model on the Fornax4j server")
            models.any { it.id == chosen } -> Choice(chosen, "$chosen, $where", null)
            else -> Choice(null, chosen, "$chosen isn't on the Fornax4j server")
        }
    }

    /** Each step's model, named, by action name. */
    fun bySteps(): Map<String, String> = Step.entries.associate { it.action to forStep(it).named }

    /** The model's id and where it runs, if it's on the Fornax4j server; a hosted chat model's id alone. */
    fun named(model: String): String = if (registry.models().any { it.id == model }) "$model, $where" else model

    private fun isThisComputer(host: String) =
        runCatching { InetAddress.getByName(host).isLoopbackAddress }.getOrDefault(false)

    /**
     * @property model the model's id, or null when there is none to use
     * @property named the model as the page names it
     * @property whyNot why there is no model, when there isn't
     */
    data class Choice(val model: String?, val named: String, val whyNot: String?)
}
