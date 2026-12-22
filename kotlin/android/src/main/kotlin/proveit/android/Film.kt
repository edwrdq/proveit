package proveit.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import proveit.Defaults
import proveit.ui.Video

/**
 * Turns a session's frames into its video and its still, and deletes the frames
 * only once the video is known to be good. The counterpart of Maker.swift.
 */
object Film {
    fun make(folder: File): Video {
        val dir = folder.resolve("frames"); val video = folder.resolve("video.mp4"); val draft = folder.resolve("draft.mp4")
        val frames = dir.listFiles { f -> f.extension == "jpg" }.orEmpty().sortedBy { it.name }.filter { bounds(it) != null } // one cut short by a crash is left out
        if (frames.isEmpty()) {
            dir.deleteRecursively()
            return if (video.exists()) Video.Ready(seconds(video)) else Video.None
        }
        return try {
            folder.resolve("still.jpg").outputStream().use { slices(frames, 11, 1080, 1440).compress(Bitmap.CompressFormat.JPEG, 90, it) }
            val n = write(frames, draft)
            check(count(draft) == n) { "the video has frames missing" }
            Files.move(draft.toPath(), video.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
            dir.deleteRecursively()
            Video.Ready(seconds(video))
        } catch (e: Exception) {
            System.err.println("video: $e")
            draft.delete()
            Video.Failed // the frames stay, and the next launch tries again
        }
    }

    /** The same as on the iPhone: 540 x 960, about 1.5 Mbit/s, 30 frames a second. A camera with another shape loses its edges. Gives back how many frames there are. */
    private fun write(frames: List<File>, to: File): Int {
        val size = Encoder.fit(540, 960)
        val canvas = Bitmap.createBitmap(size.first, size.second, Bitmap.Config.ARGB_8888); val c = Canvas(canvas)
        val yuv = Yuv(size.first, size.second); var n = 0
        Encoder(to, size.first, size.second, 1_500_000).use { out ->
            for (f in frames) {
                val image = read(f, 960) ?: continue // whole until its last lines
                c.drawColor(Color.BLACK)
                c.drawBitmap(image, null, filling(size.first, size.second, image), smooth)
                image.recycle()
                yuv.set(canvas)
                out.add(yuv, n++ * 1_000_000L / Defaults.FRAMES_PER_SECOND)
            }
            out.finish(n * 1_000_000L / Defaults.FRAMES_PER_SECOND)
        }
        check(n > 0)
        return n
    }

    /** Reads the video from start to end: every frame must decode. */
    fun count(video: File): Int { var n = 0; decode(video) { _, _ -> n++ }; return n }

    fun seconds(video: File): Int = MediaMetadataRetriever().run {
        try { setDataSource(video.path); max(1, ((extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 1000L) / 1000.0).roundToInt()) } catch (_: Exception) { 1 } finally { release() }
    }

    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private fun bounds(f: File): Pair<Int, Int>? = BitmapFactory.Options().run { inJustDecodeBounds = true; BitmapFactory.decodeFile(f.path, this); if (outWidth > 0) outWidth to outHeight else null }

    /** [least]: it may be read smaller to save memory, but not with a longer side below this. */
    fun read(f: File, least: Int): Bitmap? {
        val (w, h) = bounds(f) ?: return null
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit(max(1, max(w, h) / least)) })
    }

    /** Where a picture goes to fill a space of this size without being stretched. */
    fun filling(w: Int, h: Int, image: Bitmap): RectF {
        val s = max(w.toFloat() / image.width, h.toFloat() / image.height)
        val left = (w - image.width * s) / 2; val top = (h - image.height * s) / 2
        return RectF(left, top, left + image.width * s, top + image.height * s)
    }

    /** Vertical slices from across the session, earliest on the left. Slice n comes from place n in its frame, so they show one scene. */
    fun slices(frames: List<File>, count: Int, w: Int, h: Int): Bitmap {
        val n = min(count, frames.size); val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(out)
        for (i in 0 until n) {
            val image = read(frames[(2 * i + 1) * frames.size / (2 * n)], 1280) ?: continue // from the middle of each nth
            c.save()
            c.clipRect(w * i / n, 0, w * (i + 1) / n, h)
            c.drawBitmap(image, null, filling(w, h, image), smooth)
            c.restore()
            image.recycle()
        }
        return out
    }

    /** Hands over every picture of a video with its time in microseconds. */
    fun decode(video: File, each: (Image, Long) -> Unit) {
        val source = MediaExtractor()
        try {
            source.setDataSource(video.path)
            val track = (0 until source.trackCount).first { source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
            source.selectTrack(track)
            val format = source.getTrackFormat(track).apply { setInteger(MediaFormat.KEY_COLOR_FORMAT, COLOR_FormatYUV420Flexible) }
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo(); var fed = false; var idle = 0
                while (true) {
                    if (!fed) {
                        val i = codec.dequeueInputBuffer(0)
                        if (i >= 0) {
                            val n = source.readSampleData(codec.getInputBuffer(i)!!, 0)
                            if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                            else { codec.queueInputBuffer(i, 0, n, source.sampleTime, 0); source.advance() }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 10_000)
                    if (o < 0) { check(++idle < 1000) { "the decoder is stuck" }; continue }
                    idle = 0
                    if (info.size > 0) codec.getOutputImage(o)?.use { each(it, info.presentationTimeUs) }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            } finally { runCatching { codec.stop() }; codec.release() }
        } finally { source.release() }
    }
}

/** Writes an H.264 video, one picture after the other. */
class Encoder(file: File, private val w: Int, private val h: Int, bitRate: Int) : AutoCloseable {
    private val codec = MediaCodec.createEncoderByType(MIME)
    private val mp4 = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var ended = false

    init {
        try {
            codec.configure(format(w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_FRAME_RATE, Defaults.FRAMES_PER_SECOND)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        } catch (e: Exception) { close(); throw e }
    }

    fun add(picture: Yuv, at: Long) = input { i ->
        val image = codec.getInputImage(i)!!
        picture.write(image)
        codec.queueInputBuffer(i, 0, image.planes[0].rowStride * h * 3 / 2, at, 0)
    }

    fun finish(end: Long) {
        input { codec.queueInputBuffer(it, 0, 0, end, MediaCodec.BUFFER_FLAG_END_OF_STREAM) }
        // Ten seconds of waiting is enough: a phone's encoder can get stuck, and the frames are still there.
        repeat(1000) { if (!ended) drain(10_000) }
        check(ended) { "the encoder does not finish" }
        mp4.stop()
    }

    private fun input(use: (Int) -> Unit) {
        repeat(1000) {
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) { use(i); drain(0); return }
            drain(0) // it may wait for us to take something out
        }
        error("the encoder is stuck")
    }

    /** Moves what is done into the file. The end of the video may come in any call, also the one right after the last frame went in. */
    private fun drain(wait: Long) {
        while (true) {
            val o = codec.dequeueOutputBuffer(info, wait)
            when {
                o == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = mp4.addTrack(codec.outputFormat); mp4.start() }
                o >= 0 -> {
                    // The codec's own setup is already in the format.
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) mp4.writeSampleData(track, codec.getOutputBuffer(o)!!, info)
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { ended = true; return }
                }
            }
        }
    }

    override fun close() { runCatching { codec.stop() }; codec.release(); runCatching { mp4.release() } }

    companion object {
        private const val MIME = "video/avc"
        private fun format(w: Int, h: Int) = MediaFormat.createVideoFormat(MIME, w, h)

        /** The nearest size this phone can encode. H.264 wants even sizes, and some phones want multiples of 16. */
        fun fit(w: Int, h: Int): Pair<Int, Int> {
            val even = w / 2 * 2 to h / 2 * 2
            val codec = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { it.isEncoder && MIME in it.supportedTypes } ?: return even
            val can = codec.getCapabilitiesForType(MIME).videoCapabilities ?: return even
            if (can.isSizeSupported(even.first, even.second)) return even
            return max(16, w / 16 * 16) to max(16, h / 16 * 16)
        }
    }
}

