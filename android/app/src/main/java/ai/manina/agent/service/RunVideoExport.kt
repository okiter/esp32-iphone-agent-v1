// A run's low-fps video (RunVideo: video/<ms>.jpg, ~2 fps) as one playable .mp4 (Review › Export video): H.264 through
// MediaCodec and MediaMuxer, no extra dependencies. Frames keep their real times (variable frame rate), and the last
// frame holds for half a second.
package ai.manina.agent.service

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import java.io.File
import kotlin.math.roundToLong

object RunVideoExport {
    private const val MIME = "video/avc"
    private const val BITRATE = 1_500_000
    private const val FPS = 2
    private const val I_FRAME_SECONDS = 2
    private const val HOLD_US = 500_000L
    private const val STALL_MS = 15_000L

    /** Presentation times in µs from the first frame for [times] (seconds since 1970), plus a 500 ms hold on the last. */
    fun ptsMicros(times: List<Double>): LongArray {
        if (times.isEmpty()) return LongArray(0)
        val t0 = times.first()
        val out = LongArray(times.size + 1)
        var prev = 0L
        for (i in times.indices) {
            val p = if (i == 0) 0L else maxOf(((times[i] - t0) * 1_000_000).roundToLong(), prev + 1_000L)
            out[i] = p
            prev = p
        }
        out[times.size] = prev + HOLD_US
        return out
    }

    /** 4:2:0 encoders want even sides: an odd side rounds down by one. */
    fun even(n: Int) = n and 1.inv()

