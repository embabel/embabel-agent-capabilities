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

/** Bytes a model made or takes in, such as a PNG or a WAV, with their MIME type. */
class Media(bytes: ByteArray, val mimeType: String) {

    private val content = bytes.copyOf()

    init {
        require(mimeType.isNotBlank()) { "Media needs a MIME type" }
    }

    /** A copy of the bytes. */
    val bytes: ByteArray get() = content.copyOf()

    val size: Int get() = content.size

    override fun equals(other: Any?) =
        other is Media && other.mimeType == mimeType && other.content.contentEquals(content)

    override fun hashCode() = 31 * mimeType.hashCode() + content.contentHashCode()

    override fun toString() = "Media($mimeType, $size bytes)"

    companion object {
        const val PNG = "image/png"
        const val WAV = "audio/wav"
        const val JPEG = "image/jpeg"
        const val GIF = "image/gif"
        const val BMP = "image/bmp"

        @JvmStatic fun png(bytes: ByteArray) = Media(bytes, PNG)

        @JvmStatic fun wav(bytes: ByteArray) = Media(bytes, WAV)
    }
}