/** A picture as video has it: brightness for every point, and colour for every 2 x 2 points. BT.709, like the iPhone's. */
class Yuv(val w: Int, val h: Int) {
    val y = ByteArray(w * h); val u = ByteArray(w / 2 * (h / 2)); val v = ByteArray(w / 2 * (h / 2))
    private val rgb = IntArray(w * h)

    fun set(from: Bitmap) {
        from.getPixels(rgb, 0, w, 0, 0, w, h)
        for (i in rgb.indices) {
            val p = rgb[i]; val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
            y[i] = (16 + (11966 * r + 40254 * g + 4064 * b + 32768 shr 16)).toByte()
        }
        for (row in 0 until h / 2) for (col in 0 until w / 2) {
            val i = row * 2 * w + col * 2; val a = rgb[i]; val b = rgb[i + 1]; val c = rgb[i + w]; val d = rgb[i + w + 1]
            val r = (a shr 16 and 255) + (b shr 16 and 255) + (c shr 16 and 255) + (d shr 16 and 255)
            val g = (a shr 8 and 255) + (b shr 8 and 255) + (c shr 8 and 255) + (d shr 8 and 255)
            val e = (a and 255) + (b and 255) + (c and 255) + (d and 255)
            val o = row * (w / 2) + col
            u[o] = (128 + (-6596 * r - 22188 * g + 28784 * e shr 18)).toByte()
            v[o] = (128 + (28784 * r - 26144 * g - 2640 * e shr 18)).toByte()
        }
    }

