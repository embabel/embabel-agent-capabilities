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
import com.embabel.agent.capabilities.CapabilityRegistry
import com.embabel.agent.capabilities.DetectedObject
import com.embabel.agent.capabilities.DirectoryMediaStore
import com.embabel.agent.capabilities.Media
import com.embabel.agent.capabilities.fornax.FornaxCapabilities
import com.embabel.agent.test.unit.FakeOperationContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.nio.file.Path
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource
import javax.sound.sampled.AudioSystem
import kotlin.math.abs
import kotlin.math.log10
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Each action against a stub Fornax4j server. */
class FridgeToTableAgentTest {

    @TempDir
    lateinit var media: Path

    private var fornax = StubFornax()

    @AfterEach
    fun stop() = fornax.close()

    /** As the app's own settings: every model named but the reranker, which the server picks. */
    private val choices = ModelChoices(
        chat = "a-hosted-model", detection = "qwen3-vl-4b", transcription = "whisper-base.en", image = "z-image-turbo", speech = "kokoro",
    )

    private val store by lazy { DirectoryMediaStore(media) }

    private fun agent(server: StubFornax = fornax, dish: DishSettings = DishSettings(), speaking: SpeechChoices = SpeechChoices(), hostOf: (String) -> String? = { null }): FridgeToTableAgent {
        if (server !== fornax) {
            fornax.close()
            fornax = server
        }
        val provider = FornaxCapabilities(server.url)
        val models = Models(choices, CapabilityRegistry(listOf(provider)), server.url, hostOf)
        return FridgeToTableAgent(provider, provider, provider, provider, provider, store, models, CookingNotes.bundled(), dish, speaking)
    }

    private val photo by lazy { FridgePhoto(Media.png(StubFornax.PICTURE), "photo.png") }

    private val photos by lazy { FridgePhotos(listOf(photo)) }

    private val eggsAndSpinach = Ingredients(
        listOf(
            PhotoIngredients(
                "photo.png",
                listOf(DetectedObject("eggs", Box(0.1, 0.2, 0.3, 0.4)), DetectedObject("spinach", Box(0.5, 0.2, 0.7, 0.6)), DetectedObject("eggs", Box(0.3, 0.2, 0.4, 0.4))),
                null,
            ),
        ),
        "2 ingredients found by qwen3-vl-4b, on the agent's own GPU",
    )

    private val omelette = PlannedRecipe(
        Recipe("Spinach omelette", listOf("3 eggs", "spinach"), listOf("Beat the eggs.", "Cook them with the spinach."), 15),
        "Recipe written by a-hosted-model",
    )

    /** The meal the dish is drawn for: the [omelette], read aloud. */
    private fun mealOf(planned: PlannedRecipe) = Meal(
        listOf("photo.png"), Request("Something quick", "Typed"), eggsAndSpinach, Tips(emptyList(), "No tips", ran = false), planned,
        RecipeAudio("recipe.wav", "Read aloud"),
    )

    @Test
    fun `a voice note is written down, and says by which model`() {
        val request = agent().transcribeRequest(VoiceNote(Media.wav(StubFornax.WAV)))

        assertEquals(StubFornax.HEARD, request.text)
        assertEquals("Written down by whisper-base.en, on the agent's own GPU", request.note)
        assertTrue(request.ran)
        assertTrue("name=\"model\"\r\n\r\nwhisper-base.en" in fornax.bodies.getValue("/v1/audio/transcriptions"))
    }

    @Test
    fun `the ingredients are found, and the photo is marked with them`() {
        val ingredients = agent().findIngredients(photos)

        assertEquals(listOf("eggs", "spinach"), ingredients.names)
        val looked = ingredients.photos.single()
        assertEquals("photo.png", looked.photoId)
        assertEquals(Box(0.1, 0.2, 0.3, 0.4), looked.found.first().box)
        assertEquals("2 ingredients found by qwen3-vl-4b, on the agent's own GPU", ingredients.note)
        val marked = assertNotNull(store.load(assertNotNull(looked.markedPhotoId)))
        assertEquals(Media.PNG, marked.mimeType)
    }

