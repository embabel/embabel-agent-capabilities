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

import com.embabel.agent.capabilities.Box
import com.embabel.agent.capabilities.DetectedObject
import com.embabel.agent.capabilities.Media
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class MarkedPhotoTest {

    @Test
    fun `a box is drawn by the photo's width across and its height down, on a portrait photo too`() {
        val white = BufferedImage(600, 800, BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().run { color = Color.WHITE; fillRect(0, 0, 600, 800); dispose() }
        }
        val photo = Media.png(ByteArrayOutputStream().also { ImageIO.write(white, "png", it) }.toByteArray())

        val marked = ImageIO.read(ByteArrayInputStream(MarkedPhoto.mark(photo, listOf(DetectedObject("jam", Box(0.5, 0.25, 0.75, 0.5)))).bytes))

        assertEquals(600 to 800, marked.width to marked.height)
        // The box's edges: left at 300 and right at 450 across, top at 200 and bottom at 400 down
        for ((x, y) in listOf(300 to 300, 450 to 300, 375 to 400)) assertNotEquals(Color.WHITE.rgb, marked.getRGB(x, y), "an edge at ($x, $y)")
        for ((x, y) in listOf(375 to 300, 290 to 300, 460 to 300, 375 to 410)) assertEquals(Color.WHITE.rgb, marked.getRGB(x, y), "no edge at ($x, $y)")
    }
}
