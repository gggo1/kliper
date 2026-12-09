package app.kliper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteBuffer

// Манга-видео рисуем сами: каждый кадр собирается на Canvas и сразу идёт в видеокодер.
// Так мы точно знаем время каждого кадра, и субтитры всегда совпадают с голосом.
class Slide(val bmp: Bitmap, val bg: Bitmap)

// Субтитры чуть позже голоса: кодек звука сам добавляет задержку, а глаз терпимее к позднему тексту, чем к раннему.
// Сдвиг задаёт пользователь в экране манги (Project.subLagMs, по умолчанию 90 мс).

fun loadSlide(ctx: Context, uri: Uri, outW: Int, outH: Int): Slide? {
    return try {
        val maxSide = (maxOf(outW, outH) * 1.25f).toInt()
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: return null
        val k = maxSide.toFloat() / maxOf(raw.width, raw.height)
        val bmp = if (k < 1f) {
            Bitmap.createScaledBitmap(raw, (raw.width * k).toInt().coerceAtLeast(1), (raw.height * k).toInt().coerceAtLeast(1), true)
        } else {
            raw
        }
        val bg = Bitmap.createScaledBitmap(bmp, maxOf(8, bmp.width / 24), maxOf(8, bmp.height / 24), true)
        Slide(bmp, bg)
    } catch (e: Exception) {
        null
    }
}

