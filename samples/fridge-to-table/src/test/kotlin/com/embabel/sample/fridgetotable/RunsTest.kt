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

import com.embabel.agent.api.event.ActionExecutionStartEvent
import com.embabel.agent.core.Action
import com.embabel.agent.core.ActionStatus
import com.embabel.agent.core.ActionStatusCode
import com.embabel.agent.core.AgentProcess
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.io.IOException
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A run's event stream, and the steps the listener reports on it. */
class RunsTest {

    /** A page that keeps each event it's sent, as text. */
    private open class Page : SseEmitter() {
        val events = mutableListOf<String>()
        var completed = false

        override fun send(builder: SseEventBuilder) {
            events += builder.build().joinToString("") { it.data.toString() }
        }

        override fun complete() {
            completed = true
        }
    }

    @Test
    fun `a page that subscribes after the run is over is sent all of it, then the end`() {
        val run = Run()
        run.step(StepEvent("findIngredients", "waiting", "qwen3-vl-4b"))
        run.failed("The chat model is down")
        run.step(StepEvent("findIngredients", "running", "qwen3-vl-4b"))   // after the end: not sent

        val page = Page().also(run::subscribe)

        assertEquals(2, page.events.size, "${page.events}")
        assertTrue("event:step" in page.events[0] && "waiting" in page.events[0], page.events[0])
        assertTrue("event:failed" in page.events[1] && "The chat model is down" in page.events[1], page.events[1])
        assertTrue(page.completed)
    }

    @Test
    fun `a page that has gone is sent no more, and the pages still there are sent the end`() {
        val run = Run()
        val gone = object : Page() {
            override fun send(builder: SseEventBuilder): Unit = throw IOException("Broken pipe")
        }
        run.subscribe(gone)
        val page = Page().also(run::subscribe)

        run.step(StepEvent("findIngredients", "running", "qwen3-vl-4b"))
        run.finished(Meal("photo.png", Request("Soup", "Typed"), Ingredients(emptyList(), null, "No ingredients"),
            Tips(emptyList(), "No tips"), PlannedRecipe(Recipe("Soup", emptyList(), emptyList(), 10), "Recipe"),
            DishPicture(null, "No picture"), RecipeAudio(null, "Not read aloud")))

        assertEquals(2, page.events.size, "${page.events}")
        assertTrue("event:meal" in page.events[1], page.events[1])
        assertTrue(page.completed)
        assertFalse(gone.completed, "a page that has gone isn't sent the end")
    }

    @Test
    fun `a step whose model couldn't run is unavailable, with why`() {
        val run = Run()
        val page = Page().also(run::subscribe)
        val listener = StepListener(run, mapOf("drawDish" to "flux2-klein, on the agent's own GPU"))

        listener.onProcessEvent(finished("drawDish", DishPicture(null, "No picture: flux2-klein can't run now (model_not_loaded)", ran = false)))
        listener.onProcessEvent(finished("serve", DishPicture("dish.png", "Dish drawn")))   // not a step: nothing sent

        assertEquals(1, page.events.size, "${page.events}")
        assertTrue("state=unavailable" in page.events[0], page.events[0])
        assertTrue("No picture: flux2-klein can't run now (model_not_loaded)" in page.events[0], page.events[0])
    }

    /** The event Embabel sends when [action] has run and made [result]. */
    private fun finished(action: String, result: Any) =
        ActionExecutionStartEvent(
            mock(AgentProcess::class.java).also { `when`(it.lastResult()).thenReturn(result) },
            mock(Action::class.java).also { `when`(it.shortName()).thenReturn(action) },
        ).resultEvent(ActionStatus(Duration.ZERO, ActionStatusCode.SUCCEEDED))
}
