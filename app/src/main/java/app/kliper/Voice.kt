package app.kliper

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Spoken(val file: File, val ms: Long, val segs: List<Seg>)

// Нейросетевые русские голоса Piper. Скачиваются один раз и дальше работают без интернета.
object Piper {
    val voices = listOf("irina" to "Ирина", "denis" to "Денис", "dmitri" to "Дмитрий", "ruslan" to "Руслан")

    fun dir(ctx: Context, id: String): File = File(ctx.filesDir, "tts/vits-piper-ru_RU-$id-medium")

    fun ready(ctx: Context, id: String): Boolean = File(dir(ctx, id), ".done").exists()

    fun download(ctx: Context, id: String, onPct: (Int) -> Unit) {
        val base = File(ctx.filesDir, "tts")
        base.mkdirs()
        val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-ru_RU-$id-medium.tar.bz2"
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 30000
        c.readTimeout = 60000
        try {
            val total = c.contentLengthLong.coerceAtLeast(1L)
            var read = 0L
            val counting = object : FilterInputStream(c.inputStream) {
                override fun read(): Int {
                    val b = super.read()
                    if (b >= 0) read++
                    return b
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    val n = super.read(b, off, len)
                    if (n > 0) read += n
                    return n
                }
            }
            val root = base.canonicalPath
            TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(counting as InputStream))).use { tar ->
                var e = tar.nextEntry
                val buf = ByteArray(65536)
                while (e != null) {
                    val out = File(base, e.name)
                    if (!out.canonicalPath.startsWith(root)) throw SecurityException("плохой путь в архиве")
                    if (e.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { os ->
                            while (true) {
                                val n = tar.read(buf)
                                if (n <= 0) break
                                os.write(buf, 0, n)
                                onPct((read * 100 / total).toInt().coerceIn(0, 99))
                            }
                        }
                    }
                    e = tar.nextEntry
                }
            }
            File(dir(ctx, id), ".done").writeText("ok")
        } finally {
            c.disconnect()
        }
    }
}

