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
 * One name for each kind of ingredient, when several photos (or one photo twice) name it.
 *
 * Two names are the same ingredient when the library says they are the same kind ([DetectedObject.sameKind]): alike
 * in any case and spacing, or one is the other with `s` or `es` added (`egg` and `Eggs`, `tomato` and `tomatoes`).
 * Nothing else is merged: `pepper` and `green pepper`, `milk` and `oat milk`, `cheese` and `cheddar` stay apart, as
 * they may well be different foods.
 */
object IngredientNames {

    /** Each ingredient once, as first named (trimmed), in the order first named. Blank names are left out. */
    fun merged(names: List<String>): List<String> {
        val kept = mutableListOf<String>()
        for (name in names.map(String::trim).filter(String::isNotEmpty))
            if (kept.none { DetectedObject.sameKind(it, name) }) kept += name
        return kept
    }
}
