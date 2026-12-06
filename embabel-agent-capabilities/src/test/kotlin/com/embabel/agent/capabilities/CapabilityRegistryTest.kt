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
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CapabilityRegistryTest {

    private fun model(id: String, availability: Availability, vararg capabilities: Capability) =
        CapableModel(id, "test", capabilities.toSet(), availability)

    @Test
    fun `prefers a loaded model over a loading, unknown or cold one`() {
        val registry = CapabilityRegistry(listOf(ModelSource {
            listOf(
                model("cold", Availability.NOT_LOADED, Capability.IMAGE),
                model("unknown", Availability.UNKNOWN, Capability.IMAGE),
                model("loading", Availability.LOADING, Capability.IMAGE),
                model("warm", Availability.LOADED, Capability.IMAGE),
            )
        }))

        assertEquals("warm", registry.preferred(Capability.IMAGE)?.id)
    }

    @Test
    fun `a cold model is still offered when it is the only one`() {
        val registry = CapabilityRegistry(listOf(ModelSource { listOf(model("cold", Availability.NOT_LOADED, Capability.SPEECH)) }))

        assertEquals("cold", registry.preferred(Capability.SPEECH)?.id)
    }

    @Test
    fun `nothing is preferred for a capability no model has`() {
        val registry = CapabilityRegistry(listOf(ModelSource { listOf(model("chat", Availability.LOADED, Capability.CHAT)) }))

        assertNull(registry.preferred(Capability.SONG))
    }

    @Test
    fun `a failing source leaves out only its own models`() {
        val registry = CapabilityRegistry(listOf(
            ModelSource { throw IllegalStateException("down") },
            ModelSource { listOf(model("ok", Availability.LOADED, Capability.TRANSCRIPTION, Capability.CHAT)) },
        ))

        assertEquals(listOf("ok"), registry.models().map { it.id })
        assertEquals(listOf(Capability.CHAT, Capability.TRANSCRIPTION), registry.capabilities().toList())
    }

    @Test
    fun `a source interrupted while listing keeps the thread's interrupt`() {
        val registry = CapabilityRegistry(listOf(ModelSource { throw InterruptedException("stopping") }))

        try {
            assertEquals(emptyList(), registry.models())
            assertTrue(Thread.currentThread().isInterrupted, "the interrupt was swallowed")
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `a capability name the library has no constant for is kept`() {
        val ocr = Capability("ocr")
        val registry = CapabilityRegistry(listOf(ModelSource { listOf(model("paddle", Availability.LOADED, ocr)) }))

        assertEquals("paddle", registry.preferred(ocr)?.id)
    }

    @Test
    fun `capability names are lowercase`() {
        assertThrows<IllegalArgumentException> { Capability("Image") }
        assertThrows<IllegalArgumentException> { Capability(" ") }
    }
}
