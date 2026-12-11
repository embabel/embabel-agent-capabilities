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
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class OrientationTest {

    /** The picture as it should be shown: wider than tall, a colour in each quarter. */
    private val shown = BufferedImage(W, H, BufferedImage.TYPE_INT_RGB).apply {
        for (y in 0 until H) for (x in 0 until W) setRGB(x, y, quarter(x < W / 2, y < H / 2).rgb)
    }

    @ParameterizedTest(name = "orientation {0}, {1}")
    @CsvSource(
        "1, II", "2, II", "3, II", "4, II", "5, II", "6, II", "7, II", "8, II",
        "1, MM", "2, MM", "3, MM", "4, MM", "5, MM", "6, MM", "7, MM", "8, MM",
    )
    fun `a photo stored turned, with its EXIF orientation, comes out the way up it is shown`(orientation: Int, order: String) {
        val photo = Media(withExif(jpeg(stored(orientation)), orientation, order), Media.JPEG)

        assertEquals(orientation, Orientation.orientation(photo.bytes))
        val upright = ImageIO.read(ByteArrayInputStream(photo.upright().bytes))

        assertEquals(W to H, upright.width to upright.height)
        for ((left, top) in listOf(true to true, false to true, true to false, false to false)) {
            val x = if (left) W / 4 else 3 * W / 4
            val y = if (top) H / 4 else 3 * H / 4
            assertClose(quarter(left, top), Color(upright.getRGB(x, y)), "orientation $orientation at ($x, $y)")
        }
    }

    @Test
    fun `a turned photo comes back without its EXIF, so nothing turns it twice`() {
        val turned = Media(withExif(jpeg(stored(6)), 6, "II"), Media.JPEG).upright()

        assertEquals(1, Orientation.orientation(turned.bytes))
        assertEquals(Media.JPEG, turned.mimeType)
    }

    @Test
    fun `a picture already upright, with no EXIF, or not a JPEG is left as it is`() {
        val upright = Media(withExif(jpeg(shown), 1, "MM"), Media.JPEG)
        val plain = Media(jpeg(shown), Media.JPEG)
        val png = Media.png(ByteArrayOutputStream().also { ImageIO.write(shown, "png", it) }.toByteArray())

        for (picture in listOf(upright, plain, png)) assertSame(picture, picture.upright())
    }

    @Test
    fun `an EXIF segment cut short or not a JPEG at all reads as upright`() {
        val whole = withExif(jpeg(stored(6)), 6, "II")

        assertEquals(1, Orientation.orientation(whole.copyOf(30)))
        assertEquals(1, Orientation.orientation(byteArrayOf(1, 2, 3)))
        assertEquals(1, Orientation.orientation(ByteArray(0)))
        val unreadable = Media(withExif(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3), 6, "II"), Media.JPEG)
        assertEquals(6, Orientation.orientation(unreadable.bytes))
        assertSame(unreadable, unreadable.upright(), "a JPEG ImageIO can't read is left as it is")
    }

    @Test
    fun `an orientation outside 1 to 8 reads as upright and the photo is left as it is`() {
        for (value in listOf(0, 9, 0xFFFF)) {
            val photo = Media(withExif(jpeg(stored(6)), value, "II"), Media.JPEG)
            assertEquals(1, Orientation.orientation(photo.bytes), "orientation $value")
            assertSame(photo, photo.upright())
        }
    }

    @Test
    fun `the EXIF is found after the segments before it, such as JFIF and XMP`() {
        val plain = jpeg(stored(6))
        val jfif = 2 + 2 + ((plain[4].toInt() and 0xFF) shl 8 or (plain[5].toInt() and 0xFF)) // ImageIO writes APP0 first
        val xmpBody = "http://ns.adobe.com/xap/1.0/\u0000<x:xmpmeta/>".toByteArray(Charsets.ISO_8859_1)
        val xmp = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), ((xmpBody.size + 2) shr 8).toByte(), (xmpBody.size + 2).toByte()) + xmpBody
        val exif = withExif(plain, 6, "MM").let { it.copyOfRange(2, it.size - plain.size + 2) }
        val photo = plain.copyOfRange(0, jfif) + xmp + exif + plain.copyOfRange(jfif, plain.size)

        assertEquals(6, Orientation.orientation(photo))
        assertEquals(H to W, Media(photo, Media.JPEG).upright().let { ImageIO.read(ByteArrayInputStream(it.bytes)) }.let { it.height to it.width })
    }

    @Test
    fun `the orientation is found after other entries in the EXIF directory`() {
        val photo = withExif(jpeg(stored(6)), 6, "MM", before = 5)

        assertEquals(6, Orientation.orientation(photo))
        assertEquals(1, Orientation.orientation(withExif(jpeg(stored(6)), 6, "II", byteOrder = "XX")), "an unknown byte order")
    }

    /** The pixels as a camera stores them for [orientation], by where EXIF says its first row and column go. */
    private fun stored(orientation: Int): BufferedImage {
        val sideways = orientation >= 5
        val w = if (sideways) H else W
        val h = if (sideways) W else H
        return BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).apply {
            for (sy in 0 until h) for (sx in 0 until w) {
                val (x, y) = when (orientation) {
                    1 -> sx to sy
                    2 -> w - 1 - sx to sy // first column on the right
                    3 -> w - 1 - sx to h - 1 - sy // first row at the bottom, first column on the right
                    4 -> sx to h - 1 - sy // first row at the bottom
                    5 -> sy to sx // first row on the left, first column at the top
                    6 -> h - 1 - sy to sx // first row on the right, first column at the top
                    7 -> h - 1 - sy to w - 1 - sx // first row on the right, first column at the bottom
                    else -> sy to w - 1 - sx // 8: first row on the left, first column at the bottom
                }
                setRGB(sx, sy, shown.getRGB(x, y))
            }
        }
    }

    private companion object {
        const val W = 96
        const val H = 48

        fun quarter(left: Boolean, top: Boolean): Color = when {
            left && top -> Color.RED
            top -> Color.GREEN
            left -> Color.BLUE
            else -> Color.WHITE
        }

        fun jpeg(image: BufferedImage): ByteArray = ByteArrayOutputStream().also { ImageIO.write(image, "jpeg", it) }.toByteArray()

        /** [jpeg] with an EXIF segment holding only [orientation], in byte [order] `II` (little-endian) or `MM`. */
        fun withExif(jpeg: ByteArray, orientation: Int, order: String, before: Int = 0, byteOrder: String = order): ByteArray {
            val little = order == "II"
            fun u16(value: Int) = if (little) byteArrayOf(value.toByte(), (value shr 8).toByte()) else byteArrayOf((value shr 8).toByte(), value.toByte())
            fun u32(value: Int) = if (little) u16(value) + u16(value shr 16) else u16(value shr 16) + u16(value)
            val others = (0 until before).fold(ByteArray(0)) { all, _ -> all + u16(0x010F) + u16(2) + u32(1) + u32(0) }
            val tiff = byteOrder.toByteArray() + u16(42) + u32(8) +
                u16(before + 1) + others + u16(0x0112) + u16(3) + u32(1) + u16(orientation) + u16(0) +
                u32(0)
            val body = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + tiff
            val length = body.size + 2
            val segment = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()) + body
            return jpeg.copyOfRange(0, 2) + segment + jpeg.copyOfRange(2, jpeg.size)
        }

        fun assertClose(expected: Color, actual: Color, where: String) = assertTrue(
            abs(expected.red - actual.red) < 40 && abs(expected.green - actual.green) < 40 && abs(expected.blue - actual.blue) < 40,
            "$where: expected $expected, was $actual",
        )
    }
}
