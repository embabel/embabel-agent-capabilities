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
import com.embabel.agent.capabilities.Media
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonPropertyDescription

/*
 * What the agent works with. The inputs come from the person using it; each action adds one more.
 */

/** A photo of what's in the fridge. [id] is where it's kept in the MediaStore. */
class FridgePhoto(@get:JsonIgnore val picture: Media, val id: String)

/** The photos of the fridge for one run, one shelf or drawer each: at least one, at most [MAX]. */
class FridgePhotos(val photos: List<FridgePhoto>) {
    init {
        require(photos.size in 1..MAX) { "One to $MAX photos, not ${photos.size}" }
    }

    companion object {
        /** The most photos one run takes. */
        const val MAX = 4
    }
}

/** A spoken request, still to be written down. */
class VoiceNote(@get:JsonIgnore val audio: Media)

/**
 * What a step did, as the page shows it: "3 ingredients found by qwen3-vl-4b, on the agent's own GPU".
 *
 * @property ran false when the step's model was missing or couldn't run, and [note] says why
 */
interface StepOutcome {
    val note: String
    val ran: Boolean
}

/**
 * What the person asked for, typed or written down from their voice note. Blank when they asked for nothing.
 *
 * @property note where it came from: "Typed", "None" (neither typed nor spoken), or the transcription step's note
 */
data class Request(val text: String, override val note: String, override val ran: Boolean = true) : StepOutcome

/**
 * The ingredients in one photo, with where each one is.
 *
 * @property photoId the photo, in the MediaStore
 * @property markedPhotoId the photo with a labelled box round each ingredient, in the MediaStore; null when none were found
 * @property notFood what else is in the photo that isn't food, such as toothpaste ([NotFood]): never an ingredient
 */
data class PhotoIngredients(
    val photoId: String,
    val found: List<DetectedObject>,
    val markedPhotoId: String?,
    val notFood: List<DetectedObject> = emptyList(),
)

/** The ingredients in the photos, photo by photo; empty when none could be looked at. */
data class Ingredients(
    val photos: List<PhotoIngredients>,
    override val note: String,
    override val ran: Boolean = true,
) : StepOutcome {

    /**
     * Each kind of ingredient once, across the photos, in the order first found ([IngredientNames.merged]). Never one
     * that isn't food: one [NotFood.named], or found as not food in any photo, is left out.
     */
    @get:JsonIgnore
    val names: List<String> get() = notFood.let { notFood ->
        IngredientNames.merged(photos.flatMap { photo -> photo.found.map { it.label } })
            .filter { name -> !NotFood.named(name) && notFood.none { DetectedObject.sameKind(it, name) } }
    }

    /**
     * Each kind of thing that isn't food once, across the photos, in the order first found: "toothpaste". With them,
     * any among the foods that [NotFood.named] says isn't food.
     */
    val notFood: List<String> get() = IngredientNames.merged(
        photos.flatMap { photo -> photo.notFood.map { it.label } + photo.found.map { it.label }.filter(NotFood::named) },
    )
}

/** The cooking notes that best fit the request and the ingredients, best first. */
data class Tips(val chosen: List<String>, override val note: String, override val ran: Boolean = true) : StepOutcome

/** A recipe, as the chat model writes it. */
data class Recipe(
    @field:JsonPropertyDescription("The dish's name, short")
    val title: String,
    @field:JsonPropertyDescription("The ingredients used, each with its amount, such as: 2 eggs")
    val ingredients: List<String>,
    @field:JsonPropertyDescription("The method, one short step per entry, in order")
    val steps: List<String>,
    @field:JsonPropertyDescription("Minutes from start to table")
    val minutes: Int,
) {
    /** The recipe as it is read aloud. */
    fun spoken(): String = buildString {
        append("$title. Ready in about $minutes minutes. ")
        append("You will need: ${ingredients.joinToString(", ")}. ")
        steps.forEachIndexed { i, step -> append("Step ${i + 1}. $step ") }
    }.trim()
}

/** The recipe and who wrote it. */
data class PlannedRecipe(val recipe: Recipe, override val note: String) : StepOutcome {
    override val ran get() = true
}

/** A picture of the finished dish, in the MediaStore; [id] is null when none could be made. */
data class DishPicture(val id: String?, override val note: String, override val ran: Boolean = true) : StepOutcome

/**
 * The recipe read aloud, in the MediaStore; [id] is null when it couldn't be read.
 *
 * @property intro the reader's first words, for the page, when a persona reads it; null when it's read as written
 * @property script everything a persona says, when one reads it; null when it's read as written
 */
data class RecipeAudio(
    val id: String?,
    override val note: String,
    override val ran: Boolean = true,
    val intro: String? = null,
    val script: String? = null,
) : StepOutcome

/**
 * The meal: everything the agent made but the dish's picture. It is sent to the page as soon as it is ready, and the
 * picture is drawn after it, so that nobody waits for the picture to read the recipe.
 */
data class Meal(
    val photoIds: List<String>,
    val request: Request,
    val ingredients: Ingredients,
    val tips: Tips,
    val recipe: PlannedRecipe,
    val audio: RecipeAudio,
)

/** The [meal] with its [picture]: the goal. */
data class ServedMeal(val meal: Meal, val picture: DishPicture)
