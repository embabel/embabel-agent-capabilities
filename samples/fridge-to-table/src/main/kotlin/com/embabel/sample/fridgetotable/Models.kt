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
 * set uses the readiest model Fornax4j has that can do it.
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
 * `fridge-to-table.dish.*`: how the dish's picture is drawn. The defaults suit `z-image-turbo`, a distilled model made
 * for 8 steps at a guidance scale of 1: on one test machine it takes about 32 s at 512×512 once loaded (about 106 s
 * with its first load), where `flux2-klein` at 768×768 and 12 steps takes about 150 s. The sampling steps are most of
 * what a picture costs, far more than its size.
 *
 * @property size the picture's width and height, in pixels
 * @property steps sampling steps, or null for the model's own default
 * @property cfgScale the guidance scale, or null for the model's own
 */
@ConfigurationProperties(prefix = "fridge-to-table.dish")
data class DishSettings(val size: Int = 512, val steps: Int? = 8, val cfgScale: Double? = 1.0) {
    init {
        require(size > 0) { "fridge-to-table.dish.size must be positive, not $size" }
        require(steps == null || steps > 0) { "fridge-to-table.dish.steps must be positive, not $steps" }
        require(cfgScale == null || cfgScale > 0) { "fridge-to-table.dish.cfg-scale must be positive, not $cfgScale" }
    }
}

/**
 * The model each step uses, and how to name it: "qwen3-vl-4b, $ON_THE_AGENTS_GPU".
 *
 * @param fornaxServer the Fornax4j Server the models run on, to say where they run; null when they run in-process
 * @param hostOf the provider that hosts a chat model Fornax4j doesn't list, as Embabel's configuration names it, or
 * null when unknown
 */
class Models(
    private val choices: ModelChoices,
    private val registry: CapabilityRegistry,
    fornaxServer: URI?,
    private val hostOf: (String) -> String? = { null },
) {

    /** In-process, a chosen model not on disk yet is still used: it is downloaded on its first use. */
    private val inProcess = fornaxServer == null

    /**
     * Where the models run. In-process, or on a server on the agent's own machine, that is the agent's GPU, not the
     * phone's.
     */
    private val where: String = when {
        fornaxServer == null -> ON_THE_AGENTS_GPU
        fornaxServer.host == null -> "on the Fornax4j server"
        isAgentsOwn(fornaxServer.host) -> ON_THE_AGENTS_GPU
        else -> "on ${fornaxServer.host}"
    }

    /** Where Fornax4j lists its models from, for saying a model isn't there. */
    private val listedWhere = if (inProcess) "downloaded on this machine" else "on the Fornax4j server"

    /**
     * The model for [step], or why there is none: the one chosen, if Fornax4j has it (in-process, it is downloaded on
     * its first use if it isn't on disk), or else the readiest one that can do the step. The chat model is always the
     * one chosen, since Embabel serves it.
     */
    fun forStep(step: Step): Choice {
        val chosen = choices.chosen(step)
        if (step == Step.PLAN) return Choice(chosen, named(chosen!!), null)
        return when {
            chosen == null -> registry.preferred(step.capability)?.id
                ?.let { Choice(it, "$it, $where", null) }
                ?: Choice(null, "none", "there is no ${step.capability} model $listedWhere")
            inProcess || registry.models().any { it.id == chosen } -> Choice(chosen, "$chosen, $where", null)
            else -> Choice(null, chosen, "$chosen isn't on the Fornax4j server")
        }
    }

    /** Each step's model, named, by action name. */
    fun bySteps(): Map<String, String> = Step.entries.associate { it.action to forStep(it).named }

    /**
     * The model's id and where it runs: where Fornax4j runs it, if Fornax4j lists it, or for a hosted chat model, by
     * whom ("hosted by" the configured provider); its id alone when neither is known.
     */
    fun named(model: String): String = when {
        registry.models().any { it.id == model } -> "$model, $where"
        else -> hostOf(model)?.takeIf(String::isNotBlank)?.let { "$model, hosted by $it" } ?: model
    }

    private fun isAgentsOwn(host: String) =
        runCatching { InetAddress.getByName(host).isLoopbackAddress }.getOrDefault(false)

    /**
     * @property model the model's id, or null when there is none to use
     * @property named the model as the page names it
     * @property whyNot why there is no model, when there isn't
     */
    data class Choice(val model: String?, val named: String, val whyNot: String?)

    companion object {
        /**
         * Where a model run in-process, or on a Fornax4j server on the agent's own machine, runs: not on the phone that
         * shows it.
         */
        const val ON_THE_AGENTS_GPU = "on the agent's own GPU"
    }
}
