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

import com.embabel.agent.capabilities.DetectedObject

/**
 * Things in a fridge that aren't food: toothpaste, dish soap and the like. They are kept apart from the ingredients,
 * so they never reach the recipe, the tips or the dish's picture, and Walter can remark on them.
 *
 * The vision model is asked for them on their own ([KIND]), and that is what mostly finds them. This list is a
 * backstop, for when the model names one among the foods anyway: a label is not food when it ends with one of
 * [NAMES], as its last words (`dish soap`, `aa batteries`), each word compared as [DetectedObject.sameKind] compares
 * labels. Its limits: it knows only the names here, so `a bottle of dish soap` or `hand wash` get past it; and it
 * looks only at the end of a name, so that `sponge cake` and `soap nuts` are not caught by `sponge` and `soap` (nor is
 * `soap bottle`).
 */
object NotFood {

    /** What the vision model is asked for, as well as the foods: the things that aren't food. */
    const val KIND = "non-food items (such as cleaning products, toiletries, cosmetics, batteries or medicine)"

    /** Names of things that are never food, each as the last words of a label. */
    val NAMES = listOf(
        "toothpaste", "toothbrush", "mouthwash", "soap", "washing-up liquid", "washing up liquid", "detergent", "bleach",
        "cleaner", "disinfectant", "dishwasher tablet", "battery", "batteries", "medicine", "pill", "painkiller",
        "shampoo", "conditioner", "lotion", "sunscreen", "deodorant", "perfume", "cosmetic", "makeup", "lipstick",
        "nail polish",
    )

    /** Whether the [label] ends with one of [NAMES]. */
    fun named(label: String): Boolean {
        val words = DetectedObject.plain(label).split(' ')
        return NAMES.any { name ->
            val tail = name.split(' ')
            words.size >= tail.size && words.takeLast(tail.size).zip(tail).all { (word, expected) -> DetectedObject.sameKind(word, expected) }
        }
    }

    /**
     * The [foods] and the [notFoods] the model found, sorted: a food named among the not-foods, or by [named], is not
     * food.
     */
    fun split(foods: List<DetectedObject>, notFoods: List<DetectedObject>): Pair<List<DetectedObject>, List<DetectedObject>> {
        val (kept, moved) = foods.partition { food -> !named(food.label) && notFoods.none { DetectedObject.sameKind(it.label, food.label) } }
        return kept to (notFoods + moved)
    }
}
