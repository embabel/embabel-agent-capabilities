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

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.nio.file.Path
import java.time.Duration

/** `embabel.capabilities.*` */
@ConfigurationProperties(prefix = "embabel.capabilities")
class CapabilitiesProperties {

    /** Where generated images and speech are saved. Defaults to `embabel-agent-media` in the system temp directory. */
    var mediaDirectory: Path? = null

    /** Whether to register the agent tool for each capability that has exactly one provider. */
    var tools: Boolean = true

    val fornax = Fornax()

    class Fornax {

        /** A Fornax4j server's address, such as `http://127.0.0.1:54154`. Fornax is used only when this is set. */
        var url: URI? = null

        /** The server's API key, if it has one. */
        var apiKey: String? = null

        /** How long one call may take. An image or a long transcription can take minutes. */
        var requestTimeout: Duration = Duration.ofMinutes(10)
    }
}
