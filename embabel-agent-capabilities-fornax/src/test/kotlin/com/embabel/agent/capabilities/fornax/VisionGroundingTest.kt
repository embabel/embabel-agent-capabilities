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
package com.embabel.agent.capabilities.fornax

import com.embabel.agent.capabilities.Box
import com.embabel.agent.capabilities.DetectedObject
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VisionGroundingTest {

    private val json = jacksonObjectMapper()

    @Test
    fun `reads Qwen3-VL's boxes on its 0 to 1000 grid as fractions`() {
        val answer = """[{"bbox_2d": [155, 297, 367, 562], "label": "cup"}, {"bbox_2d": [0, 140, 1000, 1000], "label": " desk "}]"""

        assertEquals(
            listOf(DetectedObject("cup", Box(0.155, 0.297, 0.367, 0.562)), DetectedObject("desk", Box(0.0, 0.14, 1.0, 1.0))),
            VisionGrounding.objects(answer, json),
        )
    }

    @Test
    fun `finds the list inside a code fence or a sentence`() {
        val answer = "Here you go:\n```json\n[{\"bbox_2d\": [10, 20, 30, 40], \"label\": \"apple\"}]\n```"

        assertEquals(listOf(DetectedObject("apple", Box(0.01, 0.02, 0.03, 0.04))), VisionGrounding.objects(answer, json))
    }

    @Test
    fun `leaves out entries without a label or a usable box, and clamps corners past the edge`() {
        val answer = """[
            {"bbox_2d": [10, 20, 30], "label": "three corners"},
            {"bbox_2d": [10, 20, 30, 40]},
            {"bbox_2d": [50, 20, 30, 40], "label": "inside out"},
            {"bbox_2d": ["a", 20, 30, 40], "label": "not numbers"},
            {"bbox_2d": [-5, 900, 1010, 1200], "label": "past the edge"}
        ]"""

        assertEquals(listOf(DetectedObject("past the edge", Box(0.0, 0.9, 1.0, 1.0))), VisionGrounding.objects(answer, json))
    }

    @Test
    fun `keeps the boxes before an answer cut short at its token limit`() {
        val answer = """[{"bbox_2d": [10, 20, 30, 40], "label": "apple"}, {"bbox_2d": [50, 60, 70, 80], "label": "cup"}, {"bbox_2d": [1"""

        assertEquals(
            listOf(DetectedObject("apple", Box(0.01, 0.02, 0.03, 0.04)), DetectedObject("cup", Box(0.05, 0.06, 0.07, 0.08))),
            VisionGrounding.objects(answer, json),
        )
    }

    @Test
    fun `an answer that isn't a list is no objects`() {
        assertEquals(emptyList(), VisionGrounding.objects("Nothing here.", json))
        assertEquals(emptyList(), VisionGrounding.objects("[not json]", json))
        assertEquals(emptyList(), VisionGrounding.objects("[]", json))
    }

    @Test
    fun `asks for every object, or for the things named`() {
        assertTrue("every distinct object" in VisionGrounding.prompt(emptyList()))
        assertTrue("cup, keyboard" in VisionGrounding.prompt(listOf("cup", "keyboard")))
    }
}
