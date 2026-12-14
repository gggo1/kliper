package app.kliper

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

// Поиск ритма в музыке и план нарезки под него для «Эдитов».
// Здесь нет ничего от Android, поэтому логика проверяется отдельно, на синтетической музыке.

// Один кадр огибающей длится 10 мс.
const val BEAT_FRAME_SEC = 0.01

class BeatInfo(val bpm: Float, val onset: FloatArray, val beatFrames: IntArray)

// Огибающая ударов: где в музыке резкие всплески низких (бочка) и высоких (хэт, рабочий барабан) частот.
fun onsetEnvelope(mono: FloatArray, sr: Int): FloatArray {
    val hop = sr / 100
    val n = mono.size / hop - 1
    if (n < 200) return FloatArray(0)
    val a = 1.0 - exp(-2.0 * Math.PI * 150.0 / sr)
    val lo = FloatArray(n)
    val hi = FloatArray(n)
    var y = 0.0
    for (i in 0 until n) {
        var eLo = 0.0
        var eHi = 0.0
        val s = i * hop
        for (k in s until s + hop) {
            val x = mono[k].toDouble()
            y += a * (x - y)
            eLo += y * y
            val d = x - (if (k > 0) mono[k - 1].toDouble() else 0.0)
            eHi += d * d
        }
        lo[i] = ln(1.0 + 300.0 * sqrt(eLo / hop)).toFloat()
        hi[i] = ln(1.0 + 300.0 * sqrt(eHi / hop)).toFloat()
    }
    val raw = FloatArray(n)
    for (i in 1 until n) raw[i] = max(0f, lo[i] - lo[i - 1]) + 0.7f * max(0f, hi[i] - hi[i - 1])
    // Вычитаем среднее вокруг (0,4 с в каждую сторону): остаются только всплески.
    val ps = FloatArray(n + 1)
    for (i in 0 until n) ps[i + 1] = ps[i] + raw[i]
    val out = FloatArray(n)
    val w = 40
    for (i in 0 until n) {
        val a0 = max(0, i - w)
        val b0 = min(n, i + w + 1)
        val mean = (ps[b0] - ps[a0]) / (b0 - a0)
        out[i] = max(0f, raw[i] - mean)
    }
    return out
}

// Длина такта-удара в кадрах (дробная). Диапазон 60..200 ударов в минуту, с мягким предпочтением около 120.
private fun estimatePeriod(o: FloatArray): Double {
    val n = o.size
    val minLag = 30
    val maxLag = 100
    val acMax = maxLag * 2 + 2
    val ac = DoubleArray(acMax + 1)
    for (lag in 10..acMax) {
        if (lag >= n) break
        var s = 0.0
        for (i in 0 until n - lag) s += o[i].toDouble() * o[i + lag]
        ac[lag] = s / (n - lag)
    }
    var best = minLag
    var bestScore = -1.0
    for (lag in minLag..maxLag) {
        val bpm = 6000.0 / lag
        val oct = ln(bpm / 120.0) / ln(2.0)
        val prior = 0.6 + 0.4 * exp(-0.5 * (oct / 0.6) * (oct / 0.6))
        val sc = (ac[lag] + 0.5 * ac[min(acMax, lag * 2)] + 0.25 * ac[lag / 2]) * prior
        if (sc > bestScore) {
            bestScore = sc
            best = lag
        }
    }
    // Уточнение вершины по трём точкам.
    val l = max(minLag, best - 1)
    val r = min(maxLag, best + 1)
    val y0 = ac[l]
    val y1 = ac[best]
    val y2 = ac[r]
    val den = y0 - 2 * y1 + y2
    val shift = if (den < -1e-12 && l < best && r > best) 0.5 * (y0 - y2) / den else 0.0
    return best + shift.coerceIn(-0.5, 0.5)
}

private fun peakAround(o: FloatArray, c: Int, rad: Int): Float {
    var v = 0f
    for (j in max(0, c - rad)..min(o.size - 1, c + rad)) if (o[j] > v) v = o[j]
    return v
}

// Ищет длину удара и начало отсчёта по всей записи: среди близких значений берётся то, где удары чаще попадают на всплески.
private fun refineGrid(o: FloatArray, p0: Double): DoubleArray {
    val n = o.size
    var bestP = p0
    var bestPhase = 0.0
    var bestScore = -1.0
    var p = p0 * 0.97
    while (p <= p0 * 1.03) {
        var ph = 0.0
        while (ph < p) {
            var s = 0.0
            var t = ph
            while (t < n - 1) {
                s += peakAround(o, t.roundToInt(), 1)
                t += p
            }
            if (s > bestScore) {
                bestScore = s
                bestP = p
                bestPhase = ph
            }
            ph += 1.0
        }
        p += 0.05
    }
    return doubleArrayOf(bestP, bestPhase)
}

