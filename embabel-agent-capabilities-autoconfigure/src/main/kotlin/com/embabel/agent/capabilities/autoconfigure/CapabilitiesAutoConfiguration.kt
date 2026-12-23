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

import com.embabel.agent.capabilities.CapabilityRegistry
import com.embabel.agent.capabilities.DirectoryMediaStore
import com.embabel.agent.capabilities.ImageGeneration
import com.embabel.agent.capabilities.MediaStore
import com.embabel.agent.capabilities.ModelSource
import com.embabel.agent.capabilities.ObjectDetection
import com.embabel.agent.capabilities.SpeechSynthesis
import com.embabel.agent.capabilities.Transcription
import com.embabel.agent.capabilities.fornax.FornaxCapabilities
import com.embabel.agent.capabilities.fornax.FornaxEmbeddingService
import com.embabel.agent.capabilities.tools.ImageTools
import com.embabel.agent.capabilities.tools.ObjectDetectionTools
import com.embabel.agent.capabilities.tools.SpeechTools
import com.embabel.agent.capabilities.tools.TranscriptionTools
import org.fornax4j.api.Fornax
import org.fornax4j.api.FornaxConfig
import org.fornax4j.api.spi.LocalProvider
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionOutcome
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.autoconfigure.condition.ConditionalOnSingleCandidate
import org.springframework.boot.autoconfigure.condition.SpringBootCondition
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.ConditionContext
import org.springframework.context.annotation.Conditional
import org.springframework.core.io.ResourceLoader
import org.springframework.core.type.AnnotatedTypeMetadata
import java.nio.file.Path
import java.util.ServiceLoader

/**
 * Fornax4j as a capability provider: one [Fornax] for the application, closed with it (which unloads its models), and
 * a [FornaxCapabilities] over it.
 *
 * The models run on the Fornax4j Server at `embabel.capabilities.fornax.url` when it is set, and in-process, in this
 * JVM, when it isn't; `embabel.capabilities.fornax.mode` (`in-process` or `server`) overrides that. An application may
 * give its own [FornaxConfig] bean instead (to put some models on another server, say), or its own [Fornax]: with the
 * [FornaxConfig] it was opened with as a bean too, as a [Fornax] doesn't say where it runs its models, and the provider
 * downloads in-process only the models the config keeps in-process.
 *
 * With `embabel.capabilities.fornax.embedding.model` set, there is also a [FornaxEmbeddingService] for that model,
 * Embabel Agent's `EmbeddingService`, closed with the application before the [Fornax] is.
 *
 * Runs before [CapabilitiesAutoConfiguration], so that its tools see the provider.
 */
@AutoConfiguration(before = [CapabilitiesAutoConfiguration::class])
@ConditionalOnClass(FornaxCapabilities::class, Fornax::class)
@EnableConfigurationProperties(CapabilitiesProperties::class)
class FornaxCapabilitiesAutoConfiguration {

    private val logger = LoggerFactory.getLogger(FornaxCapabilitiesAutoConfiguration::class.java)

    @Bean
    @ConditionalOnMissingBean
    fun fornaxConfig(properties: CapabilitiesProperties): FornaxConfig = fornaxConfig(properties.fornax)

    /** The application's one [Fornax]: each keeps its own memory budget, so there is never a second. */
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    fun fornax(config: FornaxConfig, resources: ResourceLoader): Fornax {
        val server = config.server()
        if (server == null) {
            check(ServiceLoader.load(LocalProvider.Factory::class.java, resources.classLoader).findFirst().isPresent) {
                "Fornax4j would run the models in-process, as embabel.capabilities.fornax.url isn't set, but no Fornax4j " +
                    "engine is on the classpath. Depend on embabel-agent-starter-capabilities, which has them (or on " +
                    "org.fornax4j:fornax and org.fornax4j:fornax-natives), or set embabel.capabilities.fornax.url to use a " +
                    "Fornax4j Server"
            }
            logger.info("Fornax4j runs the models in-process, on this machine's GPU")
        } else {
            logger.info("Fornax4j runs the models on the Fornax4j Server at {}", server)
        }
        return Fornax.open(config)
    }

    @Bean
    @ConditionalOnMissingBean
    fun fornaxCapabilities(fornax: Fornax, config: FornaxConfig) = FornaxCapabilities(fornax, config)

