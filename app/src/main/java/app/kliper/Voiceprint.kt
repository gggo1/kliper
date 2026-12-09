package app.kliper

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Грубый «отпечаток голоса»: средние MFCC и высота тона. Нужен, чтобы отличить основного говорящего
// (стримера) от игры, озвучки донатов и роликов, которые идут в эфире. Звук 16 кГц, моно.

private const val FFT_N = 512
private const val MEL_BANDS = 24
private const val MFCC_N = 12

private val hann = FloatArray(FFT_N) { (0.5 - 0.5 * cos(2.0 * PI * it / (FFT_N - 1))).toFloat() }

private fun hz2mel(f: Double): Double = 2595.0 * Math.log10(1.0 + f / 700.0)
private fun mel2hz(m: Double): Double = 700.0 * (Math.pow(10.0, m / 2595.0) - 1.0)

private val melBank: Array<FloatArray> = run {
    val lo = hz2mel(100.0)
    val hi = hz2mel(7500.0)
    val pts = DoubleArray(MEL_BANDS + 2) { mel2hz(lo + (hi - lo) * it / (MEL_BANDS + 1)) }
    val bins = IntArray(MEL_BANDS + 2) { ((FFT_N + 1) * pts[it] / 16000.0).toInt().coerceIn(0, FFT_N / 2) }
    Array(MEL_BANDS) { b ->
        val f = FloatArray(FFT_N / 2 + 1)
        val l = bins[b]
        val c = bins[b + 1]
        val r = bins[b + 2]
        for (k in l until c) if (c > l) f[k] = (k - l).toFloat() / (c - l)
        for (k in c..r) if (r > c && k <= FFT_N / 2) f[k] = (r - k).toFloat() / (r - c)
        f
    }
}

private val dct: Array<FloatArray> = Array(MFCC_N) { n ->
    FloatArray(MEL_BANDS) { m -> cos(PI * (n + 1) * (m + 0.5) / MEL_BANDS).toFloat() }
}

private fun fft(re: FloatArray, im: FloatArray) {
    val n = re.size
    var j = 0
    for (i in 1 until n) {
        var bit = n shr 1
        while (j and bit != 0) {
            j = j xor bit
            bit = bit shr 1
        }
        j = j xor bit
        if (i < j) {
            val tr = re[i]; re[i] = re[j]; re[j] = tr
            val ti = im[i]; im[i] = im[j]; im[j] = ti
        }
    }
    var len = 2
    while (len <= n) {
        val ang = -2.0 * PI / len
        val wr = cos(ang).toFloat()
        val wi = sin(ang).toFloat()
        var i = 0
        while (i < n) {
            var cr = 1f
            var ci = 0f
            for (k in 0 until len / 2) {
                val ur = re[i + k]
                val ui = im[i + k]
                val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                re[i + k] = ur + vr
                im[i + k] = ui + vi
                re[i + k + len / 2] = ur - vr
                im[i + k + len / 2] = ui - vi
                val nr = cr * wr - ci * wi
                ci = cr * wi + ci * wr
                cr = nr
            }
            i += len
        }
        len = len shl 1
    }
}

// Медиана высоты тона по кадрам, где слышен голос. 0 если тон не нашёлся.
private fun f0Median(a: FloatArray, s0: Int, s1: Int): Float {
    if (s1 - s0 < 3200) return 0f
    val len = (s1 - s0) / 2
    val x = FloatArray(len) { (a[s0 + it * 2] + a[s0 + it * 2 + 1]) * 0.5f }
    val frame = 320
    val f0s = ArrayList<Float>()
    val cs = FloatArray(116)
    var pos = 0
    while (pos + frame + 116 <= x.size) {
        var e = 0f
        for (i in 0 until frame) e += x[pos + i] * x[pos + i]
        if (e / frame > 1e-4f) {
            var maxC = 0f
            for (lag in 20..114) {
                var c = 0f
                var i = 0
                while (i < frame) {
                    c += x[pos + i] * x[pos + i + lag]
                    i += 2
                }
                cs[lag] = c
                if (c > maxC) maxC = c
            }
            if (maxC / (e / 2f) > 0.5f) {
                for (lag in 21..113) {
                    if (cs[lag] >= 0.85f * maxC && cs[lag] >= cs[lag - 1] && cs[lag] >= cs[lag + 1]) {
                        f0s.add(8000f / lag)
                        break
                    }
                }
            }
        }
        pos += frame
    }
    if (f0s.size < 3) return 0f
    f0s.sort()
    return f0s[f0s.size / 2]
}

