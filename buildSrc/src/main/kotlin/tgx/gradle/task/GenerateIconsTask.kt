/*
 * This file is a part of Telegram X
 * Copyright © 2014 (tgx-android@pm.me)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package tgx.gradle.task

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Draws every UI icon from code and writes it as PNG for all screen densities
 * (mdpi … xxxhdpi), so phones and tablets get a properly sized bitmap instead
 * of a vector drawable. There is a single definition per icon — here.
 */
abstract class GenerateIconsTask : DefaultTask() {
  @get:OutputDirectory
  abstract val outputDir: DirectoryProperty

  @TaskAction
  fun generate () {
    System.setProperty("java.awt.headless", "true")
    val out = outputDir.get().asFile
    // dp size is 24; densities follow the Android buckets (24dp = 24 … 96 px)
    val buckets = linkedMapOf(
      "mdpi" to 24,
      "hdpi" to 36,
      "xhdpi" to 48,
      "xxhdpi" to 72,
      "xxxhdpi" to 96
    )
    for ((bucket, size) in buckets) {
      val dir = File(out, "drawable-$bucket")
      dir.mkdirs()
      for ((name, painter) in ICONS) {
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.color = Color.WHITE
        painter.paint(g, size.toFloat() / 24f)
        g.dispose()
        ImageIO.write(image, "png", File(dir, "$name.png"))
      }
    }
  }

  private fun interface IconPainter {
    fun paint (g: Graphics2D, k: Float)
  }

  companion object {
    private fun stroke (width: Float) = BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)

    private val ICONS: Map<String, IconPainter> = linkedMapOf(
      // magnifier
      "ic_search" to IconPainter { g, k ->
        g.stroke = stroke(2f * k)
        g.draw(Ellipse2D.Float(3.5f * k, 3.5f * k, 11f * k, 11f * k))
        g.draw(Line2D.Float(14.2f * k, 14.2f * k, 20.5f * k, 20.5f * k))
      },
      // three dots
      "ic_more" to IconPainter { g, k ->
        for (y in floatArrayOf(5.6f, 12f, 18.4f)) {
          g.fill(Ellipse2D.Float((12f - 1.9f) * k, (y - 1.9f) * k, 3.8f * k, 3.8f * k))
        }
      },
      // plus
      "ic_add" to IconPainter { g, k ->
        g.fill(RoundRectangle2D.Float(10.6f * k, 4f * k, 2.8f * k, 16f * k, 1.2f * k, 1.2f * k))
        g.fill(RoundRectangle2D.Float(4f * k, 10.6f * k, 16f * k, 2.8f * k, 1.2f * k, 1.2f * k))
      },
      // chat bubble
      "ic_chats" to IconPainter { g, k ->
        val bubble = RoundRectangle2D.Float(2.5f * k, 3.5f * k, 19f * k, 14.5f * k, 4f * k, 4f * k)
        g.fill(bubble)
        val tail = Path2D.Float()
        tail.moveTo(7f * k, 17f * k)
        tail.lineTo(7f * k, 22f * k)
        tail.lineTo(12.5f * k, 17.5f * k)
        tail.closePath()
        g.fill(tail)
      },
      // person
      "ic_contacts" to IconPainter { g, k ->
        g.fill(Ellipse2D.Float(8f * k, 3f * k, 8f * k, 8f * k))
        val body = Path2D.Float()
        body.moveTo(3.5f * k, 21f * k)
        body.curveTo(3.5f * k, 15.6f * k, 20.5f * k, 15.6f * k, 20.5f * k, 21f * k)
        body.closePath()
        g.fill(body)
      },
      // sliders
      "ic_settings" to IconPainter { g, k ->
        g.stroke = stroke(2f * k)
        var y = 6f
        while (y <= 18f) {
          g.draw(Line2D.Float(3f * k, y * k, 21f * k, y * k))
          y += 6f
        }
        g.fill(Ellipse2D.Float(12.4f * k, 3.4f * k, 5.2f * k, 5.2f * k))
        g.fill(Ellipse2D.Float(6.4f * k, 9.4f * k, 5.2f * k, 5.2f * k))
        g.fill(Ellipse2D.Float(12.4f * k, 15.4f * k, 5.2f * k, 5.2f * k))
      },
      // avatar in circle
      "ic_profile" to IconPainter { g, k ->
        g.stroke = stroke(1.9f * k)
        g.draw(Ellipse2D.Float(2.6f * k, 2.6f * k, 18.8f * k, 18.8f * k))
        g.fill(Ellipse2D.Float(9.2f * k, 7f * k, 5.6f * k, 5.6f * k))
        val body = Path2D.Float()
        body.moveTo(7.2f * k, 18.2f * k)
        body.curveTo(7.6f * k, 14.2f * k, 16.4f * k, 14.2f * k, 16.8f * k, 18.2f * k)
        body.closePath()
        g.fill(body)
      },
      // camera
      "ic_camera" to IconPainter { g, k ->
        g.fill(RoundRectangle2D.Float(2f * k, 5.5f * k, 20f * k, 14f * k, 3f * k, 3f * k))
        g.fill(RoundRectangle2D.Float(8.5f * k, 3f * k, 7f * k, 3.5f * k, 1.4f * k, 1.4f * k))
        g.color = Color(0, 0, 0, 0)
        g.composite = java.awt.AlphaComposite.Clear
        g.fill(Ellipse2D.Float(8.4f * k, 9.4f * k, 7.2f * k, 7.2f * k))
        g.composite = java.awt.AlphaComposite.SrcOver
        g.color = Color.WHITE
        g.stroke = stroke(1.8f * k)
        g.draw(Ellipse2D.Float(8.4f * k, 9.4f * k, 7.2f * k, 7.2f * k))
      },
      // paperclip
      "ic_attach" to IconPainter { g, k ->
        g.stroke = stroke(1.9f * k)
        val clip = Path2D.Float()
        clip.moveTo(16.5f * k, 8f * k)
        clip.lineTo(9.6f * k, 15f * k)
        clip.curveTo(7.4f * k, 17.2f * k, 9.4f * k, 19.4f * k, 11.6f * k, 17.6f * k)
        clip.lineTo(18.4f * k, 10.6f * k)
        clip.curveTo(20.4f * k, 8.6f * k, 17.6f * k, 6.2f * k, 15.8f * k, 8f * k)
        clip.lineTo(9f * k, 14.8f * k)
        g.draw(clip)
      },
      // send arrow
      "ic_send" to IconPainter { g, k ->
        val arrow = Path2D.Float()
        arrow.moveTo(2.5f * k, 20f * k)
        arrow.lineTo(21.5f * k, 12f * k)
        arrow.lineTo(2.5f * k, 4f * k)
        arrow.lineTo(2.5f * k, 10f * k)
        arrow.lineTo(13f * k, 12f * k)
        arrow.lineTo(2.5f * k, 14f * k)
        arrow.closePath()
        g.fill(arrow)
      },
      // back chevron
      "ic_back" to IconPainter { g, k ->
        g.stroke = stroke(2.4f * k)
        val chevron = Path2D.Float()
        chevron.moveTo(15f * k, 4.5f * k)
        chevron.lineTo(7.5f * k, 12f * k)
        chevron.lineTo(15f * k, 19.5f * k)
        g.draw(chevron)
      }
    )
  }
}