    @Test
    fun `each of several photos is looked at and marked on its own, and the names are merged across them`() {
        val shelves = FridgePhotos(listOf("top.png", "middle.png", "drawer.png").map { FridgePhoto(Media.png(StubFornax.PICTURE), it) })

        val ingredients = agent().findIngredients(shelves)

        // Three questions to the model for each photo: which foods it sees, where each one is, and what it sees that
        // isn't food (none, so no boxes for those)
        assertEquals(9, fornax.paths.count { it == "/v1/chat/completions" })
        assertEquals(listOf("top.png", "middle.png", "drawer.png"), ingredients.photos.map { it.photoId })
        assertTrue(ingredients.photos.all { it.found.size == 2 }, "${ingredients.photos}")
        val marked = ingredients.photos.map { assertNotNull(it.markedPhotoId) }
        assertEquals(3, marked.distinct().size)
        marked.forEach { assertEquals(Media.PNG, store.load(it)?.mimeType) }
        // The stub finds the same eggs and spinach on every shelf: two kinds in all
        assertEquals(listOf("eggs", "spinach"), ingredients.names)
        assertEquals("2 ingredients found in 3 photos by qwen3-vl-4b, on the agent's own GPU", ingredients.note)
    }

    @Test
    fun `a run takes one to four photos`() {
        assertEquals("One to 4 photos, not 0", assertFailsWith<IllegalArgumentException> { FridgePhotos(emptyList()) }.message)
        assertEquals("One to 4 photos, not 5", assertFailsWith<IllegalArgumentException> { FridgePhotos(List(5) { photo }) }.message)
        assertEquals(4, FridgePhotos(List(4) { photo }).photos.size)
    }

    @Test
    fun `the ingredients are named once across photos, egg in one and eggs in another`() {
        val ingredients = Ingredients(
            listOf(
                PhotoIngredients("top.png", listOf(DetectedObject("Eggs", Box(0.1, 0.1, 0.2, 0.2)), DetectedObject("tomato", Box(0.3, 0.1, 0.4, 0.2))), "top-marked.png"),
                PhotoIngredients("drawer.png", listOf(DetectedObject("egg", Box(0.1, 0.1, 0.2, 0.2)), DetectedObject("tomatoes ", Box(0.5, 0.5, 0.6, 0.6)), DetectedObject("green pepper", Box(0.7, 0.7, 0.8, 0.8))), "drawer-marked.png"),
            ),
            "Found",
        )

        assertEquals(listOf("Eggs", "tomato", "green pepper"), ingredients.names)
    }

    @Test
    fun `the tips are the reranker's best three of the bundled notes`() {
        val notes = CookingNotes.bundled().notes

        val tips = agent().pickTips(Request("Something quick", "Typed"), eggsAndSpinach)

        assertEquals(listOf(notes[2], notes[0], notes[4]), tips.chosen)
        assertEquals("Tips picked by qwen3-reranker-0.6b, on the agent's own GPU", tips.note)
        val sent = fornax.bodies.getValue("/v1/rerank")
        assertTrue("\"query\":\"Something quick. eggs, spinach\"" in sent, sent)
        assertTrue("\"top_n\":3" in sent, sent)
    }

    @Test
    fun `with nothing asked and nothing found, the tips are for a simple meal`() {
        agent().pickTips(Request("", "Typed"), Ingredients(emptyList(), "No ingredients found"))

        assertTrue("\"query\":\"A simple meal\"" in fornax.bodies.getValue("/v1/rerank"))
    }

    @Test
    fun `the chat model writes the recipe from the request, the ingredients and the tips`() {
        val context = FakeOperationContext()
        context.expectResponse(omelette.recipe)

        val planned = agent().planRecipe(Request("Something quick", "Typed"), eggsAndSpinach, Tips(listOf("Salt eggs late."), "Tips picked"), context)

        assertEquals(omelette.recipe, planned.recipe)
        assertEquals("Recipe written by a-hosted-model", planned.note)
        val prompt = context.llmInvocations.single().prompt
        for (expected in listOf("Something quick", "eggs, spinach", "Salt eggs late.")) assertTrue(expected in prompt, prompt)
        assertEquals("a-hosted-model", context.llmInvocations.single().interaction.llm.model)
    }

