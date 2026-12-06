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

import org.slf4j.LoggerFactory

/** Whether a model is ready to run, as its provider says. Declared from most to least ready. */
enum class Availability {
    LOADED,
    LOADING,

    /** The provider doesn't say. */
    UNKNOWN,

    /** Available, but cold: the first call loads it (or, on a server that loads only on request, is refused). */
    NOT_LOADED,
}

/**
 * A model a provider offers, and what it can do.
 *
 * @property provider the name of the provider that offers it, such as `fornax`
 * @property kind the provider's own word for the model's kind, if it gives one
 */
data class CapableModel @JvmOverloads constructor(
    val id: String,
    val provider: String,
    val capabilities: Set<Capability>,
    val availability: Availability = Availability.UNKNOWN,
    val kind: String? = null,
) {
    fun can(capability: Capability) = capability in capabilities
}

/** Lists the models one provider offers. */
fun interface ModelSource {

    /** The models offered now. May throw if the provider can't be reached. */
    fun models(): List<CapableModel>
}

/**
 * Which models can do what, across every [ModelSource].
 *
 * Asked afresh each time, since models load and unload. A source that fails is left out of that answer and
 * logged, so that one provider being down doesn't hide the others.
 */
class CapabilityRegistry(private val sources: List<ModelSource>) {

    private val logger = LoggerFactory.getLogger(CapabilityRegistry::class.java)

    fun models(): List<CapableModel> = sources.flatMap { source ->
        try {
            source.models()
        } catch (e: Exception) {
            if (e is InterruptedException) Thread.currentThread().interrupt()   // left out like any failure, but not swallowed
            logger.warn("Couldn't list the models of {}: {}", source, e.message)
            emptyList()
        }
    }

    fun models(capability: Capability): List<CapableModel> = models().filter { it.can(capability) }

    /** The readiest model that can do [capability] (loaded before loading before cold), or null if none can. */
    fun preferred(capability: Capability): CapableModel? = models(capability).minByOrNull { it.availability.ordinal }

    fun capabilities(): Set<Capability> = models().flatMapTo(sortedSetOf(compareBy { it.name })) { it.capabilities }
}
