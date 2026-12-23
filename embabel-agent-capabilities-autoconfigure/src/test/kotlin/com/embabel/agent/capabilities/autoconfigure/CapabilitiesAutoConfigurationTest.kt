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

import com.embabel.agent.capabilities.Capability
import com.embabel.agent.capabilities.CapabilityRegistry
import com.embabel.agent.capabilities.CapableModel
import com.embabel.agent.capabilities.DirectoryMediaStore
import com.embabel.agent.capabilities.ImageGeneration
import com.embabel.agent.capabilities.Media
import com.embabel.agent.capabilities.MediaStore
import com.embabel.agent.capabilities.ModelSource
import com.embabel.agent.capabilities.Reranking
import com.embabel.agent.capabilities.fornax.FornaxCapabilities
import com.embabel.agent.capabilities.fornax.FornaxEmbeddingService
import com.embabel.common.ai.model.EmbeddingService
import com.embabel.agent.capabilities.tools.ImageTools
import com.embabel.agent.capabilities.tools.ObjectDetectionTools
import com.embabel.agent.capabilities.tools.SpeechTools
import com.embabel.agent.capabilities.tools.TranscriptionTools
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.fornax4j.api.Fornax
import org.fornax4j.api.FornaxConfig
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.core.io.ClassPathResource
import java.net.URI
import java.nio.file.Path

class CapabilitiesAutoConfigurationTest {

    private val runner = ApplicationContextRunner().withConfiguration(
        AutoConfigurations.of(FornaxCapabilitiesAutoConfiguration::class.java, CapabilitiesAutoConfiguration::class.java)
    )

    @Test
    fun `without a Fornax address, the models run in-process, with a tool for each capability`() {
        runner.run { context ->
            assertThat(context).hasNotFailed()
            val fornax = context.getBean(FornaxCapabilities::class.java)
            assertThat(fornax.inProcess).isTrue()
            assertThat(fornax.server).isNull()
            assertThat(context).hasSingleBean(Fornax::class.java)
            assertThat(context).hasSingleBean(ImageTools::class.java)
            assertThat(context).hasSingleBean(SpeechTools::class.java)
            assertThat(context).hasSingleBean(TranscriptionTools::class.java)
            assertThat(context).hasSingleBean(ObjectDetectionTools::class.java)
            assertThat(context.getBean(CapabilityRegistry::class.java).models().map { it.id }).containsExactly("test-image")
            assertThat(context.getBean(MediaStore::class.java).toString()).isEqualTo(
                "DirectoryMediaStore(${Path.of(System.getProperty("java.io.tmpdir"), "embabel-agent-media")})"
            )
        }
    }

    @Test
    fun `a Fornax address puts the models on that server, with a tool for each capability`() {
        runner.withPropertyValues("embabel.capabilities.fornax.url=http://127.0.0.1:54154", "embabel.capabilities.fornax.api-key=k")
            .run { context ->
                val fornax = context.getBean(FornaxCapabilities::class.java)
                assertThat(fornax.inProcess).isFalse()
                assertThat(fornax.server).isEqualTo(URI.create("http://127.0.0.1:54154"))
                assertThat(context.getBean(FornaxConfig::class.java).toString()).contains("http://127.0.0.1:54154 (with a key)")
                assertThat(context).hasSingleBean(ImageTools::class.java)
                assertThat(context).hasSingleBean(SpeechTools::class.java)
                assertThat(context).hasSingleBean(TranscriptionTools::class.java)
                assertThat(context).hasSingleBean(ObjectDetectionTools::class.java)
                assertThat(context.getBean(Reranking::class.java)).isSameAs(fornax)
            }
    }

