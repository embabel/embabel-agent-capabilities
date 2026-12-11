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

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.awt.Color
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The whole app over HTTP, against a stub Fornax4j server that also stands in for the chat model (the `local`
 * profile, as when every model is on the server).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class MealControllerTest {

    @LocalServerPort
    var port = 0

    private val client by lazy { RunClient("http://127.0.0.1:$port") }

    @Autowired
    lateinit var dish: DishSettings

    @Autowired
    lateinit var speaking: SpeechChoices

    @Test
    fun `the dish's picture is set in application yml, 512x512 at 8 steps and a guidance scale of 1`() {
        assertEquals(DishSettings(size = 512, steps = 8, cfgScale = 1.0), dish)
    }

    @Test
    fun `Walter reads by default, as application yml sets it, in am_onyx, at 85 percent of the pace, 2,5 semitones down, equalised, peaking at -1 dBFS`() {
        assertEquals(
            SpeechChoices(Persona.WALTER, walterVoice = "am_onyx", walterSpeed = 0.85f, walterPitchSemitones = -2.5, walterEq = true, walterPeakDbfs = -1.0),
            speaking,
        )
    }

    @Test
    fun `what isn't food in the photo is listed apart, kept out of the recipe, and Walter remarks on it`() {
        fornax.notFoodSeen = """["toothpaste", "dish soap"]"""
        fornax.notFoodFound = """[{"bbox_2d": [240, 560, 450, 720], "label": "toothpaste"}, {"bbox_2d": [610, 360, 730, 680], "label": "dish soap"}]"""
        fornax.prompts.clear()
        try {
            val events = client.events(client.start(photo = StubFornax.PICTURE to "image/png", request = "Something quick"))

            val meal = events.single { it.name == "meal" }.json
            assertEquals(listOf("toothpaste", "dish soap"), meal["ingredients"]["notFood"].values().map { it.asString() })
            assertEquals(listOf("eggs", "spinach"), meal["ingredients"]["photos"][0]["found"].values().map { it["label"].asString() })
            val recipe = meal["recipe"]["recipe"].toString()
            val planned = fornax.prompts.single { "Plan one dish" in it }
            val walter = fornax.prompts.single { "You are Walter" in it }
            for (notFood in listOf("toothpaste", "dish soap")) {
                assertFalse(notFood in recipe, recipe)
                assertFalse(notFood in planned, planned)
                assertTrue(notFood in walter, walter)
            }
            val script = meal["audio"]["script"].asString()
            assertTrue("Whoa, toothpaste, dish soap, man." in script, script)
            assertTrue(script in fornax.bodies.getValue("/v1/audio/speech"))
        } finally {
            fornax.notFoodSeen = "[]"
            fornax.notFoodFound = "[]"
        }
    }

    @Test
    fun `a typed request runs every step but transcription, and streams each one`() {
        val run = client.start(photo = StubFornax.PICTURE to "image/png", request = "Something quick")
        val events = client.events(run)

        val finalSteps = events.filter { it.name == "step" }.associate { it.json["step"].asString() to it.json }
        assertEquals("skipped", finalSteps.getValue("transcribeRequest")["state"].asString())
        for (step in listOf("findIngredients", "pickTips", "planRecipe", "drawDish", "readAloud"))
            assertEquals("done", finalSteps.getValue(step)["state"].asString(), "$step: ${finalSteps[step]}")
        assertEquals("2 ingredients found by qwen3-vl-4b, on the agent's own GPU", finalSteps.getValue("findIngredients")["note"].asString())
        assertEquals("Recipe written by stub-chat, ${Models.ON_THE_AGENTS_GPU}", finalSteps.getValue("planRecipe")["note"].asString())

        val meal = events.single { it.name == "meal" }.json
        assertEquals("Something quick", meal["request"]["text"].asString())
        assertEquals("Typed", meal["request"]["note"].asString())
        assertEquals("Typed, so there was nothing to write down", finalSteps.getValue("transcribeRequest")["note"].asString())
        assertEquals("Spinach and cheddar omelette", meal["recipe"]["recipe"]["title"].asString())
        val photos = meal["ingredients"]["photos"]
        assertEquals(1, photos.size())
        assertEquals(2, photos[0]["found"].size())
        assertEquals(listOf(photos[0]["photoId"].asString()), meal["photoIds"].values().map { it.asString() })
        assertFalse(meal.has("picture"), "$meal")
        val picture = events.last().also { assertEquals("picture", it.name) }.json
        assertEquals("image/png", client.media(picture["id"].asString()))
        assertEquals("Dish drawn by z-image-turbo, ${Models.ON_THE_AGENTS_GPU}", picture["note"].asString())
        assertEquals("audio/wav", client.media(meal["audio"]["id"].asString()))
        assertEquals(StubFornax.WALTER_INTRO, meal["audio"]["intro"].asString())   // Walter, as the app's settings have it
        assertEquals("image/png", client.media(photos[0]["photoId"].asString()))
        assertEquals("image/png", client.media(photos[0]["markedPhotoId"].asString()))
    }

    @Test
    fun `several photos are each looked at and marked, and the step says how many photos and ingredients`() {
        val run = client.start(photo = StubFornax.PICTURE to "image/png", request = "Soup", more = List(3) { StubFornax.PICTURE to "image/png" })
        val events = client.events(run)

        val find = events.last { it.name == "step" && it.json["step"].asString() == "findIngredients" }.json
        // The stub finds the same two ingredients in each photo: two kinds in all
        assertEquals("2 ingredients found in 4 photos by qwen3-vl-4b, on the agent's own GPU", find["note"].asString())
        val meal = events.single { it.name == "meal" }.json
        val photos = meal["ingredients"]["photos"].values()
        assertEquals(4, photos.size)
        assertEquals(photos.map { it["photoId"].asString() }, meal["photoIds"].values().map { it.asString() })
        assertEquals(4, photos.map { it["photoId"].asString() }.distinct().size)
        for (photo in photos) {
            assertEquals(2, photo["found"].size())
            assertEquals("image/png", client.media(photo["markedPhotoId"].asString()))
        }
    }

    @Test
    fun `four big photos from a phone are taken together, though they come to more than one photo's share`() {
        // 4 x 8 MB, as a phone's camera gives: each under the file limit, and together over a single photo's share
        val big = StubFornax.PICTURE.copyOf(8 * 1024 * 1024) to "image/png"

        assertEquals(202, client.startStatus(photo = big, request = "Soup", more = List(3) { big }))
    }

    @Test
    fun `more than four photos are refused, saying so`() {
        val five = List(4) { StubFornax.PICTURE to "image/png" }

        assertEquals(400, client.startStatus(photo = StubFornax.PICTURE to "image/png", request = "Soup", more = five))
        assertEquals("At most 4 photos, not 5", client.refusal(photo = StubFornax.PICTURE to "image/png", request = "Soup", more = five))
    }

    @Test
    fun `a run with no photo is refused`() {
        assertEquals(400, client.startStatusWithNoPhoto(request = "Soup"))
    }

    @Test
    fun `among several photos, the one that is refused is named`() {
        assertEquals(
            "The photo (2 of 2) is empty",
            client.refusal(photo = StubFornax.PICTURE to "image/png", request = "Soup", more = listOf(ByteArray(0) to "image/png")),
        )
    }

    @Test
    fun `a phone photo stored on its side is turned the way up it is shown, before anything else sees it`() {
        val turned = checkNotNull(javaClass.getResource("/fridge-turned.jpg")).readBytes()

        val meal = client.events(client.start(photo = turned to "image/jpeg", request = "Soup")).single { it.name == "meal" }.json

        assertUpright(meal, 0)
    }

    @Test
    fun `among several photos, each one stored on its side is turned the way up it is shown`() {
        val plain = checkNotNull(javaClass.getResource("/fridge.jpg")).readBytes()
        val turned = checkNotNull(javaClass.getResource("/fridge-turned.jpg")).readBytes()

        val meal = client.events(
            client.start(photo = plain to "image/jpeg", request = "Soup", more = listOf(turned to "image/jpeg", turned to "image/jpeg")),
        ).single { it.name == "meal" }.json

        for (i in 0..2) assertUpright(meal, i)
    }

    /** The meal's [i]th photo, as served and as marked, is the upright fridge photo. */
    private fun assertUpright(meal: JsonNode, i: Int) {
        val plain = ImageIO.read(checkNotNull(javaClass.getResource("/fridge.jpg")))
        val photo = meal["ingredients"]["photos"][i]
        assertEquals(meal["photoIds"][i].asString(), photo["photoId"].asString())
        val served = ImageIO.read(ByteArrayInputStream(client.mediaBytes(photo["photoId"].asString())))
        assertEquals(plain.width to plain.height, served.width to served.height, "photo ${i + 1}")
        for ((x, y) in listOf(100 to 100, 900 to 100, 100 to 600, 900 to 600, 730 to 560)) {
            val want = Color(plain.getRGB(x, y))
            val got = Color(served.getRGB(x, y))
            assertTrue(abs(want.red - got.red) + abs(want.green - got.green) + abs(want.blue - got.blue) < 60, "photo ${i + 1} at ($x, $y): $want, served $got")
        }
        val marked = ImageIO.read(ByteArrayInputStream(client.mediaBytes(photo["markedPhotoId"].asString())))
        assertEquals(plain.width to plain.height, marked.width to marked.height, "the boxes are drawn on upright photo ${i + 1}")
    }

    @Test
    fun `a voice note is written down first`() {
        val run = client.start(photo = StubFornax.PICTURE to "image/png", voice = StubFornax.WAV to "audio/wav")
        val events = client.events(run)

        val transcribed = events.filter { it.name == "step" && it.json["step"].asString() == "transcribeRequest" }.map { it.json["state"].asString() }
        assertEquals(listOf("waiting", "running", "done"), transcribed)
        assertEquals(StubFornax.HEARD, events.single { it.name == "meal" }.json["request"]["text"].asString())
    }

    @Test
    fun `the meal is sent as soon as it is read aloud, before the dish is drawn, and the picture follows`() {
        val run = client.start(photo = StubFornax.PICTURE to "image/png", request = "Soup")
        val events = client.events(run)

        val meal = events.indexOfFirst { it.name == "meal" }
        fun step(step: String, state: String) = events.indexOfFirst { it.name == "step" && it.json["step"].asString() == step && it.json["state"].asString() == state }
        assertTrue(step("readAloud", "done") in 0 until meal, "$events")
        assertTrue(step("drawDish", "running") > meal, "the dish is drawn after the meal is sent: $events")
        assertEquals(listOf("meal", "picture"), events.map { it.name }.filter { it != "step" })
    }

    @Test
    fun `a picture that fails says so in its own event, and the meal stands`() {
        fornax.failing += "/v1/images/generations"
        try {
            val events = client.events(client.start(photo = StubFornax.PICTURE to "image/png", request = "Soup"))

            assertEquals(listOf("meal", "pictureFailed"), events.map { it.name }.filter { it != "step" })
            val meal = events.single { it.name == "meal" }.json
            assertEquals("Spinach and cheddar omelette", meal["recipe"]["recipe"]["title"].asString())
            assertEquals("audio/wav", client.media(meal["audio"]["id"].asString()))
            assertEquals("No picture: The model failed", events.last().json["message"].asString())
            val drawn = events.last { it.name == "step" && it.json["step"].asString() == "drawDish" }.json
            assertEquals("unavailable", drawn["state"].asString())
        } finally {
            fornax.failing.clear()
        }
    }

    @Test
    fun `a photo that isn't a picture is refused`() {
        val status = client.startStatus(photo = "hello".toByteArray() to "text/plain", request = "Anything")

        assertEquals(415, status)
    }

    @Test
    fun `a run that stops says why, in words`() {
        val run = client.start(photo = "not a picture".toByteArray() to "image/png", request = "Soup")
        val last = client.events(run).last()

        assertEquals("failed", last.name)
        assertEquals("Can't read the picture as image/png", last.json["message"].asString())
    }

    @Test
    fun `an empty photo, or a voice note that isn't a WAV, is refused, and a browser's other names for a type are accepted`() {
        assertEquals(415, client.startStatus(photo = ByteArray(0) to "image/png", request = "Anything"))
        assertEquals(415, client.startStatus(photo = StubFornax.PICTURE to "image/png", voice = "hello".toByteArray() to "text/plain"))
        assertEquals(202, client.startStatus(photo = StubFornax.PICTURE to "image/png", voice = StubFornax.WAV to "audio/x-wav"))
        assertEquals(202, client.startStatus(photo = StubFornax.PICTURE to "IMAGE/PNG; charset=binary", request = "Anything"))
    }

    @Test
    fun `a refusal says why, for the page to show`() {
        assertEquals("The photo is empty", client.refusal(photo = ByteArray(0) to "image/png", request = "Anything"))
        assertTrue(
            client.refusal(photo = StubFornax.PICTURE to "image/png", voice = "hello".toByteArray() to "text/plain")
                .startsWith("The voice note must be one of [audio/wav], not text/plain"),
        )
    }

    @Test
    fun `an empty voice note is as if the request was typed`() {
        val run = client.start(photo = StubFornax.PICTURE to "image/png", voice = ByteArray(0) to "audio/wav", request = "Soup")
        val events = client.events(run)

        assertEquals("skipped", events.last { it.name == "step" && it.json["step"].asString() == "transcribeRequest" }.json["state"].asString())
        assertEquals("Soup", events.single { it.name == "meal" }.json["request"]["text"].asString())
    }

    @Test
    fun `with neither a voice note nor typed text, nothing was asked, and the meal is planned from the fridge alone`() {
        for (request in listOf(null, "", "   ")) {
            val run = client.start(photo = StubFornax.PICTURE to "image/png", request = request)
            val events = client.events(run)

            val transcribe = events.last { it.name == "step" && it.json["step"].asString() == "transcribeRequest" }.json
            assertEquals("skipped", transcribe["state"].asString())
            assertEquals("Nothing asked, so planning from the fridge alone", transcribe["note"].asString(), "request: $request")
            val meal = events.single { it.name == "meal" }.json
            assertEquals("", meal["request"]["text"].asString())
            assertEquals("None", meal["request"]["note"].asString(), "request: $request")
        }
    }

    @Test
    fun `an unknown run or media is not found`() {
        assertEquals(404, client.status("/api/runs/nope/events"))
        assertEquals(404, client.status("/api/media/nope.png"))
    }

    @Test
    fun `the step events name each model before it runs`() {
        val run = client.start(photo = StubFornax.PICTURE to "image/png", request = "Soup")
        val waiting = client.events(run).filter { it.name == "step" && it.json["state"].asString() == "waiting" }

        assertEquals(
            listOf("whisper-base.en", "qwen3-vl-4b", "qwen3-reranker-0.6b", "stub-chat", "z-image-turbo", "kokoro"),
            waiting.map { it.json["model"].asString().substringBefore(',') },
        )
        assertTrue(waiting.first().json["model"].asString().endsWith(", on the agent's own GPU"))
    }

    /**
     * The page itself, in a headless Chrome at a phone's size: a photo from a file and a typed request. Runs once the
     * page is built and its packages are installed (`npm ci && npm run build` in `web`), and is skipped before.
     */
    @Test
    fun `the page plans a meal in a headless browser`() {
        val web = Path.of("web")
        assumeTrue(Files.isDirectory(web.resolve("node_modules/playwright-core")), "the page's packages aren't installed")
        assumeTrue(javaClass.getResource("/static/index.html") != null, "the page isn't built")
        val photo = Path.of(checkNotNull(javaClass.getResource("/fridge.jpg")).toURI())
        val screenshot = Path.of("target", "page.png").toAbsolutePath()
        val log = Path.of("target", "page.log").toAbsolutePath()

        val browser = ProcessBuilder("node", "e2e/browser.mjs", "http://127.0.0.1:$port/", photo.toString(), screenshot.toString())
            .directory(web.toFile())
            .redirectErrorStream(true)
            .redirectOutput(log.toFile())
            .start()
        if (!browser.waitFor(2, TimeUnit.MINUTES)) browser.destroyForcibly().waitFor()
        val output = Files.readString(log)

        assumeTrue(browser.exitValue() != 2, output)   // no Chrome or Chromium here
        assertEquals(0, browser.exitValue(), output)
    }

    /** The results page's address serves the page, so a reload there finds it. Runs once the page is built. */
    @Test
    fun `the results page's address serves the page`() {
        val page = javaClass.getResource("/static/index.html")
        assumeTrue(page != null, "the page isn't built")
        val response = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI("http://127.0.0.1:$port/results")).build(),
            HttpResponse.BodyHandlers.ofString(),
        )

        assertEquals(200, response.statusCode())
        assertEquals(page!!.readText(), response.body())
    }

    /** The Android app's page, served from Capacitor's origin, may call the API; no other origin is admitted. */
    @Nested
    inner class Origins {

        private val http = HttpClient.newHttpClient()

        private fun get(path: String, origin: String?): HttpResponse<String> =
            http.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path")).apply { origin?.let { header("Origin", it) } }.build(),
                HttpResponse.BodyHandlers.ofString(),
            )

        private fun preflight(path: String, origin: String): HttpResponse<String> =
            http.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
                    .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                    .header("Origin", origin)
                    .header("Access-Control-Request-Method", "POST")
                    .build(),
                HttpResponse.BodyHandlers.ofString(),
            )

        private fun HttpResponse<*>.allowedOrigin() = headers().firstValue("Access-Control-Allow-Origin").orElse(null)

        @Test
        fun `the Capacitor origins may read the API`() {
            for (origin in listOf("https://localhost", "capacitor://localhost")) {
                val response = get("/api/media/nope.png", origin)
                assertEquals(404, response.statusCode())
                assertEquals(origin, response.allowedOrigin(), origin)
            }
        }

        @Test
        fun `the hello says which app this is and its version, and the Capacitor origin may read it`() {
            val response = get("/api/hello", "https://localhost")

            assertEquals(200, response.statusCode())
            assertEquals("https://localhost", response.allowedOrigin())
            val hello = jacksonObjectMapper().readTree(response.body())
            assertEquals("fridge-to-table", hello["app"].asString())
            assertTrue(hello["version"].asString().isNotBlank(), "$hello")  // from the build's info, made by mvn
        }

        @Test
        fun `the Capacitor origin may start a run, after asking`() {
            val response = preflight("/api/runs", "https://localhost")

            assertEquals(200, response.statusCode())
            assertEquals("https://localhost", response.allowedOrigin())
        }

        @Test
        fun `no other origin is admitted to the API, nor refused`() {
            for (origin in listOf("https://example.com", "http://localhost", "https://localhost:8443", "null")) {
                val response = get("/api/media/nope.png", origin)
                assertEquals(404, response.statusCode(), origin)  // answered as before, but a browser won't let that origin read it
                assertNull(response.allowedOrigin(), origin)
                assertNull(preflight("/api/runs", origin).allowedOrigin(), origin)
            }
        }

        @Test
        fun `the Capacitor origin is admitted only on the API`() {
            assertNull(get("/", "https://localhost").allowedOrigin())
            assertNull(get("/index.html", "https://localhost").allowedOrigin())
            assertNull(preflight("/actuator", "https://localhost").allowedOrigin())
        }
    }

    companion object {
        /** The chat model is on the server too, as with the `local` profile. */
        private val fornax = StubFornax(models = StubFornax.DEFAULT_MODELS + ("stub-chat" to "chat"))

        @JvmStatic
        @DynamicPropertySource
        fun fornax(registry: DynamicPropertyRegistry) {
            registry.add("embabel.capabilities.fornax.url") { fornax.url.toString() }
            registry.add("fridge-to-table.chat-server") { fornax.url.toString() }
            registry.add("embabel.models.default-llm") { "stub-chat" }
            registry.add("embabel.capabilities.media-directory") { System.getProperty("java.io.tmpdir") + "/fridge-to-table-test" }
        }

        @JvmStatic
        @AfterAll
        fun stop() = fornax.close()
    }
}
