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
import com.embabel.agent.capabilities.tools.ImageTools
import com.embabel.agent.capabilities.tools.ObjectDetectionTools
import com.embabel.agent.capabilities.tools.SpeechTools
import com.embabel.agent.capabilities.tools.TranscriptionTools
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.autoconfigure.condition.ConditionalOnSingleCandidate
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import java.nio.file.Path

/**
 * A Fornax4j server as a capability provider, when `embabel.capabilities.fornax.url` is set and not blank
 * (`url: ${FORNAX_URL:}` with the variable unset means no Fornax, not a failed start).
 *
 * Runs before [CapabilitiesAutoConfiguration], so that its tools see the provider.
 */
@AutoConfiguration(before = [CapabilitiesAutoConfiguration::class])
@ConditionalOnClass(FornaxCapabilities::class)
@ConditionalOnExpression("!'\${embabel.capabilities.fornax.url:}'.isBlank()")
@EnableConfigurationProperties(CapabilitiesProperties::class)
class FornaxCapabilitiesAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    fun fornaxCapabilities(properties: CapabilitiesProperties): FornaxCapabilities = with(properties.fornax) {
        FornaxCapabilities(url!!, apiKey?.takeIf(String::isNotBlank), requestTimeout)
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