// Идёт по записи от удара к удару и подтягивается к ближайшему всплеску, так что небольшой уход темпа не накапливается.
fun detectBeats(mono: FloatArray, sr: Int): BeatInfo? {
    val o = onsetEnvelope(mono, sr)
    if (o.isEmpty()) return null
    var sum = 0.0
    for (v in o) sum += v
    val mean = sum / o.size
    if (mean < 1e-4) return null
    val p0 = estimatePeriod(o)
    val g = refineGrid(o, p0)
    val period = g[0]
    var t = g[1]
    val beats = ArrayList<Int>()
    val thr = (mean * 1.5).toFloat()
    while (t < o.size - 1) {
        val c = t.roundToInt()
        var best = c
        var bv = -1f
        for (j in max(0, c - 4)..min(o.size - 1, c + 4)) {
            if (o[j] > bv) {
                bv = o[j]
                best = j
            }
        }
        val snapped = if (bv > thr) 0.6 * best + 0.4 * t else t
        beats.add(snapped.roundToInt().coerceIn(0, o.size - 1))
        t += period + 0.3 * (snapped - t)
    }
    return BeatInfo((6000.0 / period).toFloat(), o, beats.toIntArray())
}

// Начало отрезка длиной winFrames с самыми сильными ударами (обычно это припев или дроп).
fun bestWindowStart(o: FloatArray, winFrames: Int): Int {
    if (o.size <= winFrames) return 0
    val ps = DoubleArray(o.size + 1)
    for (i in o.indices) ps[i + 1] = ps[i] + o[i]
    var best = 0
    var bv = -1.0
    for (s in 0..o.size - winFrames) {
        val v = ps[s + winFrames] - ps[s]
        if (v > bv * 1.0001) {
            bv = v
            best = s
        }
    }
    return best
}

// Насколько сильно «бьёт» бит в момент tUs: 1 в момент удара, дальше спадает.
fun pulseAt(beatsUs: LongArray, tUs: Long, decay: Float): Float {
    var lo = 0
    var hi = beatsUs.size - 1
    var idx = -1
    while (lo <= hi) {
        val mid = (lo + hi) / 2
        if (beatsUs[mid] <= tUs) {
            idx = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    if (idx < 0) return 0f
    val age = (tUs - beatsUs[idx]) / 1000000f
    return exp((-age * decay).toDouble()).toFloat()
}

// ---------- план нарезки ----------

// srcStartMs, srcEndMs: откуда берём кусок исходного видео; speed: скорость (меньше 1 замедляет);
// outDurUs: длина куска в готовом эдите; beatsUs: когда внутри куска бьёт бит (в его собственном времени, до замедления).
class EditPiece(val srcStartMs: Long, val srcEndMs: Long, val speed: Float, val outDurUs: Long, val beatsUs: LongArray)

// beatsSec: время ударов от начала отрезка музыки (первый около 0). pattern: сколько ударов занимает каждый следующий кусок.
fun planPieces(
    beatsSec: DoubleArray,
    totalSec: Double,
    pattern: IntArray,
    speed: Float,
    shuffle: Boolean,
    srcDurMs: Long,
    anchorsMs: List<Long>,
    seed: Long
): List<EditPiece> {
    val rnd = java.util.Random(seed)
    val cuts = ArrayList<Double>()
    cuts.add(0.0)
    var bi = 0
    var k = 0
    while (true) {
        val n = max(1, pattern[k % pattern.size])
        k++
        bi += n
        val t = if (bi < beatsSec.size) beatsSec[bi] else totalSec
        if (t >= totalSec - 0.25) {
            cuts.add(totalSec)
            break
        }
        if (t > cuts.last()) cuts.add(t)
    }
    val m = cuts.size - 1
    val lo = (srcDurMs * 0.02).toLong()
    val hi = (srcDurMs * 0.96).toLong()
    var pool = anchorsMs.filter { it in lo..hi }.distinct().sorted()
    if (pool.size < 8) {
        val g = ArrayList<Long>()
        val cnt = 48
        for (i in 0 until cnt) g.add(lo + (hi - lo) * i / (cnt - 1))
        pool = g
    }
    val order = ArrayList<Int>()
    if (shuffle) {
        val idx = pool.indices.toMutableList()
        while (order.size < m) {
            idx.shuffle(rnd)
            order.addAll(idx)
        }
    } else {
        for (i in 0 until m) order.add(if (m <= 1) 0 else i * (pool.size - 1) / (m - 1))
    }
    val out = ArrayList<EditPiece>()
    for (i in 0 until m) {
        val t0 = cuts[i]
        val t1 = cuts[i + 1]
        val outSec = t1 - t0
        val srcLen = (outSec * speed * 1000.0).toLong()
        var s = pool[order[i]] + 200L
        if (s + srcLen > srcDurMs - 150L) s = max(0L, srcDurMs - 150L - srcLen)
        val beats = ArrayList<Long>()
        for (b in beatsSec) {
            if (b >= t0 - 0.001 && b < t1) beats.add(((b - t0).coerceAtLeast(0.0) * speed * 1000000.0).toLong())
        }
        out.add(EditPiece(s, s + srcLen, speed, (outSec * 1000000.0).toLong(), beats.toLongArray()))
    }
    return out
}
