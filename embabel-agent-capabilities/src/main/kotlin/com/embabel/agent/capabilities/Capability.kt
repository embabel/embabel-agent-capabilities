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

/**
 * What a model can be asked to do, by name.
 *
 * Names are lowercase and match what Fornax4j's `GET /v1/models` lists under `capabilities`, so a provider's own
 * listing maps straight onto them. The set is open: a provider may report a capability this library has no
 * constant for yet, and it is kept rather than dropped.
 */
data class Capability(val name: String) {

    init {
        require(name.isNotBlank() && name == name.lowercase()) { "A capability name is lowercase and not blank, not '$name'" }
    }

    override fun toString() = name

    companion object {
        @JvmField val CHAT = Capability("chat")
        @JvmField val VISION = Capability("vision")
        @JvmField val AUDIO_INPUT = Capability("audio_input")
        @JvmField val TOOLS = Capability("tools")
        @JvmField val THINKING = Capability("thinking")
        @JvmField val EMBEDDING = Capability("embedding")
        @JvmField val RERANK = Capability("rerank")
        @JvmField val TRANSCRIPTION = Capability("transcription")
        @JvmField val SPEECH = Capability("speech")
        @JvmField val IMAGE = Capability("image")
        @JvmField val IMAGE_EDIT = Capability("image_edit")
        @JvmField val VIDEO = Capability("video")
        @JvmField val SONG = Capability("song")
        @JvmField val STEMS = Capability("stems")
        @JvmField val DETECTION = Capability("detection")
        @JvmField val SEGMENTATION = Capability("segmentation")
    }
}
