package app.kliper

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.whispercpp.whisper.WhisperContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder

private val LINE = Regex("""\[(\d+):(\d+):(\d+)\.(\d+) --> (\d+):(\d+):(\d+)\.(\d+)\]: (.*)""")
private val BAD = listOf("Субтитры", "Редактор субтитров", "Корректор")

fun isHallucination(t: String): Boolean = BAD.any { t.contains(it) }

private fun toMs(h: String, m: String, s: String, x: String): Long =
    h.toLong() * 3600000L + m.toLong() * 60000L + s.toLong() * 1000L + x.toLong()

// Декодируем звук видео в 16 кГц моно и отдаём кусками по chunkSec секунд.
suspend fun decodeAudio(ctx: Context, uri: Uri, chunkSec: Int, onChunk: suspend (FloatArray, Float) -> Unit) {
    val ex = MediaExtractor()
    ex.setDataSource(ctx, uri, null)
    var fmt: MediaFormat? = null
    var track = -1
    for (i in 0 until ex.trackCount) {
        val f = ex.getTrackFormat(i)
        if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
            track = i
            fmt = f
            break
        }
    }
    if (track < 0 || fmt == null) {
        ex.release()
        return
    }
    ex.selectTrack(track)
    val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
    try {
        codec.configure(fmt, null, null, 0)
        codec.start()
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var step = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) / 16000.0
        val chunkN = chunkSec * 16000
        val buf = FloatArray(chunkN)
        var n = 0
        var chunkStart = 0f
        var nextOut = 0.0
        var idx = 0L
        var prev = 0f
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outDone = false
        while (!outDone) {
            currentCoroutineContext().ensureActive()
            if (!inputDone) {
                val ii = codec.dequeueInputBuffer(10000)
                if (ii >= 0) {
                    val ib = codec.getInputBuffer(ii)!!
                    val size = ex.readSampleData(ib, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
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
                        var sum = 0
                        for (c in 0 until ch) sum += sb.get().toInt()
                        val x = (sum / ch) / 32768f
                        while (nextOut <= idx) {
                            val frac = (nextOut - (idx - 1)).toFloat()
                            buf[n++] = prev + (x - prev) * frac
                            nextOut += step
                            if (n == chunkN) {
                                onChunk(buf.copyOf(), chunkStart)
                                chunkStart += chunkSec
                                n = 0
                            }
                        }
                        prev = x
                        idx++
                    }
                }
                codec.releaseOutputBuffer(oi, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true
            } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val of = codec.outputFormat
                ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                step = of.getInteger(MediaFormat.KEY_SAMPLE_RATE) / 16000.0
            }
        }
        if (n > 0) onChunk(buf.copyOf(n), chunkStart)
    } finally {
        try {
            codec.stop()
        } catch (e: Exception) {
        }
        codec.release()
        ex.release()
    }
}

// Промежуточный результат распознавания на телефоне. Первая строка «#N»: сколько секунд готово, дальше фразы.
// Если приложение закрылось на длинном видео, следующий запуск продолжает с этого места.
private fun partFile(ctx: Context, uri: Uri, durMs: Long): File =
    File(ctx.filesDir, "trpart_${uri.toString().hashCode()}_$durMs.txt")

private fun savePart(f: File, doneSec: Int, segs: List<Seg>) {
    try {
        val sb = StringBuilder()
        sb.append("#").append(doneSec).append("\n")
        for (x in segs) sb.append(x.startMs).append("|").append(x.endMs).append("|").append(x.text.replace("\n", " ")).append("\n")
        val tmp = File(f.path + ".tmp")
        tmp.writeText(sb.toString())
        tmp.renameTo(f)
    } catch (e: Exception) {
    }
}

private fun loadPart(f: File): Pair<Int, List<Seg>>? {
    try {
        if (!f.exists()) return null
        val lines = f.readLines()
        val head = lines.firstOrNull() ?: return null
        if (!head.startsWith("#")) return null
        val sec = head.substring(1).toIntOrNull() ?: return null
        val out = ArrayList<Seg>()
        for (l in lines.drop(1)) {
            val parts = l.split("|", limit = 3)
            if (parts.size < 3) continue
            val a = parts[0].toLongOrNull() ?: continue
            val b = parts[1].toLongOrNull() ?: continue
            out.add(Seg(a, b, parts[2]))
        }
        return Pair(sec, out)
    } catch (e: Exception) {
        return null
    }
}