    @Test
    fun `the dish is drawn at the set size, sampling steps and guidance, by default 512x512 at 8 steps and a scale of 1`() {
        agent().drawDish(mealOf(omelette))
        val drawn = jacksonObjectMapper().readTree(fornax.bodies.getValue("/v1/images/generations"))
        assertEquals("512x512", drawn["size"].asString())
        assertEquals(8, drawn["steps"].asInt())
        assertEquals(1.0, drawn["cfg_scale"].asDouble())

        agent(dish = DishSettings(size = 768, steps = null, cfgScale = null)).drawDish(mealOf(omelette))
        val drawnByDefault = jacksonObjectMapper().readTree(fornax.bodies.getValue("/v1/images/generations"))
        assertEquals("768x768", drawnByDefault["size"].asString())
        assertFalse(drawnByDefault.has("steps"), drawnByDefault.toString())
        assertFalse(drawnByDefault.has("cfg_scale"), drawnByDefault.toString())
    }

    @Test
    fun `the dish is drawn and saved`() {
        val picture = agent().drawDish(mealOf(omelette))

        assertEquals("Dish drawn by z-image-turbo, on the agent's own GPU", picture.note)
        assertEquals(Media.png(StubFornax.PICTURE), store.load(assertNotNull(picture.id)))
        assertTrue("Spinach omelette, made with 3 eggs, spinach" in fornax.bodies.getValue("/v1/images/generations"))
    }

    @Test
    fun `a picture that fails says why, and doesn't stop the run`() {
        val server = StubFornax().also { it.failing += "/v1/images/generations" }

        val picture = agent(server).drawDish(mealOf(omelette))

        assertEquals(DishPicture(null, "No picture: The model failed", ran = false), picture)
    }

    @Test
    fun `plain, the recipe is read aloud as written, in the default voice, and saved`() {
        val context = FakeOperationContext()

        val audio = agent().readAloud(omelette, eggsAndSpinach, context)

        assertEquals("Read aloud by kokoro, on the agent's own GPU", audio.note)
        assertNull(audio.intro)
        assertNull(audio.script)
        assertEquals(Media.WAV, store.load(assertNotNull(audio.id))?.mimeType)
        val sent = fornax.bodies.getValue("/v1/audio/speech")
        assertTrue("Step 2. Cook them with the spinach." in sent, sent)
        assertFalse("\"voice\"" in sent, sent)
        assertTrue(context.llmInvocations.isEmpty())
    }

    private val walter = SpeechChoices(Persona.WALTER, walterVoice = "am_test")

    private val walterSays = SpokenScript("Hey, OK, eggs and greens, man.", "Hey, OK, eggs and greens, man. Beat three eggs, real easy.")

    /** What Walter's prompt is, for these ingredients. */
    private fun walterPrompt(ingredients: Ingredients): String = FakeOperationContext().run {
        expectResponse(walterSays)
        agent(speaking = walter).readAloud(omelette, ingredients, this)
        llmInvocations.single().prompt
    }

