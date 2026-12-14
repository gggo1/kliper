package app.kliper

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// Один экспорт через Transformer: ждём результат. Вызывать из главного потока.
// Каждый кусок обрабатывается отдельно, поэтому время у эффектов всегда идёт от нуля.
suspend fun runTransformer(ctx: Context, item: EditedMediaItem, out: File) = suspendCancellableCoroutine<Unit> { cont ->
    out.delete()
    val t = Transformer.Builder(ctx)
        .setVideoMimeType(MimeTypes.VIDEO_H264)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                if (cont.isActive) cont.resume(Unit)
            }

            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                if (cont.isActive) cont.resumeWithException(exportException)
            }
        })
        .build()
    cont.invokeOnCancellation { t.cancel() }
    t.start(item, out.absolutePath)
}

// Кусок исходного видео с вертикальным кадром, субтитрами и заголовком.
fun buildClipItem(p: Project, m: Pair<Long, Long>, title: String, speed: Float = 1f, mute: Boolean = false): EditedMediaItem {
    val effs = buildEffects(p, m, title, null)
    val audio = mutableListOf<AudioProcessor>()
    // В безопасном режиме скорость и отключение звука не применяются.
    if (!p.safeMode && !p.safe.contains(m.first)) {
        if (mute) {
            val mixer = ChannelMixingAudioProcessor()
            mixer.putChannelMixingMatrix(ChannelMixingMatrix(1, 1, floatArrayOf(0f)))
            mixer.putChannelMixingMatrix(ChannelMixingMatrix(2, 2, floatArrayOf(0f, 0f, 0f, 0f)))
            audio.add(mixer)
        }
        if (Math.abs(speed - 1f) > 0.01f) {
            val provider = object : SpeedProvider {
                override fun getSpeed(timeUs: Long): Float = speed
                override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
            }
            val pair = Effects.createExperimentalSpeedChangingEffect(provider)
            audio.add(pair.first)
            effs.add(pair.second)
        }
    }
    return EditedMediaItem.Builder(
        MediaItem.Builder().setUri(p.uri!!)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(m.first).setEndPositionMs(m.second).build()
            ).build()
    ).setEffects(Effects(audio, effs)).build()
}

// ---------- склейка готовых кусков без перекодирования
class EncAudio(val format: MediaFormat, val frames: List<Triple<ByteArray, Long, Int>>)

private fun trackOf(ex: MediaExtractor, prefix: String): Int {
    for (i in 0 until ex.trackCount) {
        if ((ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: "").startsWith(prefix)) return i
    }
    return -1
}

