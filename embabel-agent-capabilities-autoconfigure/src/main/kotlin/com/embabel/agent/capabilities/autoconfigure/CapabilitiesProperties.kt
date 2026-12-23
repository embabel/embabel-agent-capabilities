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

/** `embabel.capabilities.*` */
@ConfigurationProperties(prefix = "embabel.capabilities")
class CapabilitiesProperties {

    /** Where generated images and speech are saved. Defaults to `embabel-agent-media` in the system temp directory. */
    var mediaDirectory: Path? = null

    /** Whether to register the agent tool for each capability that has exactly one provider. */
    var tools: Boolean = true

    val fornax = Fornax()

    /**
     * Where Fornax4j runs the models: in-process, in this JVM, unless [url] names a Fornax4j Server. [mode] overrides
     * that choice.
     */
    class Fornax {

        /**
         * A Fornax4j Server's address, such as `http://127.0.0.1:54154`: the models run there. Unset or blank, they run
         * in-process.
         */
        var url: URI? = null

        /** The server's API key, if it has one. Sent only over https, or over http to this machine. */
        var apiKey: String? = null

        /** In-process or on the server, whatever [url] says. Unset, a [url] means the server, and none in-process. */
        var mode: Mode? = null

        /** The address set, or null for none or a blank one. */
        val server: URI? get() = url?.takeIf { it.toString().isNotBlank() }

        val embedding = Embedding()
    }

    /** `embabel.capabilities.fornax.embedding.*`: embeddings through Fornax4j, Embabel Agent's `EmbeddingService`. */
    class Embedding {

        /**
         * The Fornax4j embedding model, such as `bge-m3`: set, there is a `FornaxEmbeddingService` for it. Unset or
         * blank, there is none.
         */
        var model: String? = null

        /** The length of its vectors, if known. Unset, they are learned from the first one it embeds. */
        var dimensions: Int? = null
    }

    /** Where the models run. */
    enum class Mode {
        /** In this JVM, on this machine's GPU: needs Fornax4j's engines and natives on the classpath. */
        IN_PROCESS,

        /** On the Fornax4j Server at `embabel.capabilities.fornax.url`, which must be set. */
        SERVER,
    }
}
