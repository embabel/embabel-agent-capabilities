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
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows

class ModelCapabilityTest {

    @Test
    fun `an image request needs a prompt, a positive size and from 1 to 8 images`() {
        assertThrows<IllegalArgumentException> { ImageRequest(" ") }
        assertThrows<IllegalArgumentException> { ImageRequest("x", width = 0) }
        assertThrows<IllegalArgumentException> { ImageRequest("x", height = -16) }
        assertThrows<IllegalArgumentException> { ImageRequest("x", count = 0) }
        assertThrows<IllegalArgumentException> { ImageRequest("x", count = ImageRequest.MAX_IMAGES + 1) }
        assertDoesNotThrow { ImageRequest("x", count = ImageRequest.MAX_IMAGES) }
    }

    @Test
    fun `a speech request needs text and a speed from 0_25 to 4`() {
        assertThrows<IllegalArgumentException> { SpeechRequest("") }
        assertThrows<IllegalArgumentException> { SpeechRequest("hi", speed = 0.2f) }
        assertThrows<IllegalArgumentException> { SpeechRequest("hi", speed = 4.5f) }
        assertDoesNotThrow { SpeechRequest("hi", speed = 0.25f) }
        assertDoesNotThrow { SpeechRequest("hi", speed = 4f) }
    }

    @Test
    fun `a rerank request needs a query, from 1 to 1000 documents and a positive topN`() {
        assertThrows<IllegalArgumentException> { RerankRequest(" ", listOf("a")) }
        assertThrows<IllegalArgumentException> { RerankRequest("q", emptyList()) }
        assertThrows<IllegalArgumentException> { RerankRequest("q", List(RerankRequest.MAX_DOCUMENTS + 1) { "d" }) }
        assertThrows<IllegalArgumentException> { RerankRequest("q", listOf("a"), topN = 0) }
        assertDoesNotThrow { RerankRequest("q", List(RerankRequest.MAX_DOCUMENTS) { "d" }, topN = 5) }
    }

    @Test
    fun `media needs a MIME type`() {
        assertThrows<IllegalArgumentException> { Media(byteArrayOf(1), " ") }

    }
}