    @Test
    fun `what isn't food is found apart, even when the model takes it for food, and never reaches the recipe or the tips`() {
        val server = StubFornax(
            seen = """["eggs", "dish soap"]""",
            found = """[{"bbox_2d": [100, 200, 300, 400], "label": "eggs"}, {"bbox_2d": [500, 250, 750, 600], "label": "dish soap"}]""",
        ).apply {
            notFoodSeen = """["toothpaste"]"""
            notFoodFound = """[{"bbox_2d": [600, 600, 800, 700], "label": "toothpaste"}]"""
        }
        val agent = agent(server)

        val ingredients = agent.findIngredients(photos)

        assertEquals(listOf("eggs"), ingredients.names)
        assertEquals(listOf("toothpaste", "dish soap"), ingredients.notFood)
        assertEquals(listOf("eggs"), ingredients.photos.single().found.map { it.label })
        assertEquals("1 ingredient found by qwen3-vl-4b, on the agent's own GPU", ingredients.note)
        assertTrue(fornax.questions.any { it.startsWith("List the ${NotFood.KIND}") }, "${fornax.questions}")

        agent.pickTips(Request("", "None"), ingredients)
        val query = fornax.bodies.getValue("/v1/rerank").substringBefore("\"documents\"")
        val context = FakeOperationContext()
        context.expectResponse(omelette.recipe)
        agent.planRecipe(Request("", "None"), ingredients, Tips(emptyList(), "Tips"), context)
        val planned = context.llmInvocations.single().prompt
        for (notFood in listOf("toothpaste", "soap")) {
            assertFalse(notFood in query, query)
            assertFalse(notFood in planned, planned)
        }
        val walterHears = walterPrompt(ingredients)
        assertTrue("hardly anything in their fridge (eggs)" in walterHears, walterHears)
        assertTrue("and not food: toothpaste, dish soap." in walterHears, walterHears)
        assertTrue("he never suggests cooking with them, tasting them or adding them to anything" in walterHears, walterHears)
    }

    @Test
    fun `Walter speaks at his speed, in a voice moved by his pitch, at his pace, and plain is neither`() {
        val tone = StubFornax.tone(220.0, 1.0)
        val agent = agent(StubFornax(speech = tone), speaking = walter.copy(walterSpeed = 0.85f, walterPitchSemitones = -3.0))
        val context = FakeOperationContext()
        context.expectResponse(walterSays)

        val audio = agent.readAloud(omelette, eggsAndSpinach, context)

        assertTrue("\"speed\":0.85" in fornax.bodies.getValue("/v1/audio/speech"), fornax.bodies.getValue("/v1/audio/speech"))
        val saved = assertNotNull(store.load(assertNotNull(audio.id)))
        assertFalse(saved.bytes.contentEquals(tone))
        assertEquals(24000L, AudioSystem.getAudioInputStream(saved.bytes.inputStream()).frameLength)

        val plain = agent(StubFornax(speech = tone), speaking = SpeechChoices(Persona.PLAIN, walterSpeed = 0.85f, walterPitchSemitones = -3.0, walterEq = true, walterPeakDbfs = -1.0))
            .readAloud(omelette, eggsAndSpinach, FakeOperationContext())
        assertFalse("\"speed\"" in fornax.bodies.getValue("/v1/audio/speech"))
        assertTrue(assertNotNull(store.load(assertNotNull(plain.id))).bytes.contentEquals(tone))
    }

    @Test
    fun `fractions and abbreviations are spoken as words, as Walter and plain, while his script is kept as written`() {
        val halved = PlannedRecipe(Recipe("Rice", listOf("1/2 cup rice", "1 tbsp oil"), listOf("Fry 3-4 min at 180°C."), 15), "Recipe written")
        agent().readAloud(halved, eggsAndSpinach, FakeOperationContext())
        val plain = fornax.bodies.getValue("/v1/audio/speech")
        assertTrue("half a cup rice, 1 tablespoon oil" in plain && "Fry 3 to 4 minutes at 180 degrees Celsius." in plain, plain)

        val context = FakeOperationContext()
        val says = SpokenScript("Ohhh, man... rice.", "Ohhh, man... rice. Grab 1 1/2 tbsp oil.")
        context.expectResponse(says)
        val audio = agent(speaking = walter).readAloud(halved, eggsAndSpinach, context)

        val sent = fornax.bodies.getValue("/v1/audio/speech")
        assertTrue("Grab one and a half tablespoons oil." in sent, sent)
        assertEquals(says.script, audio.script)
    }