// Вектор из 13 чисел: 12 средних MFCC и логарифм высоты тона (0, если тон не найден). null, если фраза слишком короткая.
fun voiceVec(a: FloatArray, fromSample: Int, toSample: Int): FloatArray? {
    val s0 = fromSample.coerceIn(0, a.size)
    val s1 = min(toSample.coerceIn(s0, a.size), s0 + 16000 * 8)
    if (s1 - s0 < 9600) return null
    val re = FloatArray(FFT_N)
    val im = FloatArray(FFT_N)
    val frames = ArrayList<FloatArray>()
    val energies = ArrayList<Float>()
    var pos = s0
    while (pos + FFT_N <= s1) {
        var e = 0f
        for (i in 0 until FFT_N) {
            val v = a[pos + i]
            re[i] = v * hann[i]
            im[i] = 0f
            e += v * v
        }
        fft(re, im)
        val mel = FloatArray(MEL_BANDS)
        for (b in 0 until MEL_BANDS) {
            var s = 0f
            val f = melBank[b]
            for (k in 0..FFT_N / 2) {
                if (f[k] != 0f) s += f[k] * (re[k] * re[k] + im[k] * im[k])
            }
            mel[b] = ln(s + 1e-10f)
        }
        val c = FloatArray(MFCC_N)
        for (n in 0 until MFCC_N) {
            var s = 0f
            for (m in 0 until MEL_BANDS) s += dct[n][m] * mel[m]
            c[n] = s
        }
        frames.add(c)
        energies.add(e)
        pos += FFT_N / 2
    }
    if (frames.size < 10) return null
    val sorted = energies.sorted()
    val thr = sorted[(sorted.size * 0.4f).toInt().coerceIn(0, sorted.size - 1)]
    val out = FloatArray(MFCC_N + 1)
    var cnt = 0
    for (i in frames.indices) {
        if (energies[i] >= thr) {
            for (n in 0 until MFCC_N) out[n] += frames[i][n]
            cnt++
        }
    }
    if (cnt == 0) return null
    for (n in 0 until MFCC_N) out[n] = out[n] / cnt.toFloat()
    val f0 = f0Median(a, s0, s1)
    out[MFCC_N] = if (f0 > 0f) ln(f0) else 0f
    return out
}

class VP(val durMs: Long, val vec: FloatArray?)

private fun median(x: List<Float>): Float {
    if (x.isEmpty()) return 0f
    val s = x.sorted()
    return s[s.size / 2]
}

// Возвращает для каждой фразы true, если голос явно чужой. Осторожно: сомнительные фразы оставляем.
fun otherFlags(vps: List<VP>): BooleanArray {
    val flags = BooleanArray(vps.size)
    val idx = vps.indices.filter { vps[it].vec != null && vps[it].durMs >= 800L }
    if (idx.size < 8) return flags
    val d = MFCC_N + 1
    // тон: где не нашёлся, подставляем медиану
    val knownF0 = idx.map { vps[it].vec!![MFCC_N] }.filter { it > 0f }
    val f0Fill = if (knownF0.isEmpty()) 0f else median(knownF0)
    val raw = idx.map { i ->
        val v = vps[i].vec!!.copyOf()
        if (v[MFCC_N] <= 0f) v[MFCC_N] = f0Fill
        v
    }
    // робастная стандартизация по каждому признаку
    val z = Array(raw.size) { FloatArray(d) }
    for (k in 0 until d) {
        val col = raw.map { it[k] }
        val med = median(col)
        val mad = max(median(col.map { abs(it - med) }) * 1.4826f, 1e-3f)
        for (i in raw.indices) z[i][k] = (raw[i][k] - med) / mad
    }
    // тон весит больше, чем отдельный коэффициент
    val wDim = FloatArray(d) { if (it == MFCC_N) 3f else 1f }
    fun dist(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        var ws = 0f
        for (k in 0 until d) {
            val df = a[k] - b[k]
            s += wDim[k] * df * df
            ws += wDim[k]
        }
        return sqrt(s / ws)
    }
    val w = idx.map { vps[it].durMs.toFloat() }
    val total = w.sum()
    // центр основного голоса: самый «центральный» из длинных фрагментов
    val cand = raw.indices.sortedByDescending { w[it] }.take(40)
    var best = cand[0]
    var bestCost = Float.MAX_VALUE
    for (c in cand) {
        var cost = 0f
        for (j in raw.indices) cost += w[j] * dist(z[c], z[j])
        if (cost < bestCost) {
            bestCost = cost
            best = c
        }
    }
    // уточняем центр: взвешенное среднее ближайшей половины
    val order = raw.indices.sortedBy { dist(z[best], z[it]) }
    val center = FloatArray(d)
    var acc = 0f
    var taken = 0f
    for (j in order) {
        for (k in 0 until d) center[k] += w[j] * z[j][k]
        acc += w[j]
        taken += w[j]
        if (taken >= total * 0.5f) break
    }
    for (k in 0 until d) center[k] /= acc
    val r = raw.indices.map { dist(center, z[it]) }
    val flagged = r.indices.filter { r[it] > 2.2f }
    val flaggedShare = flagged.sumOf { w[it].toDouble() } / total
    // если «чужих» слишком много, значит разделение ненадёжное: ничего не скрываем
    if (flaggedShare > 0.4) return flags
    for (j in flagged) {
        if (vps[idx[j]].durMs >= 1200L) flags[idx[j]] = true
    }
    return flags
}