    @Test
    fun `an empty Fornax address, as from an unset variable, runs the models in-process`() {
        runner.withPropertyValues("embabel.capabilities.fornax.url=")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context.getBean(FornaxCapabilities::class.java).inProcess).isTrue()
            }
    }

    @Test
    fun `mode in-process runs the models in-process, even with an address`() {
        runner.withPropertyValues("embabel.capabilities.fornax.url=http://127.0.0.1:54154", "embabel.capabilities.fornax.mode=in-process")
            .run { context -> assertThat(context.getBean(FornaxCapabilities::class.java).inProcess).isTrue() }
    }

    @Test
    fun `mode server with an address uses it`() {
        runner.withPropertyValues("embabel.capabilities.fornax.url=http://127.0.0.1:54154", "embabel.capabilities.fornax.mode=server")
            .run { context ->
                assertThat(context.getBean(FornaxCapabilities::class.java).server).isEqualTo(URI.create("http://127.0.0.1:54154"))
            }
    }

    @Test
    fun `mode server without an address is a clear startup error`() {
        runner.withPropertyValues("embabel.capabilities.fornax.mode=server")
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure).rootCause().hasMessageContaining(
                    "embabel.capabilities.fornax.mode is server, but embabel.capabilities.fornax.url isn't set"
                )
            }
    }

    @Test
    fun `a key that would go to another machine in the clear is a startup error`() {
        runner.withPropertyValues("embabel.capabilities.fornax.url=http://gpu-box:54154", "embabel.capabilities.fornax.api-key=k")
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure).rootCause().hasMessageContaining("in the clear")
            }
    }

    @Test
    fun `in-process with no Fornax4j engine on the classpath is a startup error saying what to add`() {
        runner.withClassLoader(FilteredClassLoader(ClassPathResource(ENGINES)))
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure).rootCause()
                    .hasMessageContaining("no Fornax4j engine is on the classpath")
                    .hasMessageContaining("embabel-agent-starter-capabilities")
                    .hasMessageContaining("embabel.capabilities.fornax.url")
            }
    }

    @Test
    fun `a server needs no engine on the classpath`() {
        runner.withClassLoader(FilteredClassLoader(ClassPathResource(ENGINES)))
            .withPropertyValues("embabel.capabilities.fornax.url=http://127.0.0.1:54154")
            .run { context -> assertThat(context).hasNotFailed() }
    }

    @Test
    fun `the one Fornax is closed with the application`() {
        lateinit var fornax: Fornax
        runner.run { context -> fornax = context.getBean(Fornax::class.java) }

        assertThrows<IllegalStateException> { fornax.models() }
    }

    @Test
    fun `an application's own Fornax config decides where the models run`() {
        runner.withBean(FornaxConfig::class.java, { FornaxConfig.builder().server(URI.create("http://127.0.0.1:9")).build() })
            .run { context -> assertThat(context.getBean(FornaxCapabilities::class.java).server).isEqualTo(URI.create("http://127.0.0.1:9")) }
    }

    @Test
    fun `an application's own Fornax, with the config it was opened with, is the one the provider uses`() {
        val config = FornaxConfig.builder().server(URI.create("http://127.0.0.1:9")).build()
        val own = Fornax.open(config)
        runner.withBean(FornaxConfig::class.java, { config })
            .withBean(Fornax::class.java, { own })
            .run { context ->
                assertThat(context).hasSingleBean(Fornax::class.java)
                assertThat(context.getBean(Fornax::class.java)).isSameAs(own)
                assertThat(context.getBean(FornaxCapabilities::class.java).server).isEqualTo(URI.create("http://127.0.0.1:9"))
            }
        own.close()
    }

    @Test
    fun `without the Fornax module on the classpath, there is no provider and no failure`() {
        runner.withClassLoader(FilteredClassLoader(FornaxCapabilities::class.java))
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasSingleBean(CapabilityRegistry::class.java)
                assertThat(context).doesNotHaveBean(ImageTools::class.java)
                assertThat(context).doesNotHaveBean(Fornax::class.java)
            }
    }

    @Test
    fun `tools can be turned off`() {
        runner.withPropertyValues("embabel.capabilities.tools=false")
            .run { context ->
                assertThat(context).hasSingleBean(FornaxCapabilities::class.java)
                assertThat(context).doesNotHaveBean(ImageTools::class.java)
                assertThat(context).doesNotHaveBean(ObjectDetectionTools::class.java)
            }
    }

    @Test
    fun `two image providers get no tool, so the application picks`() {
        runner.withBean("otherImages", ImageGeneration::class.java, { ImageGeneration { listOf(Media.png(byteArrayOf())) } })
            .run { context ->
                assertThat(context).doesNotHaveBean(ImageTools::class.java)
                assertThat(context).hasSingleBean(SpeechTools::class.java)
            }
    }

    @Test
    fun `an application's own media store wins`() {
        val own = object : MediaStore {
            override fun save(media: Media) = throw UnsupportedOperationException()
            override fun load(id: String): Media? = null
        }
        runner.withBean(MediaStore::class.java, { own }).run { context ->
            assertThat(context.getBean(MediaStore::class.java)).isSameAs(own)
        }
    }

    @Test
    fun `the registry asks every model source, and the store keeps media where configured`() {
        val source = ModelSource { listOf(CapableModel("own", "app", setOf(Capability.IMAGE))) }
        runner.withBean(ModelSource::class.java, { source })
            .withPropertyValues("embabel.capabilities.media-directory=/tmp/configured-media")
            .run { context ->
                assertThat(context.getBean(CapabilityRegistry::class.java).models().map { it.id }).containsExactlyInAnyOrder("own", "test-image")
                assertThat(context.getBean(MediaStore::class.java).toString()).isEqualTo("DirectoryMediaStore(/tmp/configured-media)")
            }
    }

    @Test
    fun `without an embedding model, there is no Fornax4j embedding service`() {
        runner.run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context).doesNotHaveBean(EmbeddingService::class.java)
        }
    }

    @Test
    fun `an empty embedding model, as from an unset variable, is none`() {
        runner.withPropertyValues("embabel.capabilities.fornax.embedding.model=")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean(EmbeddingService::class.java)
            }
    }

    @Test
    fun `an embedding model gives a Fornax4j embedding service for it`() {
        runner.withPropertyValues("embabel.capabilities.fornax.embedding.model=bge-m3", "embabel.capabilities.fornax.embedding.dimensions=1024")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasSingleBean(EmbeddingService::class.java)
                val embeddings = context.getBean(EmbeddingService::class.java)
                assertThat(embeddings).isInstanceOf(FornaxEmbeddingService::class.java)
                assertThat(embeddings.name).isEqualTo("bge-m3")
                assertThat(embeddings.provider).isEqualTo("fornax")
                assertThat(embeddings.dimensions).isEqualTo(1024)
            }
    }

    @Test
    fun `an embedding model on a server needs the server only when it embeds, not to start`() {
        runner.withPropertyValues("embabel.capabilities.fornax.url=http://127.0.0.1:9", "embabel.capabilities.fornax.embedding.model=bge-m3")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasSingleBean(FornaxEmbeddingService::class.java)
            }
    }

    @Test
    fun `the embedding service is closed with the application`() {
        lateinit var embeddings: EmbeddingService
        runner.withPropertyValues("embabel.capabilities.fornax.embedding.model=bge-m3")
            .run { context -> embeddings = context.getBean(EmbeddingService::class.java) }

        assertThrows<IllegalStateException> { embeddings.embed("hello") }
    }

    @Test
    fun `the embedding service depends on the Fornax, so it closes first`() {
        runner.withPropertyValues("embabel.capabilities.fornax.embedding.model=bge-m3")
            .run { context ->
                val beans = context.beanFactory
                assertThat(beans.getDependenciesForBean("fornaxEmbeddingService")).contains("fornaxCapabilities")
                assertThat(beans.getDependenciesForBean("fornaxCapabilities")).contains("fornax")
            }
    }

    @Test
    fun `another embedding service, such as Embabel's own, sits beside the Fornax4j one`() {
        runner.withPropertyValues("embabel.capabilities.fornax.embedding.model=bge-m3")
            .withBean("otherEmbeddings", EmbeddingService::class.java, { OwnEmbeddings.service() })
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context.getBeansOfType(EmbeddingService::class.java).values.map { it.name })
                    .containsExactlyInAnyOrder("own", "bge-m3")
            }
    }

    @Test
    fun `an application's own Fornax4j embedding service wins`() {
        runner.withPropertyValues("embabel.capabilities.fornax.embedding.model=bge-m3")
            .withBean(FornaxEmbeddingService::class.java, { OwnEmbeddings.service() })
            .run { context ->
                assertThat(context).hasSingleBean(FornaxEmbeddingService::class.java)
                assertThat(context.getBean(FornaxEmbeddingService::class.java).name).isEqualTo("own")
            }
    }

    private companion object {
        /** Where Fornax4j's engines are found: hidden, there are none. */
        const val ENGINES = "META-INF/services/org.fornax4j.api.spi.LocalProvider\$Factory"
    }
}

/** An application's own embedding service, over an embedder of its own. */
private object OwnEmbeddings {
    fun service() = FornaxEmbeddingService(object : org.fornax4j.api.Embedder {
        override fun id() = "own"
        override fun capabilities() = setOf(org.fornax4j.api.Capability.EMBEDDING)
        override fun embed(texts: List<String>) = org.fornax4j.api.Embeddings(Array(texts.size) { floatArrayOf(1f) }, 0)
    })
}
