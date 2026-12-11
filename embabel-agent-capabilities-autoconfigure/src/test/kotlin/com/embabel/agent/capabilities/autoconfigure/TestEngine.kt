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
package com.embabel.agent.capabilities.autoconfigure

import org.liberationdata.fornax.api.Capability
import org.liberationdata.fornax.api.FornaxConfig
import org.liberationdata.fornax.api.Model
import org.liberationdata.fornax.api.ModelInfo
import org.liberationdata.fornax.api.spi.LocalProvider

/** An in-process engine with one image model and nothing else, found as Fornax4j's own are, so the in-process mode starts. */
class TestEngine : LocalProvider {

    class Factory : LocalProvider.Factory {
        override fun create(config: FornaxConfig, shared: LocalProvider.Shared): LocalProvider = TestEngine()
    }

    override fun capabilities(): Set<Capability> = setOf(Capability.IMAGE)

    override fun open(id: String): Model? = null

    override fun models(): List<ModelInfo> = listOf(ModelInfo("test-image", setOf(Capability.IMAGE)))

    override fun close() {}
}
