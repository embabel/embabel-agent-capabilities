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

import com.embabel.agent.capabilities.Box
import com.embabel.agent.capabilities.DetectedObject
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotFoodTest {

    private fun found(vararg labels: String) = labels.map { DetectedObject(it, Box(0.1, 0.1, 0.2, 0.2)) }

    @Test
    fun `a name ending in a thing that is never food is not food, in any case, spacing or plural`() {
        for (label in listOf("toothpaste", "Dish Soap", "dish  soap", "AA batteries", "battery", "washing-up liquid", "washing up liquid", "pills", "nail polish"))
            assertTrue(NotFood.named(label), label)
    }

    @Test
    fun `food is food, even when a not-food word comes first, and a name it doesn't know gets past`() {
        for (label in listOf("eggs", "sponge cake", "soap nuts", "lemon", "liquid", "polish sausage", "hand wash"))
            assertFalse(NotFood.named(label), label)
    }

    @Test
    fun `dish soap among the foods is moved to what isn't food, as is a food the model also named as not food`() {
        val (foods, notFoods) = NotFood.split(found("eggs", "dish soap", "Lotion", "milk"), found("toothpaste", "milks"))

        assertEquals(listOf("eggs"), foods.map { it.label })
        assertEquals(listOf("toothpaste", "milks", "dish soap", "Lotion", "milk"), notFoods.map { it.label })
    }

    @Test
    fun `the ingredients never name what isn't food, though another photo had it among its foods`() {
        val ingredients = Ingredients(
            listOf(
                PhotoIngredients("top.png", found("eggs", "toothpaste"), null),
                PhotoIngredients("door.png", found("ketchup", "hand wash"), null, notFood = found("Hand wash")),
            ),
            "Ingredients found",
        )

        assertEquals(listOf("eggs", "ketchup"), ingredients.names)
        assertEquals(listOf("toothpaste", "Hand wash"), ingredients.notFood)
    }
}
