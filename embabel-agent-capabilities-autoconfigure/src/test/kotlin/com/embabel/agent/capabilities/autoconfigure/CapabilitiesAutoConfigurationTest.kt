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
import com.embabel.agent.capabilities.tools.ImageTools
import com.embabel.agent.capabilities.tools.ObjectDetectionTools
import com.embabel.agent.capabilities.tools.SpeechTools
import com.embabel.agent.capabilities.tools.TranscriptionTools
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import java.nio.file.Path

class CapabilitiesAutoConfigurationTest {

    private val runner = ApplicationContextRunner().withConfiguration(
        AutoConfigurations.of(FornaxCapabilitiesAutoConfiguration::class.java, CapabilitiesAutoConfiguration::class.java)
    )

    @Test
    fun `without a Fornax address there is a registry and a store, but no provider and no tools`() {
        runner.run { context ->
            assertThat(context).hasSingleBean(CapabilityRegistry::class.java)
            assertThat(context).hasSingleBean(DirectoryMediaStore::class.java)
            assertThat(context).doesNotHaveBean(FornaxCapabilities::class.java)
            assertThat(context).doesNotHaveBean(ImageTools::class.java)
            assertThat(context.getBean(MediaStore::class.java).toString()).isEqualTo(
                "DirectoryMediaStore(${Path.of(System.getProperty("java.io.tmpdir"), "embabel-agent-media")})"
            )
        }
    }

    @Test
    fun `a Fornax address brings the provider and a tool for each of its capabilities`() {
        runner.withPropertyValues("embabel.capabilities.fornax.url=http://127.0.0.1:54154", "embabel.capabilities.fornax.api-key=k")
            .run { context ->
                assertThat(context).hasSingleBean(FornaxCapabilities::class.java)
                assertThat(context).hasSingleBean(ImageTools::class.java)
                assertThat(context).hasSingleBean(SpeechTools::class.java)
                assertThat(context).hasSingleBean(TranscriptionTools::class.java)
                assertThat(context).hasSingleBean(ObjectDetectionTools::class.java)
                assertThat(context.getBean(Reranking::class.java)).isSameAs(context.getBean(FornaxCapabilities::class.java))
                assertThat(context.getBean(CapabilityRegistry::class.java)).isNotNull
            }
    }

    @Test
    fun `an empty Fornax address, as from an unset variable, brings no provider`() {
        runner.withPropertyValues("embabel.capabilities.fornax.url=")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean(FornaxCapabilities::class.java)
                assertThat(context).doesNotHaveBean(ImageTools::class.java)
            }
    }

    @Test
    fun `without the Fornax module on the classpath, a Fornax address brings no provider and no failure`() {
        runner.withPropertyValues("embabel.capabilities.fornax.url=http://127.0.0.1:54154")
            .withClassLoader(FilteredClassLoader(FornaxCapabilities::class.java))
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasSingleBean(CapabilityRegistry::class.java)
                assertThat(context).doesNotHaveBean(ImageTools::class.java)
            }
    }

    @Test
    fun `tools can be turned off`() {
        runner.withPropertyValues("embabel.capabilities.fornax.url=http://127.0.0.1:54154", "embabel.capabilities.tools=false")
            .run { context ->
                assertThat(context).hasSingleBean(FornaxCapabilities::class.java)
                assertThat(context).doesNotHaveBean(ImageTools::class.java)
                assertThat(context).doesNotHaveBean(ObjectDetectionTools::class.java)
            }
    }

    @Test
    fun `two image providers get no tool, so the application picks`() {
        runner.withPropertyValues("embabel.capabilities.fornax.url=http://127.0.0.1:54154")
            .withBean("otherImages", ImageGeneration::class.java, { ImageGeneration { listOf(Media.png(byteArrayOf())) } })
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
                assertThat(context.getBean(CapabilityRegistry::class.java).models().map { it.id }).containsExactly("own")
                assertThat(context.getBean(MediaStore::class.java).toString()).isEqualTo("DirectoryMediaStore(/tmp/configured-media)")
            }
    }
}