// durationsUs: точная длина каждого куска; если не задана, берём из файла.
// extra: готовая звуковая дорожка вместо звука из кусков.
fun muxFiles(files: List<File>, out: File, extra: EncAudio?, durationsUs: List<Long>?, strictDur: Boolean = false) {
    out.delete()
    val e0 = MediaExtractor()
    e0.setDataSource(files[0].absolutePath)
    val vi = trackOf(e0, "video/")
    val ai = trackOf(e0, "audio/")
    if (vi < 0) {
        e0.release()
        throw Exception("в куске нет видео")
    }
    val vFmt = e0.getTrackFormat(vi)
    val aFmt = if (ai >= 0) e0.getTrackFormat(ai) else null
    e0.release()
    // Transformer пишет вертикальное видео как горизонтальное с отметкой поворота; при склейке отметку нужно перенести.
    var rot = 0
    try {
        val mr = MediaMetadataRetriever()
        try {
            mr.setDataSource(files[0].absolutePath)
            rot = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } finally {
            mr.release()
        }
    } catch (e: Exception) {
        rot = 0
    }
    val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    try {
        if (rot == 90 || rot == 180 || rot == 270) muxer.setOrientationHint(rot)
        val vTrack = muxer.addTrack(vFmt)
        val aTrack = when {
            extra != null -> muxer.addTrack(extra.format)
            aFmt != null -> muxer.addTrack(aFmt)
            else -> -1
        }
        muxer.start()
        val buf = ByteBuffer.allocate(4 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()

        // Копирует одну дорожку куска со сдвигом по времени. Возвращает [последнее время, длина].
        fun copy(f: File, kind: String, dst: Int, off: Long): LongArray {
            val ex = MediaExtractor()
            try {
                ex.setDataSource(f.absolutePath)
                val ti = trackOf(ex, kind)
                if (ti < 0) return longArrayOf(-1L, 0L)
                val fmt = ex.getTrackFormat(ti)
                val dur = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
                ex.selectTrack(ti)
                var last = -1L
                var maxEnd = 0L
                while (true) {
                    buf.clear()
                    val size = ex.readSampleData(buf, 0)
                    if (size < 0) break
                    val st = ex.sampleTime
                    val flags = if ((ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    info.set(0, size, st + off, flags)
                    muxer.writeSampleData(dst, buf, info)
                    last = st + off
                    maxEnd = maxOf(maxEnd, st + 41_000L)
                    ex.advance()
                }
                return longArrayOf(last, maxOf(dur, maxEnd))
            } finally {
                ex.release()
            }
        }

        var offset = 0L
        var aLast = -1L
        for ((idx, f) in files.withIndex()) {
            val v = copy(f, "video/", vTrack, offset)
            if (extra == null && aTrack >= 0) {
                // звук следующего куска не должен начинаться раньше конца предыдущего
                val aOff = maxOf(offset, if (aLast >= 0) aLast + 1000L else 0L)
                val a = copy(f, "audio/", aTrack, aOff)
                if (a[0] >= 0) aLast = a[0]
            }
            // strictDur: куски стоят ровно по заданной длине, чтобы склейки не уходили от ритма музыки
            val planned = durationsUs?.getOrNull(idx)
            offset += if (strictDur && planned != null) planned else maxOf(planned ?: 0L, v[1])
        }
        if (extra != null && aTrack >= 0) {
            val ab = ByteBuffer.allocate(65536)
            for (fr in extra.frames) {
                ab.clear()
                ab.put(fr.first)
                ab.flip()
                info.set(0, fr.first.size, fr.second, fr.third)
                muxer.writeSampleData(aTrack, ab, info)
            }
        }
        muxer.stop()
    } catch (e: Exception) {
        throw Exception("склейка: ${e.message} ${e.cause?.message ?: ""}".trim())
    } finally {
        muxer.release()
    }
}

// Запасной способ склейки: пусть Transformer склеит готовые куски сам. Вызывать из главного потока.
suspend fun concatViaTransformer(ctx: Context, files: List<File>, out: File) = suspendCancellableCoroutine<Unit> { cont ->
    out.delete()
    val items = files.map { EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(it))).build() }
    val comp = Composition.Builder(listOf(EditedMediaItemSequence(items))).build()
    val t = Transformer.Builder(ctx)
        .setVideoMimeType(MimeTypes.VIDEO_H264)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                if (cont.isActive) cont.resume(Unit)
            }

            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                if (cont.isActive) cont.resumeWithException(exportException)
            }
        })
        .build()
    cont.invokeOnCancellation { t.cancel() }
    t.start(comp, out.absolutePath)
}

// ---------- звук: чтение WAV, декодирование музыки, микс, кодирование в AAC
class Wav(val data: FloatArray, val channels: Int, val rate: Int)

fun readWav(f: File): Wav? {
    val b = f.readBytes()
    if (b.size < 44) return null
    val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
    var pos = 12
    var ch = 1
    var rate = 22050
    var bits = 16
    while (pos + 8 <= b.size) {
        val id = String(b, pos, 4, Charsets.US_ASCII)
        val sz = bb.getInt(pos + 4)
        if (id == "fmt ") {
            ch = bb.getShort(pos + 10).toInt()
            rate = bb.getInt(pos + 12)
            bits = bb.getShort(pos + 22).toInt()
        } else if (id == "data") {
            if (bits != 16) return null
            val avail = b.size - pos - 8
            val len = if (sz < 0 || sz > avail) avail else sz
            val n = len / 2
            return Wav(FloatArray(n) { bb.getShort(pos + 8 + it * 2) / 32768f }, ch, rate)
        }
        if (sz < 0) break
        pos += 8 + sz + (sz and 1)
    }
    return null
}

