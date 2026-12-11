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
package com.embabel.agent.capabilities

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ObjectDetectionTest {

    private val picture = Media.png(byteArrayOf(1))

    @Test
    fun `a request takes a picture and at most twenty things to look for, none blank`() {
        assertThrows<IllegalArgumentException> { DetectionRequest(Media.wav(byteArrayOf(1))) }
        assertThrows<IllegalArgumentException> { DetectionRequest(picture, lookFor = List(21) { "thing $it" }) }
        assertThrows<IllegalArgumentException> { DetectionRequest(picture, lookFor = listOf(" ")) }
        assertEquals(20, DetectionRequest(picture, lookFor = List(20) { "thing $it" }).lookFor.size)
    }

    @Test
    fun `a request looks for named things or a kind of thing, not both, and a kind isn't blank`() {
        assertThrows<IllegalArgumentException> { DetectionRequest(picture, lookFor = listOf("cup"), kind = "foods") }
        assertThrows<IllegalArgumentException> { DetectionRequest(picture, kind = " ") }
        assertEquals("foods", DetectionRequest(picture, kind = "foods").kind)
    }

    @Test
    fun `a box is in fractions, with a positive width and height`() {
        assertThrows<IllegalArgumentException> { Box(0.0, 0.0, 1.5, 1.0) }
        assertThrows<IllegalArgumentException> { Box(0.5, 0.0, 0.5, 1.0) }
        assertThrows<IllegalArgumentException> { Box(0.0, 0.6, 1.0, 0.2) }
        assertEquals(1.0, Box(0.0, 0.0, 1.0, 1.0).right)
    }

    @Test
    fun `an object has a label and a score from 0 to 1, if any`() {
        assertThrows<IllegalArgumentException> { DetectedObject(" ", Box(0.0, 0.0, 1.0, 1.0)) }
        assertThrows<IllegalArgumentException> { DetectedObject("cup", Box(0.0, 0.0, 1.0, 1.0), 1.2) }
    }

    @Test
    fun `objects are described one to a line, in percent`() {
        assertEquals("No objects found.", emptyList<DetectedObject>().describe())
        assertEquals(
            "cup: left 0%, top 25%, right 50%, bottom 100%",
            listOf(DetectedObject("cup", Box(0.0, 0.25, 0.5, 1.0))).describe(),
        )
    }

    @Test
    fun `scores are described the same in every locale`() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.GERMANY)
        try {
            assertEquals(
                "cup: left 0%, top 25%, right 50%, bottom 100%, score 0.90",
                listOf(DetectedObject("cup", Box(0.0, 0.25, 0.5, 1.0), 0.9)).describe(),
            )
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `what to look for is read from a list separated by commas`() {
        assertEquals(listOf("cup", "apple"), DetectionRequest.lookingFor(" cup, apple ,, cup"))
        assertEquals(emptyList(), DetectionRequest.lookingFor(null))
        assertEquals(20, DetectionRequest.lookingFor(List(30) { "thing $it" }.joinToString(",")).size)
    }

    @Test
    fun `two labels are the same kind in any case and spacing, and in the singular or the plural`() {
        for ((a, b) in listOf("carrot" to "Carrots", "tomato" to "tomatoes", " milk " to "milk", "green  lettuce" to "Green lettuce"))
            assertTrue(DetectedObject.sameKind(a, b) && DetectedObject.sameKind(b, a), "$a, $b")
        for ((a, b) in listOf("pepper" to "green pepper", "milk" to "oat milk", "carrot" to "carrot cake", "mil" to "milk"))
            assertFalse(DetectedObject.sameKind(a, b), "$a, $b")
    }

    @Test
    fun `a label is compared trimmed, with each run of spaces as one, in lower case`() {
        assertEquals("green lettuce", DetectedObject.plain("  Green \t lettuce "))
    }
}