    fun write(to: Image) {
        for ((plane, data) in to.planes.zip(listOf(y, u, v))) {
            val wide = if (data === y) w else w / 2; val out = plane.buffer
            for (row in 0 until data.size / wide) {
                val at = row * plane.rowStride
                if (plane.pixelStride == 1) { out.position(at); out.put(data, row * wide, wide) }
                else for (col in 0 until wide) out.put(at + col * plane.pixelStride, data[row * wide + col])
            }
        }
    }

    /** Takes over a decoded picture of the same size. */
    fun read(from: Image) {
        val crop = from.cropRect
        for ((plane, data) in from.planes.zip(listOf(y, u, v))) {
            val part = if (data === y) 1 else 2; val wide = w / part; val src = plane.buffer
            for (row in 0 until h / part) {
                val at = (row + crop.top / part) * plane.rowStride + crop.left / part * plane.pixelStride
                if (plane.pixelStride == 1) { src.position(at); src.get(data, row * wide, wide) }
                else for (col in 0 until wide) data[row * wide + col] = src.get(at + col * plane.pixelStride)
            }
        }
    }
}

/** Puts a small picture into the top of a large one, filling its height [high] and the full width. Works out once where every point comes from. */
class Fill(private val from: Yuv, private val to: Yuv, high: Int) {
    private class Axis(n: Int, src: Int, scale: Double, offset: Double) {
        val at = IntArray(n); val part = IntArray(n) // which point, and how much of the next one, of 256
        init { for (i in 0 until n) { val x = ((i + 0.5 - offset) / scale - 0.5).coerceIn(0.0, src - 1.001); at[i] = x.toInt(); part[i] = ((x - x.toInt()) * 256).toInt() } }
    }
    private val scale = max(to.w.toDouble() / from.w, high.toDouble() / from.h)
    private val left = (to.w - from.w * scale) / 2; private val top = (high - from.h * scale) / 2
    private val yx = Axis(to.w, from.w, scale, left); private val yy = Axis(high, from.h, scale, top)
    private val cx = Axis(to.w / 2, from.w / 2, scale, left / 2); private val cy = Axis(high / 2, from.h / 2, scale, top / 2)

    fun run() { plane(from.y, from.w, to.y, to.w, yx, yy); plane(from.u, from.w / 2, to.u, to.w / 2, cx, cy); plane(from.v, from.w / 2, to.v, to.w / 2, cx, cy) }

    private fun plane(src: ByteArray, sw: Int, dst: ByteArray, dw: Int, xs: Axis, ys: Axis) {
        for (row in ys.at.indices) {
            val a = ys.at[row] * sw; val b = a + sw; val fy = ys.part[row]; val out = row * dw
            for (col in xs.at.indices) {
                val x = xs.at[col]; val fx = xs.part[col]
                val p = (src[a + x].toInt() and 255) * (256 - fx) + (src[a + x + 1].toInt() and 255) * fx
                val q = (src[b + x].toInt() and 255) * (256 - fx) + (src[b + x + 1].toInt() and 255) * fx
                dst[out + col] = (p * (256 - fy) + q * fy shr 16).toByte()
            }
        }
    }
}