// Музыка из файла: любой формат, на выходе стерео 44100, не больше maxMs.
fun decodeStereo44(ctx: Context, uri: Uri, maxMs: Long): FloatArray {
    val ex = MediaExtractor()
    ex.setDataSource(ctx, uri, null)
    val ti = trackOf(ex, "audio/")
    if (ti < 0) {
        ex.release()
        throw Exception("в файле нет звука")
    }
    val fmt = ex.getTrackFormat(ti)
    ex.selectTrack(ti)
    val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
    val sr = 44100
    val maxFrames = (maxMs * sr / 1000).toInt()
    val out = FloatArray(maxFrames * 2)
    var n = 0
    try {
        codec.configure(fmt, null, null, 0)
        codec.start()
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var step = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) / sr.toDouble()
        var nextOut = 0.0
        var idx = 0L
        var pl = 0f
        var pr = 0f
        val info = MediaCodec.BufferInfo()
        var inDone = false
        var outDone = false
        while (!outDone && n < maxFrames) {
            if (!inDone) {
                val ii = codec.dequeueInputBuffer(10000)
                if (ii >= 0) {
                    val ib = codec.getInputBuffer(ii)!!
                    val size = ex.readSampleData(ib, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inDone = true
                    } else {
                        codec.queueInputBuffer(ii, 0, size, ex.sampleTime, 0)
                        ex.advance()
                    }
                }
            }
            val oi = codec.dequeueOutputBuffer(info, 10000)
            if (oi >= 0) {
                val ob = codec.getOutputBuffer(oi)
                if (ob != null && info.size > 0) {
                    ob.position(info.offset)
                    ob.limit(info.offset + info.size)
                    val sb = ob.order(ByteOrder.nativeOrder()).asShortBuffer()
                    val frames = sb.remaining() / ch
                    for (f in 0 until frames) {
                        var l = 0f
                        var r = 0f
                        for (c in 0 until ch) {
                            val v = sb.get() / 32768f
                            if (c == 0) l = v
                            if (c == 1) r = v
                        }
                        if (ch == 1) r = l
                        while (nextOut <= idx && n < maxFrames) {
                            val fr = (nextOut - (idx - 1)).toFloat()
                            out[n * 2] = pl + (l - pl) * fr
                            out[n * 2 + 1] = pr + (r - pr) * fr
                            n++
                            nextOut += step
                        }
                        pl = l
                        pr = r
                        idx++
                    }
                }
                codec.releaseOutputBuffer(oi, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true
            } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val of = codec.outputFormat
                ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                step = of.getInteger(MediaFormat.KEY_SAMPLE_RATE) / sr.toDouble()
            }
        }
    } finally {
        try {
            codec.stop()
        } catch (e: Exception) {
        }
        codec.release()
        ex.release()
    }
    return out.copyOf(n * 2)
}

