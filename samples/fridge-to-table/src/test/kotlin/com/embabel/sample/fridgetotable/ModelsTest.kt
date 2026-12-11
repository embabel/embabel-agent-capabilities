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

import com.embabel.agent.capabilities.CapabilityRegistry
import com.embabel.common.ai.model.LlmMetadata
import com.embabel.common.ai.model.ModelProvider
import org.mockito.Mockito
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource
import java.net.URI
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** How each step's model is chosen and named. */
class ModelsTest {

    private var fornax = StubFornax()

    @AfterEach
    fun stop() = fornax.close()

    private val choices = ModelChoices(chat = "a-hosted-model", detection = "qwen3-vl-4b", image = "not-on-the-server")

    private fun models(url: URI? = fornax.url, choices: ModelChoices = this.choices) =
        Models(choices, CapabilityRegistry(listOf(fornax.capabilities())), url)

    @Test
    fun `a chosen model on the server is named with where it runs`() {
        assertEquals(Models.Choice("qwen3-vl-4b", "qwen3-vl-4b, on the agent's own GPU", null), models().forStep(Step.FIND))
    }

    @Test
    fun `a step with no model chosen uses the server's readiest one`() {
        assertEquals(Models.Choice("kokoro", "kokoro, on the agent's own GPU", null), models().forStep(Step.READ))
    }

    @Test
    fun `a chosen model the server lacks is not used, and says so`() {
        assertEquals(Models.Choice(null, "not-on-the-server", "not-on-the-server isn't on the Fornax4j server"), models().forStep(Step.DRAW))
    }

    @Test
    fun `a step the server has no model for says so`() {
        fornax.close()
        fornax = StubFornax(models = emptyMap())

        val choice = models().forStep(Step.TIPS)

        assertNull(choice.model)
        assertEquals("none", choice.named)
        assertEquals("there is no rerank model on the Fornax4j server", choice.whyNot)
    }

    @Test
    fun `the chat model is the one chosen, named by where it runs only if the server serves it`() {
        assertEquals(Models.Choice("a-hosted-model", "a-hosted-model", null), models().forStep(Step.PLAN))
        assertEquals("kokoro, on the agent's own GPU", models().named("kokoro"))
    }

    @Test
    fun `a hosted chat model is named with the provider Embabel's configuration gives it, and never as on the agent's GPU`() {
        val hosted = Models(choices, CapabilityRegistry(listOf(fornax.capabilities())), fornax.url) { if (it == "a-hosted-model") "a-provider" else null }

        assertEquals("a-hosted-model, hosted by a-provider", hosted.forStep(Step.PLAN).named)
        assertEquals("another-model", hosted.named("another-model"))
        assertEquals("kokoro, ${Models.ON_THE_AGENTS_GPU}", hosted.named("kokoro"))
    }

    @Test
    fun `the application's own wiring finds a configured model's provider by the id it is chosen by`() {
        val llms = Mockito.mock(ModelProvider::class.java)
        Mockito.`when`(llms.listModels()).thenReturn(listOf(LlmMetadata.create("another-model", "other-provider"), LlmMetadata.create("a-hosted-model", "a-provider")))
        val registry = CapabilityRegistry(listOf(fornax.capabilities()))

        val wired = FridgeToTableApplication().models(choices, registry, fornax.capabilities(), llms)

        assertEquals("a-hosted-model, hosted by a-provider", wired.forStep(Step.PLAN).named)
        assertEquals("kokoro, ${Models.ON_THE_AGENTS_GPU}", wired.named("kokoro"))
    }

    @Test
    fun `models on another computer are named so`() {
        assertEquals("kokoro, on example.org", models(URI.create("http://example.org:54154")).named("kokoro"))
        assertEquals("kokoro, on the Fornax4j server", models(URI.create("http://gpu_box:54154")).named("kokoro"), "a host Java can't parse")
    }

    @Test
    fun `models run in-process are on the agent's own GPU, as on a server on its own machine`() {
        assertEquals("kokoro, ${Models.ON_THE_AGENTS_GPU}", models(url = null).named("kokoro"))
        assertEquals(Models.Choice("qwen3-vl-4b", "qwen3-vl-4b, on the agent's own GPU", null), models(url = null).forStep(Step.FIND))
    }

    @Test
    fun `in-process, a chosen model not on disk is used, as it is downloaded on its first use`() {
        assertEquals(
            Models.Choice("not-on-the-server", "not-on-the-server, on the agent's own GPU", null),
            models(url = null).forStep(Step.DRAW),
        )
    }

    @Test
    fun `in-process, a step with no model chosen and none on disk says so`() {
        fornax.close()
        fornax = StubFornax(models = emptyMap())

        assertEquals("there is no rerank model downloaded on this machine", models(url = null).forStep(Step.TIPS).whyNot)
    }

    @Test
    fun `every step is named by its action`() {
        assertEquals(Step.entries.map { it.action }, models().bySteps().keys.toList())
    }

    @Test
    fun `a dish picture's size and steps must be positive, and steps may be left to the model`() {
        assertThrows<IllegalArgumentException> { DishSettings(size = 0) }
        assertThrows<IllegalArgumentException> { DishSettings(steps = 0) }
        assertNull(DishSettings(steps = null).steps)
        assertThrows<IllegalArgumentException> { DishSettings(cfgScale = 0.0) }
    }

    @Test
    fun `the dish settings for flux2-klein, as the README gives them, bind`() {
        val settings = mapOf("fridge-to-table.dish.size" to "768", "fridge-to-table.dish.steps" to "12", "fridge-to-table.dish.cfg-scale" to "4")

        val dish = Binder(MapConfigurationPropertySource(settings)).bind("fridge-to-table.dish", DishSettings::class.java).get()

        assertEquals(DishSettings(size = 768, steps = 12, cfgScale = 4.0), dish)
    }
}
