package app.kliper

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

private const val THRESHOLD = 22

private fun sample(r: MediaMetadataRetriever, tMs: Long): IntArray? {
    return try {
        val bmp = r.getScaledFrameAtTime(tMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 32, 18) ?: return null
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        bmp.recycle()
        IntArray(px.size) { i ->
            val c = px[i]
            (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        }
    } catch (e: Exception) {
        null
    }
}

private fun diff(a: IntArray, b: IntArray): Int {
    if (a.size != b.size || a.isEmpty()) return 0
    var s = 0L
    for (i in a.indices) s += abs(a[i] - b[i])
    return (s / a.size).toInt()
}

private class Frames(val times: LongArray, val sizes: IntArray, val sync: BooleanArray)

// Быстро читаем из файла список кадров: время, размер, ключевой или нет. Видео при этом не декодируется.
private fun readFrames(ctx: Context, uri: Uri): Frames? {
    val ex = MediaExtractor()
    try {
        ex.setDataSource(ctx, uri, null)
        var track = -1
        for (i in 0 until ex.trackCount) {
            if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
                track = i
                break
            }
        }
        if (track < 0) return null
        ex.selectTrack(track)
        val t = ArrayList<Long>()
        val s = ArrayList<Int>()
        val k = ArrayList<Boolean>()
        while (true) {
            val ts = ex.sampleTime
            if (ts < 0) break
            t.add(ts / 1000)
            s.add(ex.sampleSize.toInt())
            k.add((ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0)
            if (!ex.advance()) break
        }
        return Frames(t.toLongArray(), s.toIntArray(), k.toBooleanArray())
    } catch (e: Exception) {
        return null
    } finally {
        ex.release()
    }
}

// Если смена сцены случилась внутри группы кадров, ищем огромный кадр: именно так кодер рисует новую сцену.
private fun refine(fr: Frames, from: Int, to: Int, fallback: Long): Long {
    var sum = 0L
    var cnt = 0
    for (j in from + 1 until to) if (!fr.sync[j]) {
        sum += fr.sizes[j]
        cnt++
    }
    if (cnt < 4) return fallback
    val mean = sum.toDouble() / cnt
    var best = -1
    var bestSize = 0
    for (j in from + 1 until to) if (!fr.sync[j] && fr.sizes[j] > bestSize) {
        best = j
        bestSize = fr.sizes[j]
    }
    return if (best >= 0 && bestSize > mean * 3.5) fr.times[best] else fallback
}

suspend fun detectScenes(ctx: Context, uri: Uri, durMs: Long, onProgress: (Float) -> Unit): List<Long> = coroutineScope {
    val fr = withContext(Dispatchers.IO) { readFrames(ctx, uri) } ?: return@coroutineScope emptyList<Long>()
    onProgress(0.05f)
    var keys = fr.times.indices.filter { fr.sync[it] }
    if (keys.size > 2500) {
        val stepK = keys.size / 2500 + 1
        keys = keys.filterIndexed { i, _ -> i % stepK == 0 }
    }
    if (keys.size < 2) return@coroutineScope emptyList<Long>()
    val thumbs = arrayOfNulls<IntArray>(keys.size)
    val done = AtomicInteger(0)
    val workers = 4
    (0 until workers).map { w ->
        async(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(ctx, uri)
                var i = w
                while (i < keys.size) {
                    ensureActive()
                    thumbs[i] = sample(r, fr.times[keys[i]])
                    onProgress(0.05f + 0.9f * done.incrementAndGet() / keys.size)
                    i += workers
                }
            } finally {
                r.release()
            }
        }
    }.awaitAll()
    val cuts = mutableListOf<Long>()
    for (i in 1 until keys.size) {
        val a = thumbs[i - 1]
        val b = thumbs[i]
        if (a == null || b == null || diff(a, b) <= THRESHOLD) continue
        cuts.add(refine(fr, keys[i - 1], keys[i], fr.times[keys[i]]))
    }
    onProgress(1f)
    cuts.sorted()
}

private fun cacheFile(ctx: Context, uri: Uri, durMs: Long): java.io.File =
    java.io.File(ctx.filesDir, "scan_${uri.toString().hashCode()}_${durMs}_k$THRESHOLD.txt")

fun loadCuts(ctx: Context, uri: Uri, durMs: Long): List<Long>? {
    val f = cacheFile(ctx, uri, durMs)
    return if (f.exists()) f.readLines().mapNotNull { it.toLongOrNull() } else null
}

fun saveCuts(ctx: Context, uri: Uri, durMs: Long, cuts: List<Long>) {
    try {
        cacheFile(ctx, uri, durMs).writeText(cuts.joinToString("\n"))
    } catch (e: Exception) {
    }
}

fun beginScan(ctx: Context, p: Project, uri: Uri) {
    p.scanJob?.cancel()
    p.scanGen++
    p.cuts = emptyList()
    p.scanProgress = 0f
    val cached = if (p.durMs > 0L) loadCuts(ctx, uri, p.durMs) else null
    when {
        p.durMs <= 0L -> p.scanning = false
        cached != null -> {
            p.cuts = cached
            p.scanning = false
        }
        else -> {
            p.scanning = true
            startWork(ctx, "scan")
        }
    }
}

fun planClips(durMs: Long, lenMs: Long, cuts: List<Long>, ends: List<Long>): List<Pair<Long, Long>> {
    val out = mutableListOf<Pair<Long, Long>>()
    val cand = if (ends.isNotEmpty()) ends.map { it + 150 } else cuts
    var start = 0L
    while (start < durMs) {
        val target = start + lenMs
        if (durMs - target < lenMs / 4) {
            out.add(start to durMs)
            break
        }
        val lo = start + lenMs * 6 / 10
        val hi = start + lenMs * 5 / 4
        val pick = cand.filter { it in lo..hi }
            .minByOrNull { c -> abs(c - target) - (if (cuts.any { abs(it - c) <= 1500L }) 4000L else 0L) }
            ?: cuts.filter { it in lo..hi }.minByOrNull { abs(it - target) }
            ?: target
        out.add(start to pick)
        start = pick
    }
    return out
}