suspend fun transcribe(ctx: Context, p: Project, uri: Uri) {
    val model = File(ctx.filesDir, "model.bin")
    val part = partFile(ctx, uri, p.durMs)
    val saved = loadPart(part)
    var resumeSec = 0
    p.segs.clear()
    if (saved != null && saved.first > 0) {
        resumeSec = saved.first
        p.segs.addAll(saved.second)
    }
    p.trProgress = if (resumeSec > 0 && p.durMs > 0L) (resumeSec * 1000f / p.durMs).coerceIn(0f, 1f) else 0f
    p.trStatus = if (resumeSec > 0) "Продолжаю с ${fmt(resumeSec * 1000L)}, загружаю модель…" else "Загружаю модель…"
    AppLog.info("распознавание", "на телефоне: " + p.name + ", " + fmt(p.durMs) + ", с " + resumeSec + " с, модель " + (model.length() / 1048576L) + " МБ, " + memLine(ctx))
    val w = WhisperContext.createContextFromFile(model.absolutePath)
    try {
        val totalSec = p.durMs / 1000f
        var chunkNo = 0
        decodeAudio(ctx, uri, 60) { chunk, startSec ->
            if (startSec + 0.5f < resumeSec) return@decodeAudio
            p.trStatus = "Распознаю: ${fmt((startSec * 1000).toLong())} из ${fmt(p.durMs)}"
            val text = w.transcribeData(chunk, true)
            val offMs = (startSec * 1000).toLong()
            for (line in text.lines()) {
                val m = LINE.find(line) ?: continue
                val g = m.groupValues
                val t = g[9].trim()
                if (t.isEmpty() || BAD.any { t.contains(it) }) continue
                p.segs.add(Seg(offMs + toMs(g[1], g[2], g[3], g[4]), offMs + toMs(g[5], g[6], g[7], g[8]), t))
            }
            val doneSec = startSec + chunk.size / 16000f
            p.trProgress = (doneSec / totalSec).coerceIn(0f, 1f)
            savePart(part, doneSec.toInt(), p.segs.toList())
            chunkNo++
            if (chunkNo % 5 == 0) AppLog.info("распознавание", "готово " + fmt((doneSec * 1000).toLong()) + " из " + fmt(p.durMs) + ", " + memLine(ctx))
        }
        saveTranscript(ctx, p, uri)
        part.delete()
        p.trStatus = "Готово: фраз ${p.segs.size}"
        AppLog.info("распознавание", "на телефоне готово: фраз " + p.segs.size)
    } finally {
        withContext(NonCancellable) { w.release() }
    }
}

private fun trFile(ctx: Context, uri: Uri, durMs: Long): File =
    File(ctx.filesDir, "tr_${uri.toString().hashCode()}_$durMs.txt")

fun saveTranscript(ctx: Context, p: Project, uri: Uri? = p.uri) {
    val u = uri ?: return
    try {
        val rows = ArrayList<Pair<Long, String>>()
        for (x in p.segs) rows.add(Pair(x.startMs, "${x.startMs}|${x.endMs}|${x.g + (if (x.other) 10 else 0)}|${x.text.replace("\n", " ")}"))
        for (x in p.hidden) rows.add(Pair(x.startMs, "${x.startMs}|${x.endMs}|${x.g + 10}|${x.text.replace("\n", " ")}"))
        trFile(ctx, u, p.durMs).writeText(rows.sortedBy { it.first }.joinToString("\n") { it.second })
    } catch (e: Exception) {
    }
}

// Включает или выключает скрытие чужих голосов в субтитрах.
fun applyMainFilter(ctx: Context, p: Project) {
    if (p.mainOnly) {
        val move = p.segs.filter { it.other }
        if (move.isNotEmpty()) {
            p.segs.removeAll(move)
            p.hidden.addAll(move)
        }
    } else if (p.hidden.isNotEmpty()) {
        p.segs.addAll(p.hidden)
        p.hidden.clear()
        p.segs.sortBy { it.startMs }
    }
    saveTranscript(ctx, p)
}

