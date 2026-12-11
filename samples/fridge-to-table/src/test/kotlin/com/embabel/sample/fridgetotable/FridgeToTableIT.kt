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

import org.junit.jupiter.api.RepeatedTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIf
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The whole flow with real models, on a Fornax4j Server or in-process ([LiveFornax]): the bundled photo and voice note
 * in, a meal out; and a photo with toothpaste and dish soap in it, which stay out of the recipe and into Walter's
 * words, three times, to show how steady the models are. The chat model is on a Fornax4j Server either way (the
 * `local` profile; `CHAT_MODEL`, default `qwen3-4b`, at `CHAT_SERVER`, default `FORNAX_URL`):
 *
 * ```
 * fornax server -m qwen3-vl-4b -m whisper-base.en -m kokoro -m z-image-turbo -m qwen3-4b \
 *     -m ggml-org/Qwen3-Reranker-0.6B-Q8_0-GGUF:qwen3-reranker-0.6b-q8_0.gguf
 * FORNAX_URL=http://127.0.0.1:54154 mvn -Pintegration-tests verify -pl samples/fridge-to-table
 *
 * fornax server -m qwen3-4b      # the chat model alone: the others run in the test's JVM
 * FORNAX_IN_PROCESS=true CHAT_SERVER=http://127.0.0.1:54154 mvn -Pintegration-tests verify -pl samples/fridge-to-table
 * ```
 */
@EnabledIf("com.embabel.sample.fridgetotable.LiveFornax#enabled")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class FridgeToTableIT {

    @LocalServerPort
    var port = 0

    @Test
    fun `a photo of the fridge and a voice note become a meal`() {
        val client = RunClient("http://127.0.0.1:$port", Duration.ofMinutes(15))
        val photo = checkNotNull(javaClass.getResource("/fridge.jpg")).readBytes()
        val voice = checkNotNull(javaClass.getResource("/request.wav")).readBytes()

        val events = client.events(client.start(photo to "image/jpeg", voice = voice to "audio/wav"))

        val last = events.last()
        assertEquals("picture", last.name, "the run ended with ${last.json}")
        val steps = events.filter { it.name == "step" }.associate { it.json["step"].asString() to it.json }
        for (step in Step.entries) assertEquals("done", steps.getValue(step.action)["state"].asString(), "${step.action}: ${steps[step.action]}")

        val meal = events.single { it.name == "meal" }.json
        assertTrue("vegetarian" in meal["request"]["text"].asString().lowercase(), "heard ${meal["request"]}")
        val marked = meal["ingredients"]["photos"][0]
        val labels = marked["found"].values().map { it["label"].asString() }
        for (expected in listOf("egg", "tomato", "lemon")) assertTrue(labels.any { it.contains(expected) }, "found $labels")
        assertEquals(3, meal["tips"]["chosen"].size())
        val recipe = meal["recipe"]["recipe"]
        assertTrue(recipe["title"].asString().isNotBlank() && recipe["steps"].size() > 0, "wrote $recipe")
        assertEquals("image/png", client.media(marked["markedPhotoId"].asString()))
        assertEquals("image/png", client.media(last.json["id"].asString()))
        assertEquals("audio/wav", client.media(meal["audio"]["id"].asString()))
        println(events.filter { it.name == "step" && it.json["state"].asString() == "done" }.joinToString("\n") { it.json["note"].asString() })
        println(meal)
        println(last.json)
    }

    @RepeatedTest(3)
    fun `toothpaste and dish soap in the fridge stay out of the recipe, and Walter remarks on them`() {
        val client = RunClient("http://127.0.0.1:$port", Duration.ofMinutes(15))
        val photo = checkNotNull(javaClass.getResource("/fridge-not-food.jpg")).readBytes()

        val events = client.events(client.start(photo to "image/jpeg", request = "Something quick"))

        val meal = events.single { it.name == "meal" }.json
        val notFood = meal["ingredients"]["notFood"].values().map { it.asString() }
        val recipe = meal["recipe"]["recipe"].let { (it["ingredients"].values() + it["steps"].values()).joinToString(" ") { each -> each.asString() }.lowercase() }
        val script = meal["audio"]["script"].asString()
        println("not food: $notFood\nrecipe: $recipe\nWalter: $script")
        for (thing in listOf("toothpaste", "soap")) {
            assertTrue(notFood.any { thing in it }, "not food: $notFood")
            assertFalse(thing in recipe, recipe)
            assertTrue(thing in script.lowercase(), script)
        }
    }
}
