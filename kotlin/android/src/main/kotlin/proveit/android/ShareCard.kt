package proveit.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.toArgb
import java.io.File
import kotlin.math.max
import kotlin.math.min
import proveit.Defaults
import proveit.ui.Palette
import proveit.ui.shortWordmark

/**
 * The picture people post: footage on top, and below it the clock from the
 * recording screen on paper, with the red dot as its colon. The numbers are
 * those of ShareCard.swift. Always on paper, also in the dark.
 */
class ShareCard(private val length: Double, private val tag: String?, private val shape: Shape) {
    enum class Shape(val h: Int, val footage: Int, val digits: Float, val baseline: Float, val words: Float, val wordsBaseline: Float, val sign: Float) {
        TALL(1920, 1260, 655f, 1770f, 110f, 1876f, 100f), SQUARE(1080, 560, 520f, 962f, 88f, 1048f, 84f)
    }
    private val w = 1080
    private fun type(size: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = App.bigType; textSize = size; letterSpacing = -0.02f; color = Palette.night.toArgb() }

    /** The card without footage, or with a still in its place. */
    fun image(footage: Bitmap?): Bitmap {
        val out = Bitmap.createBitmap(w, shape.h, Bitmap.Config.ARGB_8888); val c = Canvas(out)
        c.drawColor(Palette.chalk.toArgb())
        c.save()
        c.clipRect(0, 0, w, shape.footage)
        c.drawColor(Palette.night.toArgb())
        if (footage != null) c.drawBitmap(footage, null, Film.filling(w, shape.footage, footage), Paint(Paint.FILTER_BITMAP_FLAG))
        c.restore()
        clock(c); words(c)
        return out
    }

    private fun clock(c: Canvas) {
        val left = 56f; val room = w - 2 * left; val minutes = length.toInt() / 60
        // Under a minute the clock would read 0:00, so it shows seconds instead.
        val a = if (minutes == 0) "0" else "${minutes / 60}"
        val b = "%02d".format(if (minutes == 0) length.toInt() else minutes % 60)
        fun width(s: Float) = type(s).run { measureText(a) + 0.27f * s + measureText(b) }
        val s = shape.digits * min(1f, room / width(shape.digits)); val p = type(s); val first = p.measureText(a)
        c.drawText(a, left, shape.baseline, p)
        c.drawText(b, left + first + 0.27f * s, shape.baseline, p)
        c.drawCircle(left + first + 0.135f * s - 0.01f * s, shape.baseline - 0.3275f * s, 0.115f * s, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.red.toArgb() })
    }

    private fun words(c: Canvas) {
        // The wordmark's drawing is 384 high and starts at 40, 36.
        val scale = shape.sign / 384; val wide = SIGN_WIDTH * scale; val left = w - 64 - wide
        c.save()
        c.translate(left - 40 * scale, shape.wordsBaseline + 22 - shape.sign - 36 * scale)
        c.scale(scale, scale)
        val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.night.toArgb(); style = Paint.Style.STROKE; strokeWidth = 17f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        for (stroke in shortWordmark) c.drawPath(stroke.asAndroidPath(), pen)
        c.restore()

        if (tag == null) return
        var text = "of $tag"; val room = left - 100
        val p = type(shape.words)
        p.textSize = max(shape.words * 0.6f, min(shape.words, shape.words * room / p.measureText(text)))
        while (text.length > 4 && p.measureText(text) > room) text = text.removeSuffix("…").dropLast(1) + "…"
        c.drawText(text, 60f, shape.wordsBaseline, p)
    }

    /** Written with a readable name, because other apps show it. */
    fun picture(still: File, folder: File): File = folder.resolve("proveit.jpg").also { f -> f.outputStream().use { image(Film.read(still, 1440)).compress(Bitmap.CompressFormat.JPEG, 92, it) } }

    /** The same card with the timelapse playing in it. */
    fun video(timelapse: File, folder: File): File {
        val size = Encoder.fit(w, shape.h)
        val card = Yuv(size.first, size.second).apply { set(image(null).let { if (it.width == w && it.height == size.second) it else Bitmap.createScaledBitmap(it, size.first, size.second, true) }) }
        val file = folder.resolve("proveit.mp4"); var small: Yuv? = null; var fill: Fill? = null; var n = 0
        Encoder(file, size.first, size.second, 8_000_000).use { out ->
            Film.decode(timelapse) { image, at ->
                val s = small ?: Yuv(image.cropRect.width() / 2 * 2, image.cropRect.height() / 2 * 2).also { small = it; fill = Fill(it, card, shape.footage * size.second / shape.h / 2 * 2) }
                s.read(image)
                fill!!.run()
                out.add(card, at); n++
            }
            check(n > 0)
            out.finish(n * 1_000_000L / Defaults.FRAMES_PER_SECOND)
        }
        return file
    }

    private companion object { const val SIGN_WIDTH = 750f }
}