    /**
     * Writes [frames] (file and seconds since 1970) to [out] as an H.264 .mp4. Returns false when there are no frames;
     * throws when the phone has no H.264 encoder or a frame can't be read.
     */
    fun export(frames: List<Pair<File, Double>>, out: File): Boolean {
        if (frames.isEmpty()) return false
        val files = frames.map { it.first }
        val pts = ptsMicros(frames.map { it.second })
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(files.first().path, bounds)
        val w = even(bounds.outWidth)
        val h = even(bounds.outHeight)
        if (w <= 0 || h <= 0) throw IllegalStateException("bad video frame")

        val (name, color) = pickEncoder()
        out.parentFile?.mkdirs()
        out.delete()
        val format = MediaFormat.createVideoFormat(MIME, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, color)
            setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_SECONDS)
        }
        val codec = MediaCodec.createByCodecName(name)
        var muxer: MediaMuxer? = null
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            encode(codec, muxer, files, pts, w, h, color)
            codec.stop()
            muxer.stop()
            return true
        } catch (e: Exception) {
            runCatching { codec.stop() }
            runCatching { muxer?.stop() }
            out.delete()
            throw e
        } finally {
            runCatching { codec.release() }
            runCatching { muxer?.release() }
        }
    }

    /** The first H.264 encoder that takes a YUV 4:2:0 layout we can write, with that layout. */
    private fun pickEncoder(): Pair<String, Int> {
        val colors = listOf(
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
        )
        for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
            if (!info.isEncoder) continue
            val caps = runCatching { info.getCapabilitiesForType(MIME) }.getOrNull() ?: continue
            colors.firstOrNull { it in caps.colorFormats }?.let { return info.name to it }
        }
        throw IllegalStateException("no H.264 encoder")
    }

    private fun encode(codec: MediaCodec, muxer: MediaMuxer, files: List<File>, pts: LongArray, w: Int, h: Int, color: Int) {
        val total = files.size + 1 // the last input is a second copy of the last frame: half a second on screen
        val ySize = w * h
        val cSize = ySize / 4
        val y = ByteArray(ySize)
        val u = ByteArray(cSize)
        val v = ByteArray(cSize)
        val packed = ByteArray(ySize + 2 * cSize)
        val px = IntArray(ySize)
        val semi = color == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
        val flexible = color == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
        val info = MediaCodec.BufferInfo()
        var track = -1
        var started = false
        var fed = 0
        var last: Bitmap? = null
        var progress = SystemClock.elapsedRealtime()
        try {
            while (true) {
                if (fed < total) {
                    val inIx = codec.dequeueInputBuffer(10_000)
                    if (inIx >= 0) {
                        val bmp = if (fed < files.size) load(files[fed], w, h).also { b -> last?.recycle(); last = b }
                        else last ?: load(files.last(), w, h).also { last = it }
                        toYuv(bmp, px, y, u, v, w, h)
                        val flags = if (fed == total - 1) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                        if (flexible) {
                            val img = codec.getInputImage(inIx) ?: throw IllegalStateException("no input image")
                            putPlanes(img, y, u, v, w, h)
                            codec.queueInputBuffer(inIx, 0, 0, pts[fed], flags)
                        } else {
                            val buf = codec.getInputBuffer(inIx) ?: throw IllegalStateException("no input buffer")
                            buf.clear()
                            System.arraycopy(y, 0, packed, 0, ySize)
                            if (semi) {
                                var o = ySize
                                for (i in 0 until cSize) { packed[o++] = u[i]; packed[o++] = v[i] }
                            } else {
                                System.arraycopy(u, 0, packed, ySize, cSize)
                                System.arraycopy(v, 0, packed, ySize + cSize, cSize)
                            }
                            buf.put(packed, 0, packed.size)
                            codec.queueInputBuffer(inIx, 0, packed.size, pts[fed], flags)
                        }
                        fed++
                        progress = SystemClock.elapsedRealtime()
                    }
                }
                val outIx = codec.dequeueOutputBuffer(info, 10_000)
                if (outIx >= 0) {
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0) {
                        if (!started) { track = muxer.addTrack(codec.outputFormat); muxer.start(); started = true }
                        val outBuf = codec.getOutputBuffer(outIx) ?: throw IllegalStateException("no output buffer")
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        muxer.writeSampleData(track, outBuf, info)
                    }
                    codec.releaseOutputBuffer(outIx, false)
                    progress = SystemClock.elapsedRealtime()
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else if (outIx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!started) { track = muxer.addTrack(codec.outputFormat); muxer.start(); started = true }
                } else if (SystemClock.elapsedRealtime() - progress > STALL_MS) {
                    throw IllegalStateException("H.264 encoder stalled")
                }
            }
        } finally {
            last?.recycle()
        }
    }

    /** One video frame scaled to [w] x [h] as ARGB_8888. */
    private fun load(file: File, w: Int, h: Int): Bitmap {
        val src = BitmapFactory.decodeFile(file.path) ?: throw IllegalStateException("cannot read ${file.name}")
        if (src.width == w && src.height == h) return src
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        src.recycle()
        return out
    }

    /** ARGB pixels of [bmp] as Y, U and V planes, each chroma sample the average of its 2 x 2 block. */
    private fun toYuv(bmp: Bitmap, px: IntArray, y: ByteArray, u: ByteArray, v: ByteArray, w: Int, h: Int) {
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        for (row in 0 until h) {
            val base = row * w
            for (col in 0 until w) {
                val c = px[base + col]
                val r = (c shr 16) and 0xff
                val g = (c shr 8) and 0xff
                val b = c and 0xff
                y[base + col] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
            }
        }
        val cw = w / 2
        val ch = h / 2
        for (row in 0 until ch) {
            val r0 = row * 2 * w
            val r1 = r0 + w
            for (col in 0 until cw) {
                val x0 = col * 2
                val a = px[r0 + x0]; val b0 = px[r0 + x0 + 1]; val c0 = px[r1 + x0]; val d = px[r1 + x0 + 1]
                val r = (((a shr 16) and 0xff) + ((b0 shr 16) and 0xff) + ((c0 shr 16) and 0xff) + ((d shr 16) and 0xff)) shr 2
                val g = (((a shr 8) and 0xff) + ((b0 shr 8) and 0xff) + ((c0 shr 8) and 0xff) + ((d shr 8) and 0xff)) shr 2
                val b = ((a and 0xff) + (b0 and 0xff) + (c0 and 0xff) + (d and 0xff)) shr 2
                u[row * cw + col] = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte()
                v[row * cw + col] = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte()
            }
        }
    }

    /** A flexible YUV 4:2:0 input image, each plane filled respecting its row and pixel strides. */
    private fun putPlanes(img: Image, y: ByteArray, u: ByteArray, v: ByteArray, w: Int, h: Int) {
        val yp = img.planes[0]
        val yBuf = yp.buffer
        for (row in 0 until h) {
            if (yp.pixelStride == 1) {
                yBuf.position(row * yp.rowStride)
                yBuf.put(y, row * w, w)
            } else {
                for (col in 0 until w) yBuf.put(row * yp.rowStride + col * yp.pixelStride, y[row * w + col])
            }
        }
        putChroma(img.planes[1], u, w / 2, h / 2)
        putChroma(img.planes[2], v, w / 2, h / 2)
    }

    private fun putChroma(plane: Image.Plane, data: ByteArray, cw: Int, ch: Int) {
        val buf = plane.buffer
        if (plane.pixelStride == 1) {
            for (row in 0 until ch) {
                buf.position(row * plane.rowStride)
                buf.put(data, row * cw, cw)
            }
        } else {
            for (row in 0 until ch) for (col in 0 until cw) buf.put(row * plane.rowStride + col * plane.pixelStride, data[row * cw + col])
        }
    }
}
