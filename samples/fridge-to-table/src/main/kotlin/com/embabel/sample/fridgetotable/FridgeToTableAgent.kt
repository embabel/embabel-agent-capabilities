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

import com.embabel.agent.api.annotation.AchievesGoal
import com.embabel.agent.api.annotation.Action
import com.embabel.agent.api.annotation.Agent
import com.embabel.agent.api.common.OperationContext
import com.embabel.agent.capabilities.Box
import com.embabel.agent.capabilities.CapabilityUnavailableException
import com.embabel.agent.capabilities.DetectedObject
import com.embabel.agent.capabilities.DetectionRequest
import com.embabel.agent.capabilities.ImageGeneration
import com.embabel.agent.capabilities.ImageRequest
import com.embabel.agent.capabilities.MediaStore
import com.embabel.agent.capabilities.ObjectDetection
import com.embabel.agent.capabilities.RerankRequest
import com.embabel.agent.capabilities.Reranking
import com.embabel.agent.capabilities.SpeechRequest
import com.embabel.agent.capabilities.SpeechSynthesis
import com.embabel.agent.capabilities.Transcription
import com.embabel.agent.capabilities.TranscriptionRequest
import org.slf4j.LoggerFactory

/**
 * From photos of the fridge and a request to a recipe, the recipe read aloud, and a picture of the dish.
 *
 * Each action uses one capability, and Embabel plans the order from what each takes and makes. The picture, the
 * slowest step, takes the [Meal] (everything else), so it is drawn last and the meal can be shown while it is. A model that is
 * missing or can't run makes only its own step say so: the others carry on with what they have.
 */
