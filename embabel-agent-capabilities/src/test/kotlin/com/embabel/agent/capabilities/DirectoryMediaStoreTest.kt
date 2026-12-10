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

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DirectoryMediaStoreTest {

    @TempDir
    lateinit var directory: Path

    @Test
    fun `saves media and loads it back by id`() {
        val store = DirectoryMediaStore(directory.resolve("media"))
        val png = Media.png(byteArrayOf(1, 2, 3))

        val ref = store.save(png)

        assertTrue(ref.id.endsWith(".png"))
        assertEquals(Media.PNG, ref.mimeType)
        assertEquals(3, ref.sizeBytes)
        assertEquals(png, store.load(ref.id))
        assertTrue(Files.isRegularFile(Path.of(ref.location!!)))
    }

    @Test
    fun `keeps pictures as JPEG, GIF and BMP as well as PNG`() {
        val store = DirectoryMediaStore(directory.resolve("media"))

        listOf(Media.JPEG to ".jpg", Media.GIF to ".gif", Media.BMP to ".bmp").forEach { (type, extension) ->
            val media = Media(byteArrayOf(4, 2), type)
            val ref = store.save(media)
            assertTrue(ref.id.endsWith(extension), ref.id)
            assertEquals(media, store.load(ref.id))
        }
    }

    @Test
    fun `loads nothing for an id it didn't make`() {
        val outside = directory.resolve("secret.wav")
        Files.write(outside, byteArrayOf(9))
        val store = DirectoryMediaStore(directory.resolve("media"))

        assertNull(store.load("../secret.wav"))
        assertNull(store.load(outside.toString()))
        assertNull(store.load("00000000-0000-0000-0000-000000000000.wav"))
        Files.createDirectories(directory.resolve("media"))
        Files.write(directory.resolve("media/00000000-0000-0000-0000-000000000000.mp4"), byteArrayOf(9))
        assertNull(store.load("00000000-0000-0000-0000-000000000000.mp4"), "a file of a type it doesn't keep")
    }

    @Test
    fun `refuses a type it has no extension for`() {
        assertThrows<IllegalArgumentException> { DirectoryMediaStore(directory).save(Media(byteArrayOf(1), "video/mp4")) }
    }

    @Test
    fun `media is a copy of the bytes it was given`() {
        val bytes = byteArrayOf(1, 2)
        val media = Media.wav(bytes)
        bytes[0] = 7
        media.bytes[1] = 7

        assertEquals(listOf<Byte>(1, 2), media.bytes.toList())
    }
}
