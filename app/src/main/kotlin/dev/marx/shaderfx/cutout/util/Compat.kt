package dev.marx.shaderfx.cutout.util

import android.graphics.Canvas
import android.graphics.Color
import kotlin.math.abs

// Stand-ins for the three androidx bits phdp used, so the module carries no androidx into SystemUI.

inline fun Canvas.withSave(block: Canvas.() -> Unit) {
    val c = save()
    try {
        block()
    } finally {
        restoreToCount(c)
    }
}

object ColorUtils {
    fun calculateLuminance(color: Int): Double = Color.luminance(color).toDouble()

    fun colorToHSL(color: Int, out: FloatArray) {
        val r = Color.red(color) / 255f
        val g = Color.green(color) / 255f
        val b = Color.blue(color) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val d = max - min
        val l = (max + min) / 2f
        var h: Float
        val s: Float
        if (max == min) {
            h = 0f; s = 0f
        } else {
            h = when (max) {
                r -> ((g - b) / d) % 6f
                g -> (b - r) / d + 2f
                else -> (r - g) / d + 4f
            }
            s = d / (1f - abs(2f * l - 1f))
        }
        h = (h * 60f) % 360f
        if (h < 0) h += 360f
        out[0] = h.coerceIn(0f, 360f); out[1] = s.coerceIn(0f, 1f); out[2] = l.coerceIn(0f, 1f)
    }

    fun HSLToColor(hsl: FloatArray): Int {
        val h = hsl[0]; val s = hsl[1]; val l = hsl[2]
        val c = (1f - abs(2 * l - 1f)) * s
        val m = l - 0.5f * c
        val x = c * (1f - abs((h / 60f % 2f) - 1f))
        val (r, g, b) = when ((h.toInt() / 60)) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun ch(v: Float) = Math.round((v + m) * 255f).coerceIn(0, 255)
        return Color.rgb(ch(r), ch(g), ch(b))
    }
}
