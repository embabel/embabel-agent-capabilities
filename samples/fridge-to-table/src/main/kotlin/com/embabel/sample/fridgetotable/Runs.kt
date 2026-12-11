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

import com.embabel.agent.api.event.ActionExecutionResultEvent
import com.embabel.agent.api.event.ActionExecutionStartEvent
import com.embabel.agent.api.event.AgentProcessEvent
import com.embabel.agent.api.event.AgenticEventListener
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A step's progress, as the event stream sends it.
 *
 * @property step the agent's action, such as `findIngredients`
 * @property state `waiting`, `running`, `done`, `unavailable` (its model was missing or couldn't run) or `skipped`
 * @property model the model it uses, and where: "qwen3-vl-4b, on the agent's own GPU"
 * @property note what it did, once done
 */
data class StepEvent(val step: String, val state: String, val model: String, val note: String? = null)

/**
 * One run of the agent, and its event stream: a `step` event for each change of a step, then one `meal`
 * (the [Meal]) or `failed` (a message). A page that subscribes late is sent what it missed first.
 */
class Run(val id: String = UUID.randomUUID().toString()) {

    /** Each event's name and data, kept for pages that subscribe late. */
    private val sent = mutableListOf<Pair<String, Any>>()
    private val subscribers = CopyOnWriteArrayList<SseEmitter>()
    private var over = false

    @Synchronized
    fun subscribe(emitter: SseEmitter) {
        sent.forEach { if (!send(emitter, it)) return }
        if (over) emitter.complete() else subscribers += emitter
        emitter.onCompletion { subscribers -= emitter }
        emitter.onTimeout { subscribers -= emitter }
    }

    fun step(event: StepEvent) = publish("step" to event)

    fun finished(meal: Meal) = publish("meal" to meal, last = true)

    fun failed(message: String) = publish("failed" to mapOf("message" to message), last = true)

    @Synchronized
    private fun publish(event: Pair<String, Any>, last: Boolean = false) {
        if (over) return
        sent += event
        subscribers.filterNot { send(it, event) }.forEach { subscribers -= it }
        if (last) {
            over = true
            subscribers.forEach(SseEmitter::complete)
            subscribers.clear()
        }
    }

    /** False when the page has gone. */
    private fun send(emitter: SseEmitter, event: Pair<String, Any>) =
        try {
            emitter.send(SseEmitter.event().name(event.first).data(event.second))
            true
        } catch (_: IOException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
}

/**
 * Turns the agent's action events into [StepEvent]s on a [Run]: `running` when an action starts, then what its
 * [StepOutcome] says.
 *
 * @param models each step's model, by action name; other actions (the final `serve`) send nothing
 */
class StepListener(
    private val run: Run,
    private val models: Map<String, String>,
) : AgenticEventListener {

    override fun onProcessEvent(event: AgentProcessEvent) {
        when (event) {
            is ActionExecutionStartEvent -> {
                val step = event.action.shortName()
                models[step]?.let { run.step(StepEvent(step, "running", it)) }
            }
            is ActionExecutionResultEvent -> {
                val step = event.action.shortName()
                val model = models[step] ?: return
                val outcome = event.agentProcess.lastResult() as? StepOutcome ?: return
                run.step(StepEvent(step, if (outcome.ran) "done" else "unavailable", model, outcome.note))
            }
            else -> {}
        }
    }
}

/** The runs started since the app did, the latest [KEEP] of them. */
class Runs {

    private val runs = object : LinkedHashMap<String, Run>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Run>) = size > KEEP
    }

    @Synchronized
    fun start(): Run = Run().also { runs[it.id] = it }

    @Synchronized
    operator fun get(id: String): Run? = runs[id]

    private companion object {
        const val KEEP = 50
    }
}
