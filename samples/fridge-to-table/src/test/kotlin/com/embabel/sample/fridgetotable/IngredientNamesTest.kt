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

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class IngredientNamesTest {

    @Test
    fun `case, surrounding spaces and runs of spaces don't make another ingredient`() {
        assertEquals(listOf("Spring onion"), IngredientNames.merged(listOf("Spring onion", " spring  onion ", "SPRING ONION")))
    }

    @Test
    fun `a name and its plural with s or es are one ingredient, as first named`() {
        assertEquals(listOf("eggs"), IngredientNames.merged(listOf("eggs", "egg")))
        assertEquals(listOf("egg"), IngredientNames.merged(listOf("egg", "Eggs")))
        assertEquals(listOf("tomatoes", "cherry tomato"), IngredientNames.merged(listOf("tomatoes", "cherry tomato", "tomato", "cherry tomatoes")))
    }

    @Test
    fun `different foods are kept apart, even when one name holds the other`() {
        val apart = listOf("pepper", "green pepper", "milk", "oat milk", "cheese", "cheddar", "pea", "peach", "lime", "lemon", "ham", "hamburger")

        assertEquals(apart, IngredientNames.merged(apart))
    }

    @Test
    fun `blank names are left out, and the order is the order first named`() {
        assertEquals(listOf("spinach", "carrots", "lemon"), IngredientNames.merged(listOf("spinach", "", "  ", "carrots", "Spinach", "lemon", "carrot")))
    }
}