    /**
     * Embeddings from the Fornax4j model `embabel.capabilities.fornax.embedding.model`, opened on the first embed. Closed
     * with the application, before the [Fornax] it depends on: embeds running then finish before their model goes.
     * Missing only as a [FornaxEmbeddingService]: another `EmbeddingService` (Embabel's own ONNX or OpenAI one) doesn't
     * stop it, as the model was named here on purpose, and Embabel chooses among embedding services by name.
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    @Conditional(EmbeddingModelSet::class)
    fun fornaxEmbeddingService(capabilities: FornaxCapabilities, properties: CapabilitiesProperties): FornaxEmbeddingService {
        val embedding = properties.fornax.embedding
        return capabilities.embeddingService(checkNotNull(embedding.model).trim(), embedding.dimensions)
    }

    /** Whether `embabel.capabilities.fornax.embedding.model` is set, and not blank (as from an unset variable). */
    internal class EmbeddingModelSet : SpringBootCondition() {
        override fun getMatchOutcome(context: ConditionContext, metadata: AnnotatedTypeMetadata): ConditionOutcome {
            val model = context.environment.getProperty(EMBEDDING_MODEL)
            return if (model.isNullOrBlank()) ConditionOutcome.noMatch("$EMBEDDING_MODEL isn't set")
            else ConditionOutcome.match("$EMBEDDING_MODEL is $model")
        }
    }

    companion object {

        /** The property naming the Fornax4j embedding model. */
        const val EMBEDDING_MODEL = "embabel.capabilities.fornax.embedding.model"

        /**
         * Where the models run, from `embabel.capabilities.fornax.*`: on the server at `url` if it is set, else
         * in-process; `mode` overrides that.
         *
         * @throws IllegalStateException for `mode: server` without a `url`
         * @throws IllegalArgumentException for a `url` that isn't http(s), or a key that would go to it in the clear
         */
        @JvmStatic
        fun fornaxConfig(fornax: CapabilitiesProperties.Fornax): FornaxConfig {
            val server = fornax.server
            val mode = fornax.mode ?: if (server == null) CapabilitiesProperties.Mode.IN_PROCESS else CapabilitiesProperties.Mode.SERVER
            return when (mode) {
                CapabilitiesProperties.Mode.IN_PROCESS -> FornaxConfig.local()
                CapabilitiesProperties.Mode.SERVER -> FornaxConfig.builder().server(
                    checkNotNull(server) {
                        "embabel.capabilities.fornax.mode is server, but embabel.capabilities.fornax.url isn't set: set " +
                            "the Fornax4j Server's address (such as ${FornaxCapabilities.DEFAULT_URL}), or leave the mode " +
                            "out to run the models in-process"
                    },
                    fornax.apiKey?.takeIf(String::isNotBlank),
                ).build()
            }
        }
    }
}

/**
 * The registry over every [ModelSource], a [MediaStore], and an agent tool for each capability that has exactly
 * one provider. An application with several providers of one capability picks one and registers its tool itself.
 */
@AutoConfiguration
@EnableConfigurationProperties(CapabilitiesProperties::class)
class CapabilitiesAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    fun capabilityRegistry(sources: ObjectProvider<ModelSource>) = CapabilityRegistry(sources.orderedStream().toList())

    @Bean
    @ConditionalOnMissingBean
    fun mediaStore(properties: CapabilitiesProperties): MediaStore = DirectoryMediaStore(
        properties.mediaDirectory ?: Path.of(System.getProperty("java.io.tmpdir"), "embabel-agent-media")
    )

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnSingleCandidate(ImageGeneration::class)
    @ConditionalOnProperty(prefix = "embabel.capabilities", name = ["tools"], matchIfMissing = true)
    fun imageTools(images: ImageGeneration, store: MediaStore) = ImageTools(images, store)

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnSingleCandidate(SpeechSynthesis::class)
    @ConditionalOnProperty(prefix = "embabel.capabilities", name = ["tools"], matchIfMissing = true)
    fun speechTools(speech: SpeechSynthesis, store: MediaStore) = SpeechTools(speech, store)

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnSingleCandidate(Transcription::class)
    @ConditionalOnProperty(prefix = "embabel.capabilities", name = ["tools"], matchIfMissing = true)
    fun transcriptionTools(transcription: Transcription, store: MediaStore) = TranscriptionTools(transcription, store)

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnSingleCandidate(ObjectDetection::class)
    @ConditionalOnProperty(prefix = "embabel.capabilities", name = ["tools"], matchIfMissing = true)
    fun objectDetectionTools(detection: ObjectDetection, store: MediaStore) = ObjectDetectionTools(detection, store)
}
