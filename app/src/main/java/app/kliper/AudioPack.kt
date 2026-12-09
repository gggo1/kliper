package app.kliper

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.os.Build
import java.io.File
import java.nio.ByteOrder

// Сжатие звука 16 кГц моно в Opus (контейнер OGG) перед отправкой на распознавание: файл в 10 раз меньше WAV,
// что заметно ускоряет работу на мобильной сети и через VPN. Если телефон так не умеет или что-то пошло не так,
// возвращается null, и приложение отправляет обычный WAV.
fun packOpus(samples: FloatArray, dir: File): ByteArray? {
    if (Build.VERSION.SDK_INT < 29 || samples.size < 16000) return null
    val rate = 16000
    var out: File? = null
    var enc: MediaCodec? = null
    var mux: MediaMuxer? = null
    try {
        val fmt = MediaFormat.createAudioFormat("audio/opus", rate, 1)
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 24000)
        val codec = MediaCodec.createEncoderByType("audio/opus")
        enc = codec
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val file = File.createTempFile("pack", ".ogg", dir)
        out = file
        val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
        mux = muxer
        var track = -1
        var started = false
        val info = MediaCodec.BufferInfo()
        val pcm = ShortArray(samples.size) { (samples[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
        var pos = 0
        var inputDone = false
        var outputDone = false
        var idle = 0
        while (!outputDone) {
            if (!inputDone) {
                val ii = codec.dequeueInputBuffer(10_000L)
                if (ii >= 0) {
                    val buf = codec.getInputBuffer(ii) ?: throw Exception("нет входного буфера")
                    buf.clear()
                    buf.order(ByteOrder.nativeOrder())
                    val n = minOf(pcm.size - pos, buf.capacity() / 2)
                    val ptsUs = pos * 1_000_000L / rate
                    if (n <= 0) {
                        codec.queueInputBuffer(ii, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        buf.asShortBuffer().put(pcm, pos, n)
                        codec.queueInputBuffer(ii, 0, n * 2, ptsUs, 0)
                        pos += n
                    }
                }
            }
            val oi = codec.dequeueOutputBuffer(info, 10_000L)
            if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = muxer.addTrack(codec.outputFormat)
                muxer.start()
                started = true
                idle = 0
            } else if (oi >= 0) {
                idle = 0
                val ob = codec.getOutputBuffer(oi)
                if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0
                if (info.size > 0 && started && ob != null) {
                    ob.position(info.offset)
                    ob.limit(info.offset + info.size)
                    muxer.writeSampleData(track, ob, info)
                }
                codec.releaseOutputBuffer(oi, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
            } else {
                idle++
                if (idle > 600) throw Exception("кодер завис")
            }
        }
        if (!started) throw Exception("кодер не выдал звук")
        muxer.stop()
        muxer.release()
        mux = null
        codec.stop()
        codec.release()
        enc = null
        // Проверка: длина сжатого звука должна совпасть с исходной, иначе метки времени уехали бы.
        val mr = MediaMetadataRetriever()
        val durMs = try {
            mr.setDataSource(file.absolutePath)
            mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: -1L
        } finally {
            mr.release()
        }
        val wantMs = samples.size * 1000L / rate
        if (durMs < 0L || Math.abs(durMs - wantMs) > 400L) return null
        val bytes = file.readBytes()
        if (bytes.size < 500) return null
        return bytes
    } catch (e: Exception) {
        return null
    } finally {
        try {
            mux?.release()
        } catch (e: Exception) {
        }
        try {
            enc?.release()
        } catch (e: Exception) {
        }
        out?.delete()
    }
}