fun loadTranscript(ctx: Context, p: Project, uri: Uri) {
    p.trJob?.cancel()
    p.transcribing = false
    p.segs.clear()
    p.hidden.clear()
    val f = trFile(ctx, uri, p.durMs)
    if (!f.exists()) return
    for (line in f.readLines()) {
        val parts = line.split("|", limit = 4)
        val a = parts.getOrNull(0)?.toLongOrNull()
        val b = parts.getOrNull(1)?.toLongOrNull()
        if (a == null || b == null) continue
        if (parts.size == 4 && parts[2] in listOf("0", "1", "2", "10", "11", "12")) {
            val v = parts[2].toInt()
            val sg = Seg(a, b, parts[3], v % 10)
            sg.other = v >= 10
            if (sg.other && p.mainOnly) p.hidden.add(sg) else p.segs.add(sg)
        } else if (parts.size >= 3) {
            p.segs.add(Seg(a, b, line.split("|", limit = 3)[2]))
        }
    }
}

private val SRT_TIME = Regex("""(\d+):(\d+):(\d+)[,.](\d+)\s*-->\s*(\d+):(\d+):(\d+)[,.](\d+)""")

fun importSrt(ctx: Context, p: Project, uri: Uri) {
    val raw = try {
        ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
    } catch (e: Exception) {
        null
    }
    if (raw == null) {
        p.trStatus = "Ошибка: не смог прочитать файл"
        return
    }
    val blocks = raw.replace("\r\n", "\n").replace("\r", "\n").split(Regex("\n\\s*\n"))
    val list = mutableListOf<Seg>()
    for (b in blocks) {
        val lines = b.lines().filter { it.isNotBlank() }
        val ti = lines.indexOfFirst { it.contains("-->") }
        if (ti < 0) continue
        val m = SRT_TIME.find(lines[ti]) ?: continue
        val g = m.groupValues
        val text = lines.drop(ti + 1).joinToString(" ").replace(Regex("<[^>]*>"), "").trim()
        if (text.isEmpty()) continue
        list.add(Seg(toMs(g[1], g[2], g[3], g[4]), toMs(g[5], g[6], g[7], g[8]), text))
    }
    if (list.isEmpty()) {
        p.trStatus = "Ошибка: в файле не нашёл субтитров"
        return
    }
    p.segs.clear()
    p.segs.addAll(list)
    p.trStatus = "Загружено из файла."
    saveTranscript(ctx, p)
}

fun loadDict(ctx: Context): String {
    val f = File(ctx.filesDir, "dict.txt")
    return if (f.exists()) f.readText() else ""
}

fun applyDict(ctx: Context, p: Project) {
    try {
        File(ctx.filesDir, "dict.txt").writeText(p.dict)
    } catch (e: Exception) {
    }
    for (line in p.dict.lines()) {
        val i = line.indexOf('=')
        if (i <= 0) continue
        val from = line.substring(0, i).trim()
        val to = line.substring(i + 1).trim()
        if (from.isEmpty()) continue
        for (s in p.segs) s.text = s.text.replace(from, to, ignoreCase = true)
    }
    saveTranscript(ctx, p)
}

fun importModel(ctx: Context, p: Project, uri: Uri) {
    val app = ctx.applicationContext
    p.modelStatus = "Копирую модель, подожди…"
    AppState.io.launch {
        try {
            val tmp = File(app.filesDir, "model.tmp")
            app.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out -> input.copyTo(out) }
            }
            if (tmp.length() < 30_000_000L) {
                tmp.delete()
                p.modelStatus = "Файл слишком маленький, это не модель Whisper."
            } else {
                tmp.renameTo(File(app.filesDir, "model.bin"))
                clearPartials(app)
                p.modelReady = true
                p.modelStatus = "Модель готова."
            }
        } catch (e: Exception) {
            p.modelStatus = "Не удалось скопировать модель: ${e.message}"
        }
    }
}
