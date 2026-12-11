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
import com.embabel.agent.capabilities.DirectoryMediaStore
import com.embabel.agent.capabilities.Media
import com.embabel.agent.capabilities.fornax.FornaxCapabilities
import org.junit.jupiter.api.RepeatedTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.condition.EnabledIf
import org.liberationdata.fornax.api.Fornax
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.math.abs
import kotlin.test.assertTrue

/**
 * Finding the ingredients with a real vision model, on a Fornax4j Server or in-process ([LiveFornax]): the foods in each
 * photo are found, and none that isn't there, what isn't food is found apart, and a photo stored on its side has its
 * boxes where the upright one does.
 * The tests of what is found run three times, to show how steady the model is.
 *
 * ```
 * fornax server -m qwen3-vl-4b
 * FORNAX_URL=http://127.0.0.1:54154 mvn -Pintegration-tests verify -pl samples/fridge-to-table -Dtest=FindIngredientsIT
 * FORNAX_IN_PROCESS=true mvn -Pintegration-tests verify -pl samples/fridge-to-table -Dtest=FindIngredientsIT
 * ```
 */
@EnabledIf("com.embabel.sample.fridgetotable.LiveFornax#enabled")
class FindIngredientsIT {

    @TempDir
    lateinit var media: Path

    private fun found(photo: String): List<String> = ingredients(photo).photos.single().found.map { it.label }

    private fun ingredients(photo: String): Ingredients {
        val models = Models(ModelChoices(chat = "unused", detection = "qwen3-vl-4b"), CapabilityRegistry(listOf(fornax)), LiveFornax.url)
        val agent = FridgeToTableAgent(fornax, fornax, fornax, fornax, fornax, DirectoryMediaStore(media), models, CookingNotes.bundled(), DishSettings(), SpeechChoices())
        val picture = Media(checkNotNull(javaClass.getResource("/$photo")).readBytes(), Media.JPEG)
        val ingredients = agent.findIngredients(FridgePhotos(listOf(FridgePhoto(picture, photo))))
        println("$photo: ${ingredients.note}: ${ingredients.photos.single().found.joinToString { "${it.label} ${it.box}" }}")
        assertTrue(ingredients.ran, ingredients.note)
        return ingredients
    }

    @RepeatedTest(3)
    fun `a home fridge without eggs or cheese has what's there found, and no egg or cheese`() {
        val labels = found("fridge-at-home.jpg")

        for (absent in listOf("egg", "cheese")) assertTrue(labels.none { absent in it }, "found $labels")
        for (expected in listOf("milk", "carrot")) assertTrue(labels.any { expected in it }, "found $labels")
    }

    @Test
    fun `the same photo stored on its side, as a phone stores it, has its boxes in the same places`() {
        val plain = ingredients("fridge.jpg").photos.single().found
        val turned = ingredients("fridge-turned.jpg").photos.single().found

        for (food in listOf("egg", "lemon", "pepper")) {
            val want = plain.first { food in it.label }.box
            val got = turned.first { food in it.label }.box
            val apart = maxOf(abs(want.left - got.left), abs(want.top - got.top), abs(want.right - got.right), abs(want.bottom - got.bottom))
            assertTrue(apart < 0.05, "$food: $got on the turned photo, $want on the plain one")
        }
    }

    @RepeatedTest(3)
    fun `toothpaste and dish soap among the food are found as not food, and never as ingredients`() {
        val ingredients = ingredients("fridge-not-food.jpg")
        println("not food: ${ingredients.notFood}")

        for (expected in listOf("toothpaste", "soap")) {
            assertTrue(ingredients.notFood.any { expected in it }, "not food: ${ingredients.notFood}")
            assertTrue(ingredients.names.none { expected in it }, "ingredients: ${ingredients.names}")
        }
        for (expected in listOf("egg", "tomato", "carrot")) assertTrue(ingredients.names.any { expected in it }, "ingredients: ${ingredients.names}")
    }

    @RepeatedTest(3)
    fun `the fridge made for the sample still has its foods found`() {
        val labels = found("fridge.jpg")

        for (expected in listOf("egg", "cheese", "tomato", "lemon")) assertTrue(labels.any { expected in it }, "found $labels")
    }

    companion object {
        /** One Fornax for the tests: in-process, each keeps its own models. */
        private val opened: Fornax by lazy { Fornax.open(LiveFornax.config!!) }
        private val fornax by lazy { FornaxCapabilities(opened, LiveFornax.url) }

        @JvmStatic
        @AfterAll
        fun close() = opened.close()
    }
}