fun writeWavMono16(file: File, parts: List<FloatArray>, sampleRate: Int) {
    val n = parts.sumOf { it.size }
    val bb = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
    bb.put("RIFF".toByteArray())
    bb.putInt(36 + n * 2)
    bb.put("WAVE".toByteArray())
    bb.put("fmt ".toByteArray())
    bb.putInt(16)
    bb.putShort(1.toShort())
    bb.putShort(1.toShort())
    bb.putInt(sampleRate)
    bb.putInt(sampleRate * 2)
    bb.putShort(2.toShort())
    bb.putShort(16.toShort())
    bb.put("data".toByteArray())
    bb.putInt(n * 2)
    for (part in parts) for (x in part) bb.putShort((x.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
    file.writeBytes(bb.array())
}

// ---------- обработка голоса: убираем гул, добавляем чёткость, выравниваем громкость, чуть «воздуха»
private class Bq(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
    var z1 = 0.0
    var z2 = 0.0
    fun p(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }
}

private fun hpf(sr: Int, f: Double, q: Double): Bq {
    val w = 2 * Math.PI * f / sr
    val cw = Math.cos(w)
    val al = Math.sin(w) / (2 * q)
    val a0 = 1 + al
    return Bq((1 + cw) / 2 / a0, -(1 + cw) / a0, (1 + cw) / 2 / a0, -2 * cw / a0, (1 - al) / a0)
}

private fun peak(sr: Int, f: Double, q: Double, db: Double): Bq {
    val a = Math.pow(10.0, db / 40)
    val w = 2 * Math.PI * f / sr
    val cw = Math.cos(w)
    val al = Math.sin(w) / (2 * q)
    val a0 = 1 + al / a
    return Bq((1 + al * a) / a0, -2 * cw / a0, (1 - al * a) / a0, -2 * cw / a0, (1 - al / a) / a0)
}

private fun highShelf(sr: Int, f: Double, db: Double): Bq {
    val a = Math.pow(10.0, db / 40)
    val w = 2 * Math.PI * f / sr
    val cw = Math.cos(w)
    val al = Math.sin(w) / 2 * Math.sqrt(2.0)
    val sq = 2 * Math.sqrt(a) * al
    val a0 = (a + 1) - (a - 1) * cw + sq
    return Bq(
        a * ((a + 1) + (a - 1) * cw + sq) / a0,
        -2 * a * ((a - 1) + (a + 1) * cw) / a0,
        a * ((a + 1) + (a - 1) * cw - sq) / a0,
        2 * ((a - 1) - (a + 1) * cw) / a0,
        ((a + 1) - (a - 1) * cw - sq) / a0
    )
}

private fun reverb(x: FloatArray, sr: Int, wet: Float): FloatArray {
    if (wet <= 0f) return x
    val combs = listOf(29.7, 37.1, 41.1, 43.7).map { FloatArray((it * sr / 1000).toInt()) }
    val ci = IntArray(4)
    val damp = FloatArray(4)
    val ap = listOf(FloatArray((5.0 * sr / 1000).toInt()), FloatArray((1.7 * sr / 1000).toInt()))
    val api = IntArray(2)
    val out = FloatArray(x.size)
    for (i in x.indices) {
        val inp = x[i]
        var acc = 0f
        for (k in 0..3) {
            val buf = combs[k]
            val y = buf[ci[k]]
            damp[k] = y * 0.75f + damp[k] * 0.25f
            buf[ci[k]] = inp + damp[k] * 0.77f
            ci[k] = (ci[k] + 1) % buf.size
            acc += y
        }
        acc *= 0.25f
        for (k in 0..1) {
            val buf = ap[k]
            val bo = buf[api[k]]
            val yv = -acc + bo
            buf[api[k]] = acc + bo * 0.5f
            acc = yv
            api[k] = (api[k] + 1) % buf.size
        }
        out[i] = inp * (1 - wet * 0.5f) + acc * wet
    }
    return out
}

// preset: 0 ровный, 1 бодрый, 2 драматичный.
fun polishVoice(x: FloatArray, sr: Int, preset: Int): FloatArray {
    val hp = hpf(sr, 75.0, 0.7)
    val pk = peak(sr, 3200.0, 0.9, 2.5)
    val hs = highShelf(sr, 6500.0, if (preset == 2) 1.0 else 2.0)
    val y = FloatArray(x.size)
    var env = 0.0
    val atk = Math.exp(-1.0 / (0.005 * sr))
    val rel = Math.exp(-1.0 / (0.12 * sr))
    val thr = 0.12
    val ratio = 2.6
    for (i in x.indices) {
        var s = hs.p(pk.p(hp.p(x[i].toDouble())))
        val a = Math.abs(s)
        env = if (a > env) atk * env + (1 - atk) * a else rel * env + (1 - rel) * a
        var g = 1.0
        if (env > thr) g = (thr + (env - thr) / ratio) / env
        s *= g * 1.6
        y[i] = s.toFloat()
    }
    val wet = when (preset) { 1 -> 0.06f; 2 -> 0.16f; else -> 0.09f }
    val r = reverb(y, sr, wet)
    var peakV = 0f
    for (v in r) if (Math.abs(v) > peakV) peakV = Math.abs(v)
    if (peakV > 0f) {
        val k = 0.9f / peakV
        for (i in r.indices) r[i] *= k
    }
    return r
}

// Обрезает тишину в начале и конце фразы: так время субтитров совпадает с настоящим началом речи.
fun trimSilence(x: FloatArray, sr: Int): FloatArray {
    if (x.isEmpty()) return x
    var peak = 0f
    for (v in x) {
        val a = Math.abs(v)
        if (a > peak) peak = a
    }
    if (peak <= 0f) return x
    val thr = maxOf(0.012f, peak * 0.03f)
    var st = 0
    while (st < x.size && Math.abs(x[st]) < thr) st++
    var en = x.size - 1
    while (en > st && Math.abs(x[en]) < thr) en--
    st = maxOf(0, st - sr * 15 / 1000)
    en = minOf(x.size - 1, en + sr * 40 / 1000)
    if (en <= st) return x
    return x.copyOfRange(st, en + 1)
}

// Режем текст на фразы по запятым и точкам: у каждой своя интонация, и время каждой известно точно.
// Второе число: пауза после фразы (0 нет, 1 после запятой, 2 после предложения, 3 после абзаца).
fun splitClauses(text: String): List<Pair<String, Int>> {
    val out = ArrayList<Pair<String, Int>>()
    val sb = StringBuilder()
    fun flush(pause: Int) {
        val t = sb.toString().trim()
        sb.clear()
        if (t.isNotEmpty()) out.add(t to pause)
    }
    for (i in text.indices) {
        val c = text[i]
        if (c == '\n') {
            flush(3)
            continue
        }
        sb.append(c)
        val next = text.getOrNull(i + 1)
        val atEnd = next == null || next.isWhitespace()
        if ((c == '.' || c == '!' || c == '?' || c == '…') && atEnd) {
            flush(2)
        } else if ((c == ',' || c == ';' || c == ':' || c == '—' || c == '–') && atEnd && sb.length >= 14) {
            flush(1)
        } else if (sb.length >= 90 && c == ' ') {
            flush(1)
        }
    }
    flush(2)
    val merged = ArrayList<Pair<String, Int>>()
    var carry = ""
    for ((t, pause) in out) {
        val cur = if (carry.isEmpty()) t else "$carry $t"
        if (cur.length < 12 && pause != 3) {
            carry = cur
        } else {
            merged.add(cur to pause)
            carry = ""
        }
    }
    if (carry.isNotEmpty()) merged.add(carry to 2)
    return merged
}

fun piperSpeak(ctx: Context, id: String, text: String, speed: Float, preset: Int, onPct: (Int) -> Unit): Spoken {
    val d = Piper.dir(ctx, id)
    val cfg = OfflineTtsConfig(
        model = OfflineTtsModelConfig(
            vits = OfflineTtsVitsModelConfig(
                model = "${d.path}/ru_RU-$id-medium.onnx",
                tokens = "${d.path}/tokens.txt",
                dataDir = "${d.path}/espeak-ng-data",
                noiseScale = when (preset) { 1 -> 0.75f; 2 -> 0.6f; else -> 0.667f },
                noiseScaleW = when (preset) { 1 -> 0.9f; 2 -> 0.7f; else -> 0.8f }
            ),
            numThreads = 4,
            debug = false,
            provider = "cpu"
        )
    )
    val tts = OfflineTts(config = cfg)
    try {
        val clauses = splitClauses(text)
        if (clauses.isEmpty()) throw Exception("пустой текст")
        val sr = tts.sampleRate()
        val parts = ArrayList<FloatArray>()
        val bounds = ArrayList<Pair<Long, Long>>()
        var total = 0L
        val sp = speed * when (preset) { 1 -> 1.08f; 2 -> 0.92f; else -> 1f }
        for ((i, c) in clauses.withIndex()) {
            val a = tts.generate(c.first, 0, sp)
            val smp = trimSilence(a.samples, sr)
            val start = total
            parts.add(smp)
            total += smp.size
            bounds.add(start to total)
            val pauseMs = when (c.second) { 1 -> 210; 2 -> 400; 3 -> 650; else -> 0 }
            if (i < clauses.size - 1 && pauseMs > 0) {
                val gap = sr * pauseMs / 1000
                parts.add(FloatArray(gap))
                total += gap
            }
            onPct((i + 1) * 100 / clauses.size)
        }
        val tail = (sr * 0.45).toInt()
        parts.add(FloatArray(tail))
        total += tail
        val flat = FloatArray(total.toInt())
        var pos = 0
        for (part in parts) {
            System.arraycopy(part, 0, flat, pos, part.size)
            pos += part.size
        }
        val polished = polishVoice(flat, sr, preset)
        val f = File(ctx.cacheDir, "voice.wav")
        writeWavMono16(f, listOf(polished), sr)
        val segs = clauses.mapIndexed { i, c -> Seg(bounds[i].first * 1000 / sr, bounds[i].second * 1000 / sr, c.first) }
        return Spoken(f, polished.size.toLong() * 1000 / sr, segs)
    } finally {
        tts.release()
    }
}
