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

import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/**
 * A JPEG's EXIF orientation: how its stored pixels turn to be shown the right way up.
 *
 * A phone camera usually stores a photo as the sensor saw it, often on its side, with an EXIF tag saying how to turn
 * it. Browsers and phones turn it when they show it; Java's ImageIO, and the models that read a picture's pixels, don't.
 * So a box found in the stored pixels lands in the wrong place on the picture as it is shown, unless the pixels are
 * turned first.
 */
internal object Orientation {

    /** The EXIF tag that holds the orientation. */
    private const val TAG = 0x0112

    private const val QUALITY = 0.92f

    /** The picture with its pixels the way up it is shown, and no EXIF; [picture] itself when it is already so. */
    fun upright(picture: Media): Media {
        if (picture.mimeType != Media.JPEG) return picture
        val bytes = picture.bytes
        val orientation = orientation(bytes)
        if (orientation !in 2..8) return picture
        val stored = runCatching { ImageIO.read(ByteArrayInputStream(bytes)) }.getOrNull() ?: return picture
        return Media(jpeg(turned(stored, orientation)), Media.JPEG)
    }

    /**
     * The orientation from 1 to 8 in a JPEG's EXIF (APP1) segment, or 1 when it has none or can't be read: 1 is as
     * stored, 3 turned half round, 6 a quarter turn clockwise, 8 a quarter turn anticlockwise, and 2, 4, 5 and 7 those
     * mirrored.
     */
    fun orientation(jpeg: ByteArray): Int = try {
        exifOrientation(jpeg) ?: 1
    } catch (_: IndexOutOfBoundsException) {
        1
    }

    private fun exifOrientation(jpeg: ByteArray): Int? {
        if (u8(jpeg, 0) != 0xFF || u8(jpeg, 1) != 0xD8) return null
        var at = 2
        while (at + 4 <= jpeg.size && u8(jpeg, at) == 0xFF) {
            val marker = u8(jpeg, at + 1)
            if (marker == 0xDA || marker == 0xD9) return null // the image data, or its end: no EXIF before it
            val length = (u8(jpeg, at + 2) shl 8) or u8(jpeg, at + 3)
            val data = at + 4
            if (marker == 0xE1 && String(jpeg, data, 6, Charsets.ISO_8859_1) == "Exif\u0000\u0000") return tiffOrientation(jpeg, data + 6)
            at += 2 + length
        }
        return null
    }

    /** The orientation in the TIFF structure at [tiff]: its first directory's entry for [TAG]. */
    private fun tiffOrientation(jpeg: ByteArray, tiff: Int): Int? {
        val little = when (String(jpeg, tiff, 2, Charsets.ISO_8859_1)) {
            "II" -> true
            "MM" -> false
            else -> return null
        }
        fun u16(at: Int) = if (little) u8(jpeg, at) or (u8(jpeg, at + 1) shl 8) else (u8(jpeg, at) shl 8) or u8(jpeg, at + 1)
        fun u32(at: Int) = if (little) u16(at).toLong() or (u16(at + 2).toLong() shl 16) else (u16(at).toLong() shl 16) or u16(at + 2).toLong()
        val directory = tiff + u32(tiff + 4).toInt()
        val entries = u16(directory)
        for (i in 0 until entries) {
            val entry = directory + 2 + i * 12
            if (u16(entry) == TAG) return u16(entry + 8).takeIf { it in 1..8 }
        }
        return null
    }

    private fun u8(bytes: ByteArray, at: Int) = bytes[at].toInt() and 0xFF

    /** The stored pixels, turned and mirrored as [orientation] says. */
    private fun turned(stored: BufferedImage, orientation: Int): BufferedImage {
        val w = stored.width
        val h = stored.height
        val sideways = orientation >= 5
        val shown = BufferedImage(if (sideways) h else w, if (sideways) w else h, BufferedImage.TYPE_INT_RGB)
        val pixels = stored.getRGB(0, 0, w, h, null, 0, w)
        // Written straight into the new picture's pixels: a 12 MP photo's ints are 48 MB, so no second copy
        val out = (shown.raster.dataBuffer as DataBufferInt).data
        for (y in 0 until shown.height) for (x in 0 until shown.width) {
            // The stored pixel shown at (x, y)
            out[y * shown.width + x] = pixels[when (orientation) {
                2 -> y * w + (w - 1 - x)
                3 -> (h - 1 - y) * w + (w - 1 - x)
                4 -> (h - 1 - y) * w + x
                5 -> x * w + y
                6 -> (h - 1 - x) * w + y
                7 -> (h - 1 - x) * w + (w - 1 - y)
                else -> x * w + (w - 1 - y) // 8
            }]
        }
        return shown
    }

    private fun jpeg(image: BufferedImage): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val out = ByteArrayOutputStream()
        try {
            ImageIO.createImageOutputStream(out).use { stream ->
                writer.output = stream
                val settings = writer.defaultWriteParam.apply {
                    compressionMode = ImageWriteParam.MODE_EXPLICIT
                    compressionQuality = QUALITY
                }
                writer.write(null, IIOImage(image, null, null), settings)
            }
        } finally {
            writer.dispose()
        }
        return out.toByteArray()
    }
}