@Agent(description = "Plan a meal from photos of the fridge and a request, typed or spoken")
class FridgeToTableAgent(
    private val transcription: Transcription,
    private val detection: ObjectDetection,
    private val reranking: Reranking,
    private val images: ImageGeneration,
    private val speech: SpeechSynthesis,
    private val store: MediaStore,
    private val models: Models,
    private val notes: CookingNotes,
    private val dish: DishSettings,
    private val speaking: SpeechChoices,
) {

    private val logger = LoggerFactory.getLogger(FridgeToTableAgent::class.java)

    /** A spoken request becomes text. A typed one is already a [Request], so this doesn't run. */
    @Action
    fun transcribeRequest(voice: VoiceNote): Request = using(
        Step.TRANSCRIBE,
        unavailable = { Request("", "Not written down: $it", ran = false) },
    ) { model, named ->
        val heard = transcription.transcribe(TranscriptionRequest(voice.audio, model, language = "en"))
        Request(heard.text.trim(), "Written down by $named")
    }

    /**
     * The ingredients in the photos, each photo looked at on its own ([findIn]) and marked with a box round each
     * ingredient, then the names merged across the photos ([Ingredients.names]).
     */
    @Action
    fun findIngredients(photos: FridgePhotos): Ingredients = using(
        Step.FIND,
        unavailable = { Ingredients(emptyList(), "No ingredients found: $it", ran = false) },
    ) { model, named ->
        val found = Ingredients(photos.photos.map { findIn(it, model) }, note = "")
        val inPhotos = if (found.photos.size > 1) " in ${found.photos.size} photos" else ""
        found.copy(note = "${counted(found.names.size)} found$inPhotos by $named")
    }

    /**
     * The ingredients in one photo, and the photo with a box round each. The model first says which foods it sees,
     * then boxes only those: asked to find a food by name, it tends to box something for it, there or not. It is then
     * asked, the same way, for what isn't food ([NotFood.KIND]), and the two are sorted ([NotFood.split]), so that
     * toothpaste the model took for food is still not an ingredient.
     */
    private fun findIn(photo: FridgePhoto, model: String): PhotoIngredients {
        val (found, notFood) = NotFood.split(
            placed(detection.detectObjects(DetectionRequest(photo.picture, model, kind = FOODS))),
            placed(detection.detectObjects(DetectionRequest(photo.picture, model, kind = NotFood.KIND))),
        )
        val marked = if (found.isEmpty()) null else store.save(MarkedPhoto.mark(photo.picture, found)).id
        return PhotoIngredients(photo.id, found, marked, notFood)
    }

    /** The cooking notes that best fit the request and what's in the fridge. */
    @Action
    fun pickTips(request: Request, ingredients: Ingredients): Tips = using(
        Step.TIPS,
        unavailable = { Tips(emptyList(), "No tips: $it", ran = false) },
    ) { model, named ->
        val query = listOf(request.text, ingredients.names.joinToString(", ").ifEmpty { null })
            .filter { !it.isNullOrBlank() }
            .joinToString(". ")
            .ifBlank { "A simple meal" }
        val best = reranking.rerank(RerankRequest(query, notes.notes, model, topN = TIPS))
        Tips(best.map { it.document }, "Tips picked by $named")
    }

    /** The chat model writes the recipe from what was found, what was asked, and the tips. */
    @Action
    fun planRecipe(request: Request, ingredients: Ingredients, tips: Tips, context: OperationContext): PlannedRecipe {
        val chat = models.forStep(Step.PLAN)
        val recipe = context.ai().withLlm(chat.model!!).createObject(
            """
            Plan one dish for a home cook.
            ${if (request.text.isNotBlank()) "They asked: ${request.text}" else if (request.ran) "They didn't ask for anything in particular." else "They asked by voice, but it couldn't be written down."}
            In their fridge: ${ingredients.names.joinToString(", ").ifEmpty { if (ingredients.ran) "nothing that could be recognised" else "unknown (the photos couldn't be read)" }}.
            Use mostly what's in the fridge, plus common pantry staples such as oil, salt, flour and spices.
            ${if (tips.chosen.isEmpty()) "" else "Where they fit, follow these notes:\n" + tips.chosen.joinToString("\n") { "- $it" }}
            Keep it to at most eight short steps.
            """.trimIndent(),
            Recipe::class.java,
        )
        return PlannedRecipe(recipe, "Recipe written by ${chat.named}")
    }

    /**
     * A picture of the finished dish. It is drawn for the [meal], after it, so that the recipe and its reading are
     * never kept waiting for the picture. A picture that fails, for whatever reason, says why and fails nothing else.
     */
    @Action
    fun drawDish(meal: Meal): DishPicture = try {
        using(Step.DRAW, unavailable = { DishPicture(null, "No picture: $it", ran = false) }) { model, named ->
            val recipe = meal.recipe.recipe
            val prompt = "${recipe.title}, made with ${recipe.ingredients.take(6).joinToString(", ")}, freshly plated on a " +
                "simple dish on a wooden kitchen table, soft daylight, appetising food photography"
            val request = ImageRequest(prompt, model, width = dish.size, height = dish.size, steps = dish.steps, cfgScale = dish.cfgScale)
            DishPicture(store.save(images.generateImages(request).first()).id, "Dish drawn by $named")
        }
    } catch (e: Exception) {
        logger.warn("The dish's picture failed", e)
        DishPicture(null, "No picture: ${e.message ?: e.javaClass.simpleName}", ran = false)
    }

    /**
     * The recipe, read aloud: as written, or, as Walter, in words the chat model writes for him, told whether the
     * fridge was [sparse] and what in it isn't food, and spoken at his speed, moved to his pitch ([PitchShift]),
     * then equalised and raised to his peak ([SpeechTone]). Either way, fractions and abbreviations are spoken as words
     * ([SpokenText]); the recipe and Walter's script, as shown, stay as written.
     */
    @Action
    fun readAloud(planned: PlannedRecipe, ingredients: Ingredients, context: OperationContext): RecipeAudio = using(
        Step.READ,
        unavailable = { RecipeAudio(null, "Not read aloud: $it", ran = false) },
    ) { model, named ->
        when (speaking.persona) {
            Persona.PLAIN -> {
                val audio = speech.speak(SpeechRequest(SpokenText.normalise(planned.recipe.spoken()), model))
                RecipeAudio(store.save(audio).id, "Read aloud by $named")
            }
            Persona.WALTER -> {
                val chat = models.forStep(Step.PLAN)
                val words = context.ai().withLlm(chat.model!!).createObject(
                    prompt(WALTER_PROMPT, mapOf("fridge" to fridge(ingredients), "recipe" to planned.recipe.spoken())),
                    SpokenScript::class.java,
                )
                val spoken = speech.speak(SpeechRequest(SpokenText.normalise(words.script), model, voice = speaking.walterSpeaksIn, speed = speaking.walterSpeed))
                val audio = SpeechTone.shape(PitchShift.shift(spoken, speaking.walterPitchSemitones), speaking.walterEq, speaking.walterPeakDbfs)
                RecipeAudio(store.save(audio).id, "Read aloud as Walter by $named, in words by ${chat.named}", intro = words.intro, script = words.script)
            }
        }
    }

    /**
     * What Walter is told about the fridge: when it's [sparse], to say so first, and what's in it that isn't food, to
     * joke about.
     */
    private fun fridge(ingredients: Ingredients): String {
        val food = when {
            !ingredients.ran -> "The photo of their fridge couldn't be read."
            sparse(ingredients) -> "There was hardly anything in their fridge (" +
                (ingredients.names.joinToString(", ").ifEmpty { "nothing recognisable" }) +
                "). Say so first, kindly and in his own words, in the spirit of: " +
                "\"Ohhh, man... not much in there. But that's cool. That's cool. Here's what we do.\""
            else -> "In their fridge: ${ingredients.names.joinToString(", ")}."
        }
        val notFood = ingredients.notFood.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: return food
        return "$food\nAlso in their fridge, and not food: $notFood. Right after the intro, he notices each one, " +
            "saying its name ($notFood), and jokes about finding it in a fridge. They are never ingredients: they go " +
            "nowhere near the food, and he never suggests cooking with them, tasting them or adding them to anything, " +
            "not even as a joke he talks himself out of."
    }

    /** The meal, ready to show: everything but the picture, which is drawn after it. */
    @Action
    fun plate(
        photos: FridgePhotos,
        request: Request,
        ingredients: Ingredients,
        tips: Tips,
        recipe: PlannedRecipe,
        audio: RecipeAudio,
    ) = Meal(photos.photos.map { it.id }, request, ingredients, tips, recipe, audio)

    /**
     * The goal: the [meal] with its [picture]. It takes the picture so that the run isn't over until the dish is
     * drawn (or has said why it wasn't), though the meal was shown before.
     */
    @AchievesGoal(description = "A meal is planned, read aloud and drawn")
    @Action
    fun serve(meal: Meal, picture: DishPicture) = ServedMeal(meal, picture)

    /**
     * Runs [run] with the step's model (its id and its name for the page), or answers [unavailable] with the reason
     * when there is no model for the step, or it can't run now.
     */
    private inline fun <T> using(step: Step, unavailable: (String) -> T, run: (String, String) -> T): T {
        val choice = models.forStep(step)
        val model = choice.model ?: return unavailable(choice.whyNot!!)
        return try {
            run(model, choice.named)
        } catch (e: CapabilityUnavailableException) {
            unavailable("$model can't run now (${e.code})")
        }
    }

    companion object {
        /** What the detection model looks for: the kind of thing it names before it finds them. */
        const val FOODS = "foods and drinks"

        /** A box covering this much of the photo or more says the model couldn't place the food, not where it is. */
        const val WHOLE_PHOTO = 0.9

        /** Two boxes overlapping this much (their shared area over their combined area) are round the same thing. */
        const val SAME_PLACE = 0.8

        /** The lowest score kept, from a model that gives one. Qwen3-VL's boxes have no score. */
        const val MIN_SCORE = 0.3

        /** How many cooking notes to keep. */
        const val TIPS = 3

        /** Fewer kinds of ingredient than this, found across the photos, when they could be read, is a sparse fridge. */
        const val SPARSE = 3

        /** Whether the photos could be read and showed, all together, fewer than [SPARSE] kinds of ingredient. */
        fun sparse(ingredients: Ingredients) = ingredients.ran && ingredients.names.size < SPARSE

        /**
         * The boxes that say where a food is, in the order found. Left out: a box with a score under [MIN_SCORE], a
         * box covering [WHOLE_PHOTO] of the photo or more, and a box at the [SAME_PLACE] as one before it, as when a
         * model names one thing twice (spinach, and lettuce, in the same place): the first name is kept.
         */
        fun placed(found: List<DetectedObject>): List<DetectedObject> =
            found.fold(mutableListOf()) { kept, each ->
                val score = each.score
                val placeable = (score == null || score >= MIN_SCORE) && area(each.box) < WHOLE_PHOTO &&
                    kept.none { overlap(it.box, each.box) >= SAME_PLACE }
                kept.apply { if (placeable) add(each) }
            }

        /** "No ingredients", "1 ingredient", "3 ingredients": each kind once, as [Ingredients.names] lists them. */
        private fun counted(kinds: Int) = when (kinds) {
            0 -> "No ingredients"
            1 -> "1 ingredient"
            else -> "$kinds ingredients"
        }

        private fun area(box: Box) = (box.right - box.left) * (box.bottom - box.top)

        /** The area two boxes share, over the area they cover together: 1 for the same box, 0 for apart. */
        private fun overlap(a: Box, b: Box): Double {
            val shared = (minOf(a.right, b.right) - maxOf(a.left, b.left)).coerceAtLeast(0.0) *
                (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)).coerceAtLeast(0.0)
            return shared / (area(a) + area(b) - shared)
        }
    }
}
