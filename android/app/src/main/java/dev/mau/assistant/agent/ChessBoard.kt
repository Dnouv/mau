package dev.mau.assistant.agent

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.abs

/**
 * Board *geometry* helpers for on-screen chess (Duolingo Chess). This does no chess thinking:
 * it finds the 8x8 board in a screenshot, renders a zoomed, square-labelled copy for the model to read,
 * and converts square names to tap coordinates. Moves are chosen entirely by the model.
 */
object ChessBoard {
    data class Geo(val left: Int, val top: Int, val size: Int) { val sq get() = size / 8 }

    private fun lum(c: Int) = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000

    /** Finds the board: the first row (scanning down) where the 8 squares' left edges alternate light/white. */
    fun detect(bmp: Bitmap): Geo? {
        val w = bmp.width
        val s = w / 8
        fun alternates(y: Int): Boolean {
            if (y < 0 || y >= bmp.height) return false
            val v = (0 until 8).map { c -> lum(bmp.getPixel(c * s + 6, y)) }
            return v.all { it > 150 } && (0 until 7).all { abs(v[it] - v[it + 1]) >= 5 } && (0 until 6).all { abs(v[it] - v[it + 2]) <= 4 }
        }
        var y = (bmp.height * 0.15).toInt()
        while (y < bmp.height * 0.85) {
            if (alternates(y + 4) && alternates(y + 7 * s + s / 2)) return Geo(0, y, w)
            y += 2
        }
        return null
    }

    /** Screen (col,row) of a square, from the player's perspective (their pieces at the bottom). */
    private fun cell(square: String, youPlay: String): Pair<Int, Int> {
        val f = square[0] - 'a'; val r = square[1] - '1'
        return if (youPlay == "black") (7 - f) to r else f to (7 - r)
    }

    fun center(g: Geo, square: String, youPlay: String): Pair<Int, Int> {
        val (col, row) = cell(square, youPlay)
        return (g.left + col * g.sq + g.sq / 2) to (g.top + row * g.sq + g.sq / 2)
    }

    /** Zoomed board crop with every square's name drawn in its corner. Returns base64 JPEG. */
    fun labelled(bmp: Bitmap, g: Geo, youPlay: String, out: Int = 800): String {
        val crop = Bitmap.createBitmap(bmp, g.left, g.top, g.size, g.size.coerceAtMost(bmp.height - g.top))
        val img = Bitmap.createScaledBitmap(crop, out, out, true).copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(img)
        val cell = out / 8f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 220, 40, 40); textSize = cell * 0.22f; isFakeBoldText = true }
        for (file in 'a'..'h') for (rank in '1'..'8') {
            val (col, row) = cell("$file$rank", youPlay)
            c.drawText("$file$rank", col * cell + cell * 0.05f, row * cell + cell * 0.24f, p)
        }
        val bytes = ByteArrayOutputStream().also { img.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    val SQUARE = Regex("^[a-h][1-8]$")
}
