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
 * One run of the agent, and its event stream: a `step` event for each change of a step, then the `meal` (the [Meal],
 * as soon as it is ready) and, once the dish is drawn, its `picture` (the [DishPicture]) or `pictureFailed` (a
 * message). A run that stops before its meal ends with `failed` (a message) instead. A page that subscribes late is
 * sent what it missed first.
 */
class Run(val id: String = UUID.randomUUID().toString()) {

    /** Each event's name and data, kept for pages that subscribe late. */
    private val sent = mutableListOf<Pair<String, Any>>()
    private val subscribers = CopyOnWriteArrayList<SseEmitter>()
    private var over = false
    private var served = false

    @Synchronized
    fun subscribe(emitter: SseEmitter) {
        sent.forEach { if (!send(emitter, it)) return }
        if (over) emitter.complete() else subscribers += emitter
        emitter.onCompletion { subscribers -= emitter }
        emitter.onTimeout { subscribers -= emitter }
    }

    fun step(event: StepEvent) = publish("step" to event)

    /** The meal, sent once, as soon as it is ready: the picture follows. */
    @Synchronized
    fun meal(meal: Meal) {
        if (served || over) return
        served = true
        publish("meal" to meal)
    }

    /** The end of a run that made its meal: the meal, if it hasn't been sent, then its picture or why there is none. */
    @Synchronized
    fun finished(done: ServedMeal) {
        meal(done.meal)
        val picture = done.picture
        if (picture.id != null) publish("picture" to picture, last = true)
        else publishPictureFailed(picture.note)
    }

    /**
     * The end of a run that stopped, and why, if known: before its meal, the run `failed`; after it, only the picture
     * did, and the meal stands.
     */
    @Synchronized
    fun failed(message: String?) =
        if (served) publishPictureFailed(message ?: "The picture wasn't drawn")
        else publish("failed" to mapOf("message" to (message ?: "The agent stopped without a meal")), last = true)

    private fun publishPictureFailed(message: String) = publish("pictureFailed" to mapOf("message" to message), last = true)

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
 * [StepOutcome] says. The [Meal], once an action has made it, goes to the run at once.
 *
 * @param models each step's model, by action name; other actions (`plate` and the final `serve`) send no step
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
                val result = event.agentProcess.lastResult()
                if (result is Meal) return run.meal(result)
                val model = models[step] ?: return
                val outcome = result as? StepOutcome ?: return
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
