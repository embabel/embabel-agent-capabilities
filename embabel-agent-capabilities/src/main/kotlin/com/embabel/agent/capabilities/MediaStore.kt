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

import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/**
 * Where generated media is kept, so that an agent can refer to it by id rather than carry the bytes.
 *
 * A tool saves what a model made and gives the agent the id. Another tool takes that id back. Ids are the only
 * way in: a tool never reads a path an agent supplies.
 */
interface MediaStore {

    fun save(media: Media): MediaRef

    /** The media saved under [id], or null if there is none. */
    fun load(id: String): Media?
}

/**
 * @property location where the media can be found outside the store, such as a file path, if it has one
 */
data class MediaRef(
    val id: String,
    val mimeType: String,
    val sizeBytes: Long,
    val location: String? = null,
)

/** Keeps media as files in one directory, named by a random id and an extension for their type: PNG, JPEG, GIF, BMP or WAV. */
class DirectoryMediaStore(private val directory: Path) : MediaStore {

    override fun save(media: Media): MediaRef {
        Files.createDirectories(directory)
        val extension = EXTENSIONS[media.mimeType] ?: throw IllegalArgumentException("Can't store ${media.mimeType}")
        val id = "${UUID.randomUUID()}.$extension"
        val file = directory.resolve(id)
        Files.write(file, media.bytes)
        return MediaRef(id, media.mimeType, media.size.toLong(), file.toAbsolutePath().toString())
    }

    override fun load(id: String): Media? {
        if (!ID.matches(id)) return null
        val mimeType = EXTENSIONS.entries.firstOrNull { id.endsWith(".${it.value}") }?.key ?: return null
        val file = directory.resolve(id)
        return if (Files.isRegularFile(file)) Media(Files.readAllBytes(file), mimeType) else null
    }

    override fun toString() = "DirectoryMediaStore($directory)"

    private companion object {
        val EXTENSIONS = mapOf(Media.PNG to "png", Media.JPEG to "jpg", Media.GIF to "gif", Media.BMP to "bmp", Media.WAV to "wav")

        /** A UUID and an extension: nothing that could name a file outside the directory. */
        val ID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.[a-z0-9]{1,5}")
    }
}
