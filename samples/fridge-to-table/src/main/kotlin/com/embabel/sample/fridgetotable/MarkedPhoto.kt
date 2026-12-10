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
package com.embabel.sample.fridgetotable

import com.embabel.agent.capabilities.DetectedObject
import com.embabel.agent.capabilities.Media
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.roundToInt

/** Draws a labelled box round each object found in a photo. */
object MarkedPhoto {

    private val BOX = Color(255, 196, 0)
    private val INK = Color(32, 32, 32)

    /** The photo as a PNG, with each object's box and label drawn on it. */
    fun mark(photo: Media, found: List<DetectedObject>): Media {
        val source = ImageIO.read(ByteArrayInputStream(photo.bytes)) ?: throw IllegalArgumentException("Can't read the photo as ${photo.mimeType}")
        val image = BufferedImage(source.width, source.height, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        try {
            g.drawImage(source, 0, 0, null)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            val line = max(2f, image.width / 300f)
            g.stroke = BasicStroke(line)
            g.font = Font(Font.SANS_SERIF, Font.BOLD, max(12, image.width / 45))
            for (each in found) {
                val x = (each.box.left * image.width).roundToInt()
                val y = (each.box.top * image.height).roundToInt()
                val w = ((each.box.right - each.box.left) * image.width).roundToInt()
                val h = ((each.box.bottom - each.box.top) * image.height).roundToInt()
                g.color = BOX
                g.drawRect(x, y, w, h)

                val text = g.fontMetrics
                val labelWidth = text.stringWidth(each.label) + 8
                val labelTop = if (y - text.height >= 0) y - text.height else y
                g.fillRect(x, labelTop, labelWidth, text.height)
                g.color = INK
                g.drawString(each.label, x + 4, labelTop + text.ascent)
            }
        } finally {
            g.dispose()
        }
        val out = ByteArrayOutputStream()
        ImageIO.write(image, "png", out)
        return Media.png(out.toByteArray())
    }
}