    @Test
    fun `Walter's voice is equalised and raised to his peak, after its pitch shift`() {
        val tone = Pcm16.of(Media.wav(StubFornax.tone(220.0, 1.0)))
        val quiet = Pcm16(tone.rate, tone.channels.map { samples -> FloatArray(samples.size) { samples[it] / 20 } }).wav()
        val agent = agent(StubFornax(speech = quiet.bytes), speaking = walter.copy(walterPitchSemitones = -2.5, walterEq = true, walterPeakDbfs = -1.0))
        val context = FakeOperationContext()
        context.expectResponse(walterSays)

        val audio = agent.readAloud(omelette, eggsAndSpinach, context)

        val saved = Pcm16.of(assertNotNull(store.load(assertNotNull(audio.id)))).channels.single()
        assertEquals(24000, saved.size)
        val peak = 20 * log10(saved.maxOf(::abs) / 32767.0)
        assertTrue(abs(peak + 1) <= 0.1, "peaked at $peak dBFS")
    }

    @Test
    fun `a blank walter-peak-dbfs in the settings binds to null, and a set one to its number`() {
        fun bound(peak: String) = Binder(MapConfigurationPropertySource(mapOf("fridge-to-table.speech.persona" to "walter", "fridge-to-table.speech.walter-peak-dbfs" to peak)))
            .bind("fridge-to-table.speech", SpeechChoices::class.java).get()

        assertNull(bound("").walterPeakDbfs)
        assertEquals(-1.0, bound("-1").walterPeakDbfs)
    }

    @Test
    fun `Walter's speed, pitch shift and peak are checked when set`() {
        assertFailsWith<IllegalArgumentException> { SpeechChoices(walterSpeed = 5f) }
        assertFailsWith<IllegalArgumentException> { SpeechChoices(walterPitchSemitones = -13.0) }
        assertFailsWith<IllegalArgumentException> { SpeechChoices(walterPeakDbfs = 0.5) }
    }

    @Test
    fun `plain ignores Walter's voice, and Walter with no voice set asks for the default`() {
        agent(speaking = SpeechChoices(Persona.PLAIN, walterVoice = "am_test")).readAloud(omelette, eggsAndSpinach, FakeOperationContext())
        val plain = fornax.bodies.getValue("/v1/audio/speech")
        assertTrue("Step 2. Cook them with the spinach." in plain, plain)
        assertFalse("\"voice\"" in plain)
        fornax.bodies.remove("/v1/audio/speech")
        val context = FakeOperationContext()
        context.expectResponse(walterSays)
        agent(speaking = SpeechChoices(Persona.WALTER)).readAloud(omelette, eggsAndSpinach, context)
        val sent = fornax.bodies.getValue("/v1/audio/speech")
        assertTrue(walterSays.script in sent, sent)
        assertFalse("\"voice\"" in sent)
    }

    @Test
    fun `as Walter, a hosted chat model is named by its provider, and kokoro stays on the agent's GPU`() {
        val context = FakeOperationContext()
        context.expectResponse(walterSays)

        val audio = agent(speaking = walter, hostOf = { "a-provider" }).readAloud(omelette, eggsAndSpinach, context)

        assertEquals("Read aloud as Walter by kokoro, ${Models.ON_THE_AGENTS_GPU}, in words by a-hosted-model, hosted by a-provider", audio.note)
    }

    @Test
    fun `an empty voice for Walter asks for the default, not a voice named ""`() {
        val context = FakeOperationContext()
        context.expectResponse(walterSays)

        agent(speaking = SpeechChoices(Persona.WALTER, walterVoice = " ")).readAloud(omelette, eggsAndSpinach, context)

        val sent = fornax.bodies.getValue("/v1/audio/speech")
        assertTrue(walterSays.script in sent, sent)
        assertFalse("\"voice\"" in sent, sent)
    }

    @Test
    fun `as Walter, the chat model writes his words from the recipe, and he says them in his voice`() {
        val context = FakeOperationContext()
        context.expectResponse(walterSays)

        val audio = agent(speaking = walter).readAloud(omelette, eggsAndSpinach, context)

        assertEquals(walterSays.intro, audio.intro)
        assertEquals(walterSays.script, audio.script)
        assertEquals("Read aloud as Walter by kokoro, on the agent's own GPU, in words by a-hosted-model", audio.note)
        assertEquals(Media.WAV, store.load(assertNotNull(audio.id))?.mimeType)
        val sent = fornax.bodies.getValue("/v1/audio/speech")
        assertTrue("Beat three eggs, real easy." in sent, sent)
        assertTrue("\"voice\":\"am_test\"" in sent, sent)
        val invocation = context.llmInvocations.single()
        assertEquals("a-hosted-model", invocation.interaction.llm.model)
        val prompt = invocation.prompt
        for (expected in listOf("Walter", "Spinach omelette", "Step 2. Cook them with the spinach.")) assertTrue(expected in prompt, prompt)
        assertFalse("{{" in prompt, prompt)
        for (expected in listOf("never talks as if they share a past", "don't quote or imitate any character")) assertTrue(expected in prompt, prompt)
    }

