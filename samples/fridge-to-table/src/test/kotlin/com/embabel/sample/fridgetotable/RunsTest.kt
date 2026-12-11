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
        run.finished(ServedMeal(soup, DishPicture("dish.png", "Dish drawn")))

        assertEquals(3, page.events.size, "${page.events}")
        assertTrue("event:meal" in page.events[1], page.events[1])
        assertTrue("event:picture" in page.events[2], page.events[2])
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

    @Test
    fun `the meal is sent once, as soon as an action makes it, and the end sends only the picture`() {
        val run = Run()
        val page = Page().also(run::subscribe)
        val listener = StepListener(run, mapOf("drawDish" to "z-image-turbo, on the agent's own GPU"))

        listener.onProcessEvent(finished("plate", soup))
        assertEquals(1, page.events.size, "${page.events}")
        assertTrue("event:meal" in page.events[0] && "Soup" in page.events[0], page.events[0])
        assertFalse(page.completed, "the picture is still to come")

        run.finished(ServedMeal(soup, DishPicture("dish.png", "Dish drawn")))

        assertEquals(2, page.events.size, "${page.events}")
        assertTrue("event:picture" in page.events[1] && "dish.png" in page.events[1], page.events[1])
        assertTrue(page.completed)
    }

    @Test
    fun `a picture that fails, or a run that stops after the meal, ends with why there is no picture, and the meal stands`() {
        for (end in listOf<(Run) -> Unit>({ it.finished(ServedMeal(soup, DishPicture(null, "No picture: it broke", ran = false))) }, { it.failed("No picture: it broke") })) {
            val run = Run()
            run.meal(soup)
            end(run)

            val page = Page().also(run::subscribe)

            assertEquals(2, page.events.size, "${page.events}")
            assertTrue("event:meal" in page.events[0], page.events[0])
            assertTrue("event:pictureFailed" in page.events[1] && "No picture: it broke" in page.events[1], page.events[1])
            assertTrue(page.completed)
        }
    }

    @Test
    fun `a run that ends with the meal not yet sent sends it first, and a meal made twice is sent once`() {
        val late = Run()
        val page = Page().also(late::subscribe)
        late.finished(ServedMeal(soup, DishPicture("dish.png", "Dish drawn")))
        assertEquals(listOf("meal", "picture"), page.events.map { it.substringAfter("event:").substringBefore("\n").trim() }, "${page.events}")

        val twice = Run()
        val other = Page().also(twice::subscribe)
        twice.meal(soup)
        twice.meal(soup)
        twice.finished(ServedMeal(soup, DishPicture(null, "No picture: it broke", ran = false)))
        assertEquals(2, other.events.size, "${other.events}")
    }

    @Test
    fun `a run that stops after the meal for no known reason says the picture wasn't drawn`() {
        val page = Page().also { Run().apply { meal(soup); failed(null) }.subscribe(it) }

        assertEquals(2, page.events.size, "${page.events}")
        assertTrue("event:pictureFailed" in page.events[1] && "The picture wasn't drawn" in page.events[1], page.events[1])
    }

    @Test
    fun `a run that stops before its meal has failed, and says why, or that it made none`() {
        val page = Page().also { Run().apply { failed(null) }.subscribe(it) }

        assertEquals(1, page.events.size, "${page.events}")
        assertTrue("event:failed" in page.events[0] && "The agent stopped without a meal" in page.events[0], page.events[0])
    }

    private val soup = Meal(listOf("photo.png"), Request("Soup", "Typed"), Ingredients(emptyList(), "No ingredients"),
        Tips(emptyList(), "No tips"), PlannedRecipe(Recipe("Soup", emptyList(), emptyList(), 10), "Recipe"),
        RecipeAudio(null, "Not read aloud"))

    /** The event Embabel sends when [action] has run and made [result]. */
    private fun finished(action: String, result: Any) =
        ActionExecutionStartEvent(
            mock(AgentProcess::class.java).also { `when`(it.lastResult()).thenReturn(result) },
            mock(Action::class.java).also { `when`(it.shortName()).thenReturn(action) },
        ).resultEvent(ActionStatus(Duration.ZERO, ActionStatusCode.SUCCEEDED))
}
