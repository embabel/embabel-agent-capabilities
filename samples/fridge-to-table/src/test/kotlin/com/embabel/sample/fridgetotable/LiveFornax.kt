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

import org.liberationdata.fornax.api.FornaxConfig
import java.net.URI

/**
 * Where the live tests run the models: on the Fornax4j Server at `FORNAX_URL` (with `FORNAX_API_KEY`, if it has one),
 * or in-process with `FORNAX_IN_PROCESS=true`; neither, and they don't run.
 */
object LiveFornax {

    val url: URI? = System.getenv("FORNAX_URL")?.takeIf(String::isNotBlank)?.let(URI::create)

    /** Where the models run, or null when the live tests don't run. */
    val config: FornaxConfig? = when {
        url != null -> FornaxConfig.builder().server(url, System.getenv("FORNAX_API_KEY")).build()
        System.getenv("FORNAX_IN_PROCESS") == "true" -> FornaxConfig.local()
        else -> null
    }

    /** For `@EnabledIf`. */
    @JvmStatic
    fun enabled() = config != null
}