    @Test
    fun `Walter is told when the fridge is sparse, and not otherwise`() {
        val one = Ingredients(listOf(PhotoIngredients("photo.png", listOf(DetectedObject("eggs", Box(0.1, 0.2, 0.3, 0.4))), null)), "Ingredients found")
        val three = Ingredients(
            listOf(PhotoIngredients("photo.png", listOf("eggs", "spinach", "lemon").map { DetectedObject(it, Box(0.1, 0.2, 0.3, 0.4)) }, null)),
            "Ingredients found",
        )

        val sparse = walterPrompt(one)
        assertTrue("hardly anything in their fridge (eggs)" in sparse, sparse)
        assertTrue("not much in there" in sparse, sparse)
        assertTrue("hardly anything in their fridge (nothing recognisable)" in walterPrompt(Ingredients(emptyList(), "No ingredients found")))
        val full = walterPrompt(three)
        assertTrue("In their fridge: eggs, spinach, lemon." in full, full)
        assertFalse("hardly anything" in full, full)
        val unread = walterPrompt(Ingredients(emptyList(), "No ingredients found: no model", ran = false))
        assertTrue("couldn't be read" in unread, unread)
        assertFalse("hardly anything" in unread, unread)
    }

    @Test
    fun `Walter counts the kinds of ingredient across all the photos`() {
        fun photo(vararg names: String) = PhotoIngredients("p.png", names.map { DetectedObject(it, Box(0.1, 0.2, 0.3, 0.4)) }, null)
        val same = Ingredients(listOf(photo("egg"), photo("eggs")), "Ingredients found")
        assertTrue("hardly anything in their fridge (egg)" in walterPrompt(same))
        val spread = Ingredients(listOf(photo("egg"), photo("spinach"), photo("lemon")), "Ingredients found")
        val prompt = walterPrompt(spread)
        assertTrue("In their fridge: egg, spinach, lemon." in prompt, prompt)
        assertFalse("hardly anything" in prompt, prompt)
    }

    @Test
    fun `as Walter, with no speech model, the chat model isn't asked, and one that can't run leaves no intro`() {
        val missing = FakeOperationContext()

        val none = agent(StubFornax(models = StubFornax.DEFAULT_MODELS - "kokoro"), speaking = walter).readAloud(omelette, eggsAndSpinach, missing)

        assertFalse(none.ran)
        assertNull(none.intro)
        assertTrue(missing.llmInvocations.isEmpty())
        val loading = FakeOperationContext()
        loading.expectResponse(walterSays)

        val notLoaded = agent(StubFornax(notLoaded = setOf("/v1/audio/speech")), speaking = walter).readAloud(omelette, eggsAndSpinach, loading)

        assertEquals(RecipeAudio(null, "Not read aloud: kokoro can't run now (model_not_loaded)", ran = false), notLoaded)
    }

    @Test
    fun `a model that isn't loaded makes only its own step say so`() {
        val agent = agent(StubFornax(notLoaded = setOf("/v1/images/generations")))

        val picture = agent.drawDish(mealOf(omelette))
        val audio = agent.readAloud(omelette, eggsAndSpinach, FakeOperationContext())

        assertNull(picture.id)
        assertFalse(picture.ran)
        assertEquals("No picture: z-image-turbo can't run now (model_not_loaded)", picture.note)
        assertTrue(audio.ran)
    }