suspend fun renderManga(
    p: Project, st: MangaState, slides: List<Slide>, segs: List<Seg>, totalMs: Long,
    aac: EncAudio, out: File, onProgress: (Float) -> Unit
): Int {
    val fast = st.fast
    val w = if (fast) 720 else 1080
    val h = if (fast) 1280 else 1920
    val fps = if (fast) 24 else 30
    val k = w / 1080f
    val n = slides.size
    val d = totalMs / n
    val frames = ((totalMs * fps + 999) / 1000).toInt()
    val fade = 350L
    val subs = if (p.burnSubs) buildSubs(segs, 0L, totalMs, false, 28).map { Triple(it.first + p.subLagMs.toLong(), it.second + p.subLagMs.toLong(), it.third) } else emptyList()
    val subBmps = HashMap<Int, Bitmap>()
    val titleText = st.hook.ifBlank { st.title }
    val titleBmp = if (titleText.isNotBlank()) renderTitleBitmap(titleText, k) else null

    val bgPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    val fgPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    val dimPaint = Paint()
    val mat = Matrix()

    fun drawSlide(c: Canvas, s: Slide, idx: Int, f: Float, alpha: Int) {
        bgPaint.alpha = alpha
        val bs = maxOf(w.toFloat() / s.bg.width, h.toFloat() / s.bg.height)
        mat.setScale(bs, bs)
        mat.postTranslate((w - s.bg.width * bs) / 2f, (h - s.bg.height * bs) / 2f)
        c.drawBitmap(s.bg, mat, bgPaint)
        dimPaint.color = Color.argb(alpha * 90 / 255, 0, 0, 0)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), dimPaint)
        val s0 = if (st.fill) {
            maxOf(w.toFloat() / s.bmp.width, h.toFloat() / s.bmp.height)
        } else {
            minOf(w.toFloat() / s.bmp.width, h.toFloat() / s.bmp.height)
        }
        val zoomIn = idx % 2 == 0
        val z = if (zoomIn) 1f + 0.12f * f else 1.12f - 0.12f * f
        val pf = if (zoomIn) f else 1f - f
        val dx = when (idx % 3) { 0 -> -0.04f; 1 -> 0.04f; else -> 0f } * w * pf
        val dy = when (idx % 4) { 0 -> 0.03f; 2 -> -0.03f; else -> 0f } * h * pf
        val sc = s0 * z
        mat.setScale(sc, sc)
        mat.postTranslate((w - s.bmp.width * sc) / 2f + dx, (h - s.bmp.height * sc) / 2f + dy)
        fgPaint.alpha = alpha
        c.drawBitmap(s.bmp, mat, fgPaint)
    }

    val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, if (fast) 5_000_000 else 9_000_000)
        setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
    }
    out.delete()
    // Кадры сначала пишем во временный файл, чтобы после рендера знать их число и выставить точное время.
    // Если кодер телефона сбросил часть кадров, видео растягивается до длины звука, и субтитры не убегают.
    val tmp = File(out.parentFile, out.name + ".vid")
    tmp.delete()
    var result = 0
    try {
        val stream = java.io.BufferedOutputStream(java.io.FileOutputStream(tmp), 1 shl 16)
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val sizes = ArrayList<Int>()
        val flags = ArrayList<Int>()
        var vFormat: MediaFormat? = null
        val info = MediaCodec.BufferInfo()

        fun drain(eos: Boolean) {
            var tries = 0
            while (true) {
                val oi = enc.dequeueOutputBuffer(info, if (eos) 10000L else 0L)
                if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!eos) return
                    tries++
                    if (tries > 600) throw Exception("кодер не завершил работу")
                } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    vFormat = enc.outputFormat
                } else if (oi >= 0) {
                    val ob = enc.getOutputBuffer(oi)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0
                    if (info.size > 0 && ob != null) {
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        val bytes = ByteArray(info.size)
                        ob.get(bytes)
                        stream.write(bytes)
                        sizes.add(bytes.size)
                        flags.add(info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    }
                    val last = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    enc.releaseOutputBuffer(oi, false)
                    if (last) return
                }
            }
        }

        try {
            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = enc.createInputSurface()
            enc.start()
            var hw = true
            for (fi in 0 until frames) {
                currentCoroutineContext().ensureActive()
                val tMs = fi * 1000L / fps
                val idx = minOf((tMs / d).toInt(), n - 1)
                val local = tMs - idx * d
                val f = (local.toFloat() / d).coerceIn(0f, 1f)
                val canvas = if (hw) {
                    try {
                        surface.lockHardwareCanvas()
                    } catch (e: Exception) {
                        hw = false
                        surface.lockCanvas(null)
                    }
                } else {
                    surface.lockCanvas(null)
                }
                try {
                    canvas.drawColor(Color.BLACK)
                    drawSlide(canvas, slides[idx], idx, f, 255)
                    if (idx < n - 1 && local > d - fade) {
                        val a = ((local - (d - fade)).toFloat() / fade).coerceIn(0f, 1f)
                        drawSlide(canvas, slides[idx + 1], idx + 1, 0f, (a * 255).toInt())
                    }
                    val si = subs.indexOfFirst { tMs >= it.first && tMs < it.second }
                    if (si >= 0) {
                        val sb = subBmps.getOrPut(si) { renderSub(subs[si].third, p.style, k) }
                        canvas.drawBitmap(sb, (w - sb.width) / 2f, h * 0.69f, null)
                    }
                    if (titleBmp != null && tMs < 3500L) {
                        canvas.drawBitmap(titleBmp, (w - titleBmp.width) / 2f, h * 0.19f, null)
                    }
                } finally {
                    surface.unlockCanvasAndPost(canvas)
                }
                drain(false)
                if (fi % 12 == 0) onProgress(fi.toFloat() / frames * 0.9f)
            }
            enc.signalEndOfInputStream()
            drain(true)
            surface.release()
        } finally {
            try {
                enc.stop()
            } catch (e: Exception) {
            }
            enc.release()
            try {
                stream.close()
            } catch (e: Exception) {
            }
        }

        val fmtOut = vFormat ?: throw Exception("кодер не отдал формат видео")
        val outCount = sizes.size
        if (outCount == 0) throw Exception("кодер не выдал ни одного кадра")
        val exact = Math.abs(outCount - frames) <= 1
        val usPer = if (exact) 1_000_000.0 / fps else totalMs * 1000.0 / outCount
        result = frames - outCount
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        var stopped = false
        try {
            val vTrack = muxer.addTrack(fmtOut)
            val aTrack = muxer.addTrack(aac.format)
            muxer.start()
            started = true
            val ab = ByteBuffer.allocate(65536)
            val ai = MediaCodec.BufferInfo()
            for (fr in aac.frames) {
                ab.clear()
                ab.put(fr.first)
                ab.flip()
                ai.set(0, fr.first.size, fr.second, fr.third)
                muxer.writeSampleData(aTrack, ab, ai)
            }
            val inp = java.io.BufferedInputStream(java.io.FileInputStream(tmp), 1 shl 16)
            try {
                val vi = MediaCodec.BufferInfo()
                for (j in 0 until outCount) {
                    currentCoroutineContext().ensureActive()
                    val arr = ByteArray(sizes[j])
                    var got = 0
                    while (got < arr.size) {
                        val r = inp.read(arr, got, arr.size - got)
                        if (r < 0) throw Exception("не удалось прочитать видео")
                        got += r
                    }
                    vi.set(0, arr.size, (j * usPer).toLong(), flags[j])
                    muxer.writeSampleData(vTrack, ByteBuffer.wrap(arr), vi)
                }
            } finally {
                inp.close()
            }
            muxer.stop()
            stopped = true
        } finally {
            try {
                if (started && !stopped) muxer.stop()
            } catch (e: Exception) {
            }
            muxer.release()
        }
    } finally {
        tmp.delete()
    }
    return result
}