// Голос поверх музыки: стерео 44100, музыка тише и плавно затихает в конце.
fun mixAudio(voice: Wav, music: FloatArray?, totalMs: Long): ShortArray {
    val sr = 44100
    val n = (totalMs * sr / 1000).toInt()
    val out = FloatArray(n * 2)
    val step = voice.rate.toDouble() / sr
    val vch = voice.channels.coerceAtLeast(1)
    val vFrames = voice.data.size / vch
    for (i in 0 until n) {
        val pos = i * step
        val i0 = pos.toInt()
        if (i0 >= vFrames - 1) break
        val fr = (pos - i0).toFloat()
        var a = 0f
        var b = 0f
        for (c in 0 until vch) {
            a += voice.data[i0 * vch + c]
            b += voice.data[(i0 + 1) * vch + c]
        }
        a /= vch
        b /= vch
        val v = (a * (1 - fr) + b * fr) * 0.85f
        out[i * 2] += v
        out[i * 2 + 1] += v
    }
    if (music != null && music.size >= 2) {
        val mFrames = music.size / 2
        val fade = sr * 2
        for (i in 0 until n) {
            var g = 0.22f
            if (i > n - fade) g *= (n - i).toFloat() / fade
            val mi = i % mFrames
            out[i * 2] += music[mi * 2] * g
            out[i * 2 + 1] += music[mi * 2 + 1] * g
        }
    }
    return ShortArray(n * 2) { (out[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
}

fun encodeAac(pcm: ShortArray): EncAudio {
    val sr = 44100
    val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sr, 2).apply {
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, 128000)
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 65536)
    }
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    val frames = ArrayList<Triple<ByteArray, Long, Int>>()
    var outFmt: MediaFormat? = null
    try {
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        var pos = 0
        var inDone = false
        var outDone = false
        val info = MediaCodec.BufferInfo()
        while (!outDone) {
            if (!inDone) {
                val ii = codec.dequeueInputBuffer(10000)
                if (ii >= 0) {
                    val ib = codec.getInputBuffer(ii)!!
                    ib.clear()
                    var n = minOf(ib.remaining() / 2, pcm.size - pos)
                    n -= n % 2
                    val pts = pos / 2 * 1_000_000L / sr
                    if (n <= 0) {
                        codec.queueInputBuffer(ii, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inDone = true
                    } else {
                        ib.order(ByteOrder.nativeOrder()).asShortBuffer().put(pcm, pos, n)
                        codec.queueInputBuffer(ii, 0, n * 2, pts, 0)
                        pos += n
                    }
                }
            }
            val oi = codec.dequeueOutputBuffer(info, 10000)
            if (oi >= 0) {
                if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    val ob = codec.getOutputBuffer(oi)!!
                    ob.position(info.offset)
                    ob.limit(info.offset + info.size)
                    val bytes = ByteArray(info.size)
                    ob.get(bytes)
                    frames.add(Triple(bytes, info.presentationTimeUs, info.flags))
                }
                codec.releaseOutputBuffer(oi, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true
            } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                outFmt = codec.outputFormat
            }
        }
    } finally {
        try {
            codec.stop()
        } catch (e: Exception) {
        }
        codec.release()
    }
    return EncAudio(outFmt ?: throw Exception("не удалось закодировать звук"), frames)
}

// Музыка под голосом: музыка тише, а пока кто-то говорит, ещё и приглушается. voice и music: стерео 44100, перемежающиеся.
fun mixDucking(voice: FloatArray, music: FloatArray, frames: Int, vol: Float, duck: Boolean): ShortArray {
    val out = ShortArray(frames * 2)
    val win = 882
    val mFrames = music.size / 2
    val fadeLen = 66150
    var gain = 1f
    var i = 0
    while (i < frames) {
        val end = minOf(frames, i + win)
        var e = 0.0
        for (k in i until end) {
            val v = if (2 * k + 1 < voice.size) (voice[2 * k] + voice[2 * k + 1]) * 0.5f else 0f
            e += v * v
        }
        val rms = Math.sqrt(e / (end - i)).toFloat()
        val target = if (duck && rms > 0.015f) 0.28f else 1f
        gain += (target - gain) * (if (target < gain) 0.4f else 0.05f)
        for (k in i until end) {
            var l = if (2 * k + 1 < voice.size) voice[2 * k] else 0f
            var r = if (2 * k + 1 < voice.size) voice[2 * k + 1] else 0f
            if (mFrames > 0) {
                val mi = k % mFrames
                val fade = if (k > frames - fadeLen) (frames - k).toFloat() / fadeLen else 1f
                val g = vol * gain * fade
                l += music[2 * mi] * g
                r += music[2 * mi + 1] * g
            }
            out[2 * k] = (l.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            out[2 * k + 1] = (r.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        }
        i = end
    }
    return out
}