    @Test
    fun `a model the server doesn't have is not asked`() {
        val agent = agent(StubFornax(models = StubFornax.DEFAULT_MODELS - "whisper-base.en"))

        val request = agent.transcribeRequest(VoiceNote(Media.wav(StubFornax.WAV)))

        assertEquals("", request.text)
        assertEquals("Not written down: whisper-base.en isn't on the Fornax4j server", request.note)
        assertFalse("/v1/audio/transcriptions" in fornax.paths)
    }

    @Test
    fun `with no reranker named and none on the server, there are no tips`() {
        val agent = agent(StubFornax(models = StubFornax.DEFAULT_MODELS - "qwen3-reranker-0.6b"))

        val tips = agent.pickTips(Request("Soup", "Typed"), eggsAndSpinach)

        assertEquals(Tips(emptyList(), "No tips: there is no rerank model on the Fornax4j server", ran = false), tips)
    }

    @Test
    fun `the detection model's second name for the same thing is left out`() {
        val agent = agent(StubFornax(
            seen = """["spinach", "lettuce"]""",
            found = """[{"bbox_2d": [440, 363, 666, 667], "label": "spinach"}, {"bbox_2d": [445, 360, 666, 670], "label": "lettuce"}]""",
        ))

        val ingredients = agent.findIngredients(photos)

        assertEquals(listOf("spinach"), ingredients.names)
        assertEquals("1 ingredient found by qwen3-vl-4b, on the agent's own GPU", ingredients.note)
    }

    @Test
    fun `only the foods the model says it sees are looked for, and a box for any other is left out`() {
        val agent = agent(StubFornax(
            seen = """["milk", "carrot"]""",
            found = """[{"bbox_2d": [100, 250, 260, 530], "label": "milk"}, {"bbox_2d": [490, 490, 570, 530], "label": "carrot"},
                {"bbox_2d": [520, 465, 650, 500], "label": "carrot"}, {"bbox_2d": [600, 600, 700, 700], "label": "egg"}]""",
        ))

        val ingredients = agent.findIngredients(photos)

        assertEquals(listOf("milk", "carrot", "carrot"), ingredients.photos.single().found.map { it.label })
        assertEquals("2 ingredients found by qwen3-vl-4b, on the agent's own GPU", ingredients.note)
        val (asked, located) = fornax.questions
        assertTrue("List the foods and drinks you can see" in asked, asked)
        assertTrue("every one you can see: milk, carrot." in located, located)
    }

    @Test
    fun `a box round the whole photo, or round the same place as one before, is left out`() {
        val agent = agent(StubFornax(
            seen = """["milk", "lettuce", "jam"]""",
            found = """[{"bbox_2d": [0, 0, 1000, 1000], "label": "jam"}, {"bbox_2d": [100, 250, 260, 530], "label": "milk"},
                {"bbox_2d": [105, 250, 260, 535], "label": "milk"}, {"bbox_2d": [260, 330, 530, 525], "label": "lettuce"}]""",
        ))

        val ingredients = agent.findIngredients(photos)

        assertEquals(listOf("milk", "lettuce"), ingredients.photos.single().found.map { it.label })
        assertEquals("2 ingredients found by qwen3-vl-4b, on the agent's own GPU", ingredients.note)
    }

    @Test
    fun `a box with a low score is left out, and one with no score is kept`() {
        val placed = FridgeToTableAgent.placed(listOf(
            DetectedObject("egg", Box(0.1, 0.1, 0.2, 0.2), 0.1),
            DetectedObject("milk", Box(0.3, 0.1, 0.4, 0.4), 0.9),
            DetectedObject("carrot", Box(0.5, 0.5, 0.6, 0.6)),
        ))

        assertEquals(listOf("milk", "carrot"), placed.map { it.label })
    }

    @Test
    fun `one food found is counted in the singular`() {
        val agent = agent(StubFornax(seen = """["milk"]""", found = """[{"bbox_2d": [100, 250, 260, 530], "label": "milk"}]"""))

        assertEquals("1 ingredient found by qwen3-vl-4b, on the agent's own GPU", agent.findIngredients(photos).note)
    }

    @Test
    fun `when the model sees no food, it isn't asked for boxes`() {
        val agent = agent(StubFornax(seen = "[]"))

        val ingredients = agent.findIngredients(photos)

        assertEquals(emptyList(), ingredients.photos.single().found)
        assertEquals("No ingredients found by qwen3-vl-4b, on the agent's own GPU", ingredients.note)
        assertEquals(listOf("List the foods", "List the non-food"), fornax.questions.map { it.substringBefore(" and").substringBefore(" items") })
    }

    @Test
    fun `a photo with nothing recognisable has no marked photo, and the recipe isn't told the photo was unreadable`() {
        val agent = agent(StubFornax(found = "[]"))

        val ingredients = agent.findIngredients(photos)

        assertTrue(ingredients.ran)
        assertNull(ingredients.photos.single().markedPhotoId)
        assertEquals("No ingredients found by qwen3-vl-4b, on the agent's own GPU", ingredients.note)
        val context = FakeOperationContext()
        context.expectResponse(omelette.recipe)
        agent.planRecipe(Request("Soup", "Typed"), ingredients, Tips(emptyList(), "Tips"), context)
        val prompt = context.llmInvocations.single().prompt
        assertTrue("nothing that could be recognised" in prompt, prompt)
        assertFalse("couldn't be read" in prompt, prompt)
    }

    @Test
    fun `when the ingredients can't be found, the recipe is told the photo couldn't be read`() {
        val agent = agent(StubFornax(notLoaded = setOf("/v1/chat/completions")))

        val ingredients = agent.findIngredients(photos)

        assertFalse(ingredients.ran)
        assertEquals("No ingredients found: qwen3-vl-4b can't run now (model_not_loaded)", ingredients.note)
        val context = FakeOperationContext()
        context.expectResponse(omelette.recipe)
        agent.planRecipe(Request("Soup", "Typed"), ingredients, Tips(emptyList(), "Tips"), context)
        assertTrue("couldn't be read" in context.llmInvocations.single().prompt)
    }

    @Test
    fun `the recipe is told whether nothing was asked or the voice note couldn't be written down`() {
        val agent = agent(StubFornax(notLoaded = setOf("/v1/audio/transcriptions")))
        fun prompt(request: Request) = FakeOperationContext().run {
            expectResponse(omelette.recipe)
            agent.planRecipe(request, eggsAndSpinach, Tips(emptyList(), "Tips"), this)
            llmInvocations.single().prompt
        }

        val unheard = agent.transcribeRequest(VoiceNote(Media.wav(StubFornax.WAV)))

        assertFalse(unheard.ran)
        val notWrittenDown = prompt(unheard)
        assertTrue("They asked by voice, but it couldn't be written down." in notWrittenDown, notWrittenDown)
        val nothingAsked = prompt(Request("", "None"))
        assertTrue("They didn't ask for anything in particular." in nothingAsked, nothingAsked)
        assertFalse("They asked: They" in nothingAsked, nothingAsked)
        assertTrue("They asked: Soup" in prompt(Request("Soup", "Typed")))
    }

    @Test
    fun `the meal is everything the steps made but the picture, and the goal is the meal with its picture`() {
        val request = Request("Something quick", "Typed")
        val tips = Tips(emptyList(), "No tips", ran = false)
        val picture = DishPicture("dish.png", "Dish drawn")
        val audio = RecipeAudio("recipe.wav", "Read aloud")

        val meal = agent().plate(photos, request, eggsAndSpinach, tips, omelette, audio)

        assertEquals(Meal(listOf("photo.png"), request, eggsAndSpinach, tips, omelette, audio), meal)
        assertEquals(ServedMeal(meal, picture), agent().serve(meal, picture))
    }

    @Test
    fun `the picture is drawn after the meal, and reading aloud doesn't wait for it`() {
        val actions = FridgeToTableAgent::class.java.methods.associateBy { it.name }

        assertEquals(listOf(Meal::class.java), actions.getValue("drawDish").parameterTypes.toList())
        assertFalse(DishPicture::class.java in actions.getValue("readAloud").parameterTypes)
        assertFalse(DishPicture::class.java in actions.getValue("plate").parameterTypes)
    }
}
