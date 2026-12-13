package app.kliper

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

class Rate(val score: Int, val why: String, val title: String, val byAi: Boolean, val best: Pair<Long, Long>? = null, val role: String = "")

private const val BASE = "https://api.groq.com/openai/v1"
private const val LLM = "openai/gpt-oss-120b"
private const val ASR = "whisper-large-v3"

fun getKey(ctx: Context): String = ctx.getSharedPreferences("kliper", 0).getString("groq", "") ?: ""

fun getGeminiKey(ctx: Context): String = ctx.getSharedPreferences("kliper", 0).getString("gemini", "") ?: ""

fun setGeminiKey(ctx: Context, k: String) {
    ctx.getSharedPreferences("kliper", 0).edit().putString("gemini", k.trim()).apply()
}
fun setKey(ctx: Context, k: String) {
    ctx.getSharedPreferences("kliper", 0).edit().putString("groq", k.trim()).apply()
}

fun saveHint(ctx: Context, text: String) {
    try {
        java.io.File(ctx.filesDir, "dict.txt").writeText(text)
    } catch (e: Exception) {
    }
}

private fun post(url: String, key: String, contentType: String, body: ByteArray, auth: Boolean = true): String {
    var attempt = 0
    while (true) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 30000
            c.readTimeout = 240000
            c.doOutput = true
            if (auth) c.setRequestProperty("Authorization", "Bearer ${key.trim()}")
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("Content-Type", contentType)
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            if (code == 200) return c.inputStream.bufferedReader().use { it.readText() }
            val err = c.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code == 401) throw Exception("ключ не подошёл (401). Проверь, что вставил его целиком.")
            if (code == 403) throw Exception("Groq не пустил запрос (403). Чаще всего это блокировка по стране или IP: включи VPN с выходом не из России и повтори. Если VPN уже включён, смени страну выхода или создай новый ключ.")
            if (code == 429 && attempt < 6) {
                val wait = c.getHeaderField("retry-after")?.toDoubleOrNull() ?: 10.0
                attempt++
                Thread.sleep((wait * 1000).toLong().coerceIn(3000L, 60000L))
                continue
            }
            throw Exception("сервер ответил $code: ${err.take(160)}")
        } finally {
            c.disconnect()
        }
    }
}

private fun wavBytes(samples: FloatArray): ByteArray {
    val n = samples.size
    val bb = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
    bb.put("RIFF".toByteArray())
    bb.putInt(36 + n * 2)
    bb.put("WAVE".toByteArray())
    bb.put("fmt ".toByteArray())
    bb.putInt(16)
    bb.putShort(1.toShort())
    bb.putShort(1.toShort())
    bb.putInt(16000)
    bb.putInt(32000)
    bb.putShort(2.toShort())
    bb.putShort(16.toShort())
    bb.put("data".toByteArray())
    bb.putInt(n * 2)
    for (x in samples) bb.putShort((x.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
    return bb.array()
}

private fun multipart(boundary: String, fields: List<Pair<String, String>>, file: ByteArray, fileName: String = "audio.wav", mime: String = "audio/wav"): ByteArray {
    val out = ByteArrayOutputStream()
    fun w(s: String) = out.write(s.toByteArray(Charsets.UTF_8))
    for ((k, v) in fields) w("--$boundary\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n$v\r\n")
    w("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$fileName\"\r\nContent-Type: $mime\r\n\r\n")
    out.write(file)
    w("\r\n--$boundary--\r\n")
    return out.toByteArray()
}

fun chat(key: String, system: String, user: String, temp: Double = 0.2, effort: String = "low"): String {
    val body = JSONObject()
        .put("model", LLM)
        .put("temperature", temp)
        .put("reasoning_effort", effort)
        .put("response_format", JSONObject().put("type", "json_object"))
        .put(
            "messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", user))
        )
    val resp = post("$BASE/chat/completions", key, "application/json", body.toString().toByteArray(Charsets.UTF_8))
    return JSONObject(resp).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
}

private const val IDEAS_PROMPT = """Ты помощник автора коротких вертикальных клипов (TikTok, Reels, Shorts) по аниме, манге, сериалам, фильмам и стримам. Отвечай по-русски, коротко и по делу, без markdown: без звёздочек, решёток и таблиц, только абзацы и нумерованный список. Когда советуешь произведение, пиши: название (русское и оригинальное), год, жанр, одной фразой чем оно цепляет или почему мало известно, примерную оценку (пиши «около», сайт не придумывай), какие серии или главы лучше всего подходят для клипов и какие именно сцены в них стоит взять. Не выдумывай: если не уверен в названии, номере серии или оценке, прямо напиши, что это надо проверить. Лучше меньше вариантов, но настоящих. Если вопрос не про клипы, всё равно отвечай кратко и возвращай разговор к тому, что можно снять. Ответ строго в формате JSON: {"answer":"текст ответа"}"""

// Свободный вопрос ИИ-помощнику: идеи, что снимать. history хранит прошлые пары вопрос и ответ для уточнений.
fun aiAsk(key: String, question: String, history: List<Pair<String, String>>): String {
    val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", IDEAS_PROMPT))
    for ((q, a) in history.takeLast(3)) {
        msgs.put(JSONObject().put("role", "user").put("content", q.take(600)))
        msgs.put(JSONObject().put("role", "assistant").put("content", JSONObject().put("answer", a.take(1500)).toString()))
    }
    msgs.put(JSONObject().put("role", "user").put("content", question.take(800)))
    val body = JSONObject()
        .put("model", LLM)
        .put("temperature", 0.6)
        .put("reasoning_effort", "medium")
        .put("response_format", JSONObject().put("type", "json_object"))
        .put("messages", msgs)
    val resp = post("$BASE/chat/completions", key, "application/json", body.toString().toByteArray(Charsets.UTF_8))
    val content = JSONObject(resp).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
    return JSONObject(content).optString("answer", "").trim()
}

private const val TURBO = "whisper-large-v3-turbo"

private class W(val s: Long, val e: Long, val t: String)

private class Piece(val s: Long, val e: Long, val t: String)

private class Raw(val start: Long, val end: Long, val text: String, val nsp: Double, val lp: Double) {
    var g: Int = 0
    var words: List<W> = emptyList()
    var vec: FloatArray? = null
}

private fun good(r: Raw): Boolean = r.text.isNotEmpty() && !isHallucination(r.text) && r.nsp < 0.9

private fun dedupe(list: List<Raw>): List<Raw> {
    val out = ArrayList<Raw>()
    var run = 0
    for (r in list) {
        if (out.isNotEmpty() && out.last().text == r.text) run++ else run = 0
        if (run < 2) out.add(r)
    }
    return out
}

// Тихие диалоги поднимаем по громкости, чтобы модель их не пропускала.
private fun normalize(a: FloatArray) {
    var peak = 0f
    for (x in a) {
        val v = kotlin.math.abs(x)
        if (v > peak) peak = v
    }
    if (peak in 0.001f..0.6f) {
        val g = minOf(0.9f / peak, 6f)
        for (i in a.indices) a[i] *= g
    }
}

// Отправляет сжатый звук (если он есть), а при отказе сервера повторяет с обычным WAV.
private fun asrSmart(key: String, model: String, chunk: FloatArray, packed: ByteArray?, hint: String, offMs: Long): List<Raw> {
    if (packed != null) {
        try {
            return asr(key, model, packed, hint, offMs, "audio.ogg", "audio/ogg")
        } catch (e: Exception) {
            val m = e.message ?: ""
            if (!(m.contains("400") || m.contains("415") || m.contains("422"))) throw e
        }
    }
    return asr(key, model, wavBytes(chunk), hint, offMs)
}

private fun asr(key: String, model: String, wav: ByteArray, hint: String, offMs: Long, fileName: String = "audio.wav", mime: String = "audio/wav"): List<Raw> {
    fun call(withWords: Boolean): String {
        val fields = ArrayList<Pair<String, String>>()
        fields.add(Pair("model", model))
        fields.add(Pair("language", "ru"))
        fields.add(Pair("response_format", "verbose_json"))
        fields.add(Pair("temperature", "0"))
        if (withWords) {
            fields.add(Pair("timestamp_granularities[]", "word"))
            fields.add(Pair("timestamp_granularities[]", "segment"))
        }
        if (hint.isNotBlank()) fields.add(Pair("prompt", "Имена и названия: ${hint.replace("\n", ", ").take(400)}"))
        val boundary = "kliper" + System.nanoTime()
        return post("$BASE/audio/transcriptions", key, "multipart/form-data; boundary=$boundary", multipart(boundary, fields, wav, fileName, mime))
    }
    // Метки времени каждого слова точнее, чем у целых фраз. Если сервер их не принял, берём обычный ответ.
    val json = try {
        call(true)
    } catch (e: Exception) {
        val m = e.message ?: ""
        if (m.contains("сервер ответил 400") || m.contains("сервер ответил 422")) call(false) else throw e
    }
    val root = JSONObject(json)
    val arr = root.optJSONArray("segments") ?: return emptyList()
    val ws = ArrayList<W>()
    val wa = root.optJSONArray("words")
    if (wa != null) {
        for (i in 0 until wa.length()) {
            val o = wa.getJSONObject(i)
            ws.add(W(offMs + (o.getDouble("start") * 1000).toLong(), offMs + (o.getDouble("end") * 1000).toLong(), o.optString("word", "").trim()))
        }
    }
    val out = ArrayList<Raw>()
    for (i in 0 until arr.length()) {
        val o = arr.getJSONObject(i)
        val r = Raw(
            offMs + (o.getDouble("start") * 1000).toLong(),
            offMs + (o.getDouble("end") * 1000).toLong(),
            o.optString("text", "").trim(),
            o.optDouble("no_speech_prob", 0.0),
            o.optDouble("avg_logprob", 0.0)
        )
        r.words = ws.filter { val mid = (it.s + it.e) / 2; mid >= r.start - 80 && mid <= r.end + 80 }
        out.add(r)
    }
    return out
}

private fun normWord(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }

// Режет длинную фразу на короткие по меткам времени слов, чтобы субтитры совпадали с речью.
private fun splitRaw(r: Raw): List<Piece> {
    val ws = r.words
    val tokens = r.text.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (ws.isEmpty() || tokens.isEmpty()) return listOf(Piece(r.start, r.end, r.text))
    val n = tokens.size
    val st = LongArray(n) { -1L }
    val en = LongArray(n)
    var wi = 0
    var matched = 0
    for (ti in 0 until n) {
        val tn = normWord(tokens[ti])
        if (tn.isEmpty()) continue
        var k = wi
        while (k < ws.size && k <= wi + 3) {
            if (normWord(ws[k].t) == tn) {
                st[ti] = ws[k].s
                en[ti] = ws[k].e
                wi = k + 1
                matched++
                break
            }
            k++
        }
    }
    // Слишком мало совпало: оставляем фразу целой, но берём границы по первому и последнему слову.
    if (matched < n * 0.7) return listOf(Piece(ws.first().s, maxOf(ws.last().e, ws.first().s + 300L), r.text))
    var i = 0
    while (i < n) {
        if (st[i] >= 0L) {
            i++
            continue
        }
        var j = i
        while (j < n && st[j] < 0L) j++
        val lo = if (i > 0) en[i - 1] else ws.first().s
        val hi = maxOf(if (j < n) st[j] else ws.last().e, lo)
        val cnt = j - i
        for (k in 0 until cnt) {
            st[i + k] = lo + (hi - lo) * k / cnt
            en[i + k] = lo + (hi - lo) * (k + 1) / cnt
        }
        i = j
    }
    val out = ArrayList<Piece>()
    var from = 0
    for (x in 0 until n) {
        val len = x - from + 1
        val chars = tokens.subList(from, x + 1).sumOf { it.length + 1 }
        val last = tokens[x].last()
        val gap = if (x + 1 < n) st[x + 1] - en[x] else 0L
        val cut = x == n - 1 ||
            (last == '.' || last == '!' || last == '?' || last == '…') && len >= 2 ||
            (last == ',' || last == ';' || last == ':' || last == '—') && len >= 5 ||
            gap > 700L && len >= 2 ||
            len >= 8 || chars >= 44
        if (cut) {
            out.add(Piece(st[from], maxOf(en[x], st[from] + 250L), tokens.subList(from, x + 1).joinToString(" ")))
            from = x + 1
        }
    }
    return out
}

// Громкость речи в клипе относительно обычной по всей записи: подсказка ИИ про крик, смех и азарт.
fun loudTag(p: Project, c: Pair<Long, Long>): String {
    val l = p.loud
    if (l.size < 20) return ""
    val base = l.filter { it > 0.001f }.sorted()
    if (base.isEmpty()) return ""
    val med = base[base.size / 2]
    val a = (c.first / 1000L).toInt().coerceIn(0, l.size - 1)
    val b = (c.second / 1000L).toInt().coerceIn(a + 1, l.size)
    val vals = l.slice(a until b).sorted()
    val p90 = vals[(vals.size * 0.9f).toInt().coerceIn(0, vals.size - 1)]
    return "(громкость речи x" + String.format(java.util.Locale.US, "%.1f", p90 / med) + " от обычной) "
}

// Быстрое распознавание: большая модель Whisper на сервере Groq.
// Режим 2: вторая модель добирает фразы там, где первая промолчала.
suspend fun cloudTranscribe(ctx: Context, p: Project, uri: Uri) {
    val key = p.groqKey
    val mode = p.asrMode
    val loud = ArrayList<Float>()
    p.segs.clear()
    p.hidden.clear()
    p.trProgress = 0f
    val totalSec = p.durMs / 1000f
    p.aiStatus = "Распознаю через ИИ: ${fmt(0L)} из ${fmt(p.durMs)}"
    AppLog.info("распознавание", "через ИИ: " + p.name + ", " + fmt(p.durMs) + ", " + memLine(ctx))
    // Куски по 120 с уходят на распознавание параллельно (до 3 сразу), пока декодируется следующий.
    val gate = Semaphore(3)
    val finished = AtomicInteger(0)
    val results = coroutineScope {
        val jobs = ArrayList<Deferred<Pair<List<Raw>, List<Raw>>>>()
        decodeAudio(ctx, uri, 120) { chunk, startSec ->
            var sp = 0
            while (sp + 16000 <= chunk.size) {
                var e = 0.0
                var q = sp
                while (q < sp + 16000) {
                    e += chunk[q] * chunk[q]
                    q += 4
                }
                loud.add(Math.sqrt(e / 4000.0).toFloat())
                sp += 16000
            }
            gate.acquire()
            jobs.add(async(Dispatchers.Default) {
                try {
                    normalize(chunk)
                    val packed = if (p.packAudio) packOpus(chunk, ctx.cacheDir) else null
                    val off = (startSec * 1000).toLong()
                    val first = if (mode == 1) TURBO else ASR
                    val r1 = withContext(Dispatchers.IO) { asrSmart(key, first, chunk, packed, p.dict, off) }
                    for (r in r1) {
                        val a0 = ((r.start - off) * 16).toInt()
                        val a1 = ((r.end - off) * 16).toInt()
                        r.g = guessGender(chunk, a0, a1)
                        r.vec = voiceVec(chunk, a0, a1)
                    }
                    var r2: List<Raw> = emptyList()
                    if (mode == 2) {
                        r2 = withContext(Dispatchers.IO) { asrSmart(key, TURBO, chunk, packed, p.dict, off) }
                        for (r in r2) {
                            val a0 = ((r.start - off) * 16).toInt()
                            val a1 = ((r.end - off) * 16).toInt()
                            r.g = guessGender(chunk, a0, a1)
                            r.vec = voiceVec(chunk, a0, a1)
                        }
                    }
                    val n = finished.incrementAndGet()
                    if (n % 5 == 0) AppLog.info("распознавание", "через ИИ готово кусков: " + n)
                    p.aiStatus = "Распознаю через ИИ: ${fmt(minOf(n * 120_000L, p.durMs))} из ${fmt(p.durMs)}"
                    p.trProgress = (n * 120f / totalSec).coerceIn(0f, 0.6f)
                    Pair(r1, r2)
                } finally {
                    gate.release()
                }
            })
        }
        jobs.awaitAll()
    }
    val primary = ArrayList<Raw>()
    val extra = ArrayList<Raw>()
    for ((a1, b1) in results) {
        primary.addAll(a1)
        extra.addAll(b1)
    }
    p.loud = loud.toFloatArray()
    val base = dedupe(primary.filter { good(it) }.sortedBy { it.start })
    val all = ArrayList<Raw>(base)
    if (mode == 2) {
        for (e in dedupe(extra.filter { good(it) && it.nsp < 0.5 && it.lp > -1.0 }.sortedBy { it.start })) {
            val len = (e.end - e.start).coerceAtLeast(1L)
            val covered = base.sumOf { b -> maxOf(0L, minOf(b.end, e.end) - maxOf(b.start, e.start)) }
            if (covered < len * 0.4) all.add(e)
        }
    }
    val ordered = all.sortedBy { it.start }
    // Какие фразы сказаны не основным голосом (игра, озвучка доната, чужие ролики).
    val flags = otherFlags(ordered.map { VP(it.end - it.start, it.vec) })
    for ((idx, r) in ordered.withIndex()) {
        for (pc in splitRaw(r)) {
            val sg = Seg(pc.s, pc.e, pc.t, r.g)
            sg.other = flags[idx]
            if (sg.other && p.mainOnly) p.hidden.add(sg) else p.segs.add(sg)
        }
    }
    saveTranscript(ctx, p, uri)
}

// Тип материала: 0 определить самому, 1 аниме, 2 стрим, 3 обычное видео. Добавляется к промптам ИИ.
private const val EXPERT = "Ты разбираешься во всех сферах: игры и киберспорт, аниме и кино, музыка, технологии, наука, финансы, спорт, кулинария, политика, интернет-культура. Ты понимаешь, что происходит, даже если это не названо прямо, и опираешься на эти знания, чтобы понять, что в материале важно. "

fun kindRules(kind: Int): String = EXPERT + when (kind) {
    1 -> "ТИП МАТЕРИАЛА: аниме. Сюжет несёт диалог. Сильные моменты: признание, ссора, предательство, шутка, шок, поворот, затишье перед боем, потеря или победа. Имена героев пиши везде одинаково."
    2 -> "ТИП МАТЕРИАЛА: стрим (игры и общение с чатом). Речь живая: сленг, междометия, мат и обрывки фраз это норма, не превращай их в литературный язык. Сильные моменты: яркая реакция стримера, неожиданный поворот в игре, победа или фейл, смешная история, спор, ответ на донат или чат, эмоциональный срыв. Слабые: долгое молчание, настройка, чтение чата без реакции, повторы, ожидание. Клип должен быть понятен без просмотра всего стрима. Игровой сленг и события: клатч, эйс, фраг, хедшот, ваншот, вайп, тильт, рейдж, фейл, имба, нерф, билд, донат, саб, рейд, чат. В записи могут звучать посторонние голоса (игра, озвучка доната, чужие ролики): важна речь основного говорящего."
    3 -> "ТИП МАТЕРИАЛА: обычное видео (влог, обзор, интервью, фильм, сериал, лекция). Сильные моменты: законченная мысль, неожиданный факт, история с развязкой, сильная цитата, смешная или эмоциональная сцена, чёткий вывод. Слабые: долгое вступление, реклама, повторы, вода."
    else -> "ТИП МАТЕРИАЛА: определи сам по репликам: аниме или мультсериал, стрим (обращения к чату, игровые реакции, донаты), влог или обычное видео, фильм или сериал, интервью. Дальше действуй по правилам этого типа. В аниме важны сюжет и эмоции героев. В стриме важны живые реакции и неожиданные игровые моменты, а речь не надо причёсывать. В обычном видео важны законченная мысль, польза и интерес."
}

private val CORRECT_PROMPT = """Ты опытный редактор русских субтитров к видео: аниме, стримы, влоги, фильмы. Текст получен автоматическим распознаванием речи и содержит ошибки. Для каждой строки указан пол говорящего, определённый по голосу: м, ж или ?. Правила. 1) Исправляй только явные ошибки распознавания: несуществующие или не подходящие по смыслу слова (подбирай слово, близкое по звучанию и подходящее по контексту), слипшиеся или разорванные слова, лишние повторы, орфографию и пунктуацию. 2) Согласуй формы глаголов, прилагательных и причастий с полом говорящего: для ж пиши «я пошла», «я рада», «она сказала», для м пиши «я пошёл», «я рад», «он сказал». Для ? оставляй форму как в оригинале. 3) Сохраняй манеру речи говорящего: сленг, разговорные слова, междометия, мат и шутки не заменяй и не вычёркивай, не делай речь литературной. 4) Не меняй смысл, не добавляй факты, не объединяй и не разделяй строки, не переводи, заметно не сокращай и не удлиняй. 5) Строки-контекст не возвращай. 6) Если не уверен, оставь строку как есть. 7) Используй блок КОНТЕКСТ СЕРИИ и соседние реплики, чтобы понять тему, правильно писать имена, названия игр, ники и определить пол. Имена и названия из подсказки пиши так, как в подсказке. Ответ строго в формате JSON: {"lines":[{"n":1,"t":"текст"}]} для всех исправляемых строк."""

private fun genderMark(g: Int): String = when (g) { 1 -> "м"; 2 -> "ж"; else -> "?" }

suspend fun aiCorrect(ctx: Context, p: Project) {
    correctSegs(ctx, p, p.segs.indices.toList(), true)
}

// Исправляет текст только у фраз внутри выбранных клипов: экономит токены Groq на длинных видео.
suspend fun aiCorrectRanges(ctx: Context, p: Project, ranges: List<Pair<Long, Long>>) {
    val idx = p.segs.indices.filter { i ->
        val sg = p.segs[i]
        ranges.any { sg.endMs > it.first && sg.startMs < it.second }
    }
    if (idx.isNotEmpty()) correctSegs(ctx, p, idx, false)
}

private suspend fun correctSegs(ctx: Context, p: Project, idx: List<Int>, full: Boolean) {
    val key = p.groqKey
    val segs = p.segs.toList()
    val batch = 70
    val chunks = idx.chunked(batch)
    // Пачки строк исправляются параллельно (по 2). Если одна пачка не прошла, остальные не страдают.
    val gate = Semaphore(2)
    val finished = AtomicInteger(0)
    val failed = AtomicInteger(0)
    coroutineScope {
        for (ids in chunks) {
            gate.acquire()
            launch {
                try {
                    val part = ids.map { segs[it] }
                    val sb = StringBuilder(ctxLine(p))
                    if (p.dict.isNotBlank()) sb.append("Подсказка (имена, названия): ${p.dict.replace("\n", ", ")}\n\n")
                    val before = segs.subList(maxOf(0, ids.first() - 4), ids.first())
                    if (before.isNotEmpty()) {
                        sb.append("ПРЕДЫДУЩИЕ РЕПЛИКИ (контекст, не возвращать):\n")
                        for (s in before) sb.append(s.text).append('\n')
                        sb.append('\n')
                    }
                    sb.append("ИСПРАВЬ ЭТИ СТРОКИ (номер|пол|текст):\n")
                    part.forEachIndexed { j, s -> sb.append("${j + 1}|${genderMark(s.g)}|${s.text}\n") }
                    val after = segs.subList(minOf(segs.size, ids.last() + 1), minOf(segs.size, ids.last() + 4))
                    if (after.isNotEmpty()) {
                        sb.append("\nСЛЕДУЮЩИЕ РЕПЛИКИ (контекст, не возвращать):\n")
                        for (s in after) sb.append(s.text).append('\n')
                    }
                    val content = withContext(Dispatchers.IO) { chat(key, CORRECT_PROMPT + "\n\n" + kindRules(p.kind), sb.toString(), 0.1) }
                    val arr = JSONObject(content).getJSONArray("lines")
                    for (k in 0 until arr.length()) {
                        val o = arr.getJSONObject(k)
                        val n = o.optInt("n", -1)
                        val t = o.optString("t", "").trim()
                        if (n in 1..part.size && t.isNotEmpty()) {
                            val old = part[n - 1].text
                            if (t.length <= old.length * 2 + 10 && t.length * 2 + 10 >= old.length) part[n - 1].text = t
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val m = e.message ?: ""
                    if (m.contains("401") || m.contains("403")) throw e
                    failed.incrementAndGet()
                } finally {
                    gate.release()
                    val n = finished.incrementAndGet()
                    if (full) {
                        p.aiStatus = "ИИ исправляет текст: ${minOf(n * batch, idx.size)} из ${idx.size}"
                        p.trProgress = 0.6f + 0.4f * n / chunks.size
                    }
                }
            }
        }
    }
    if (chunks.isNotEmpty() && failed.get() == chunks.size) throw Exception("не удалось исправить текст: проверь интернет и VPN")
    saveTranscript(ctx, p)
    if (full) {
        p.trProgress = 1f
        p.aiStatus = if (failed.get() > 0) "Готово: фраз ${p.segs.size}. Часть текста не исправлена (пачек с ошибкой: ${failed.get()} из ${chunks.size}), можно повторить." else "Готово: фраз ${p.segs.size}, текст исправлен ИИ."
    }
}

// Пол говорящего по высоте голоса: 1 мужской, 2 женский, 0 неясно. Звук 16 кГц, моно.
fun guessGender(a: FloatArray, fromSample: Int, toSample: Int): Int {
    val s0 = fromSample.coerceIn(0, a.size)
    val s1 = toSample.coerceIn(s0, a.size)
    if (s1 - s0 < 3200) return 0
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
    if (f0s.size < 3) return 0
    f0s.sort()
    val med = f0s[f0s.size / 2]
    return when {
        med < 150f -> 1
        med > 180f -> 2
        else -> 0
    }
}

private val MUSIC_PROMPT = """Ты музыкальный редактор коротких TikTok-роликов про мангу и аниме. По названию, жанрам и тексту озвучки выбери один стиль фоновой музыки из списка: calm (спокойная, уютная), sad (грустная, лиричная), tense (тревожная, напряжённая), opening (энергичная, яркая, как заставка аниме), epic (эпичная, торжественная, героика), lofi (расслабленная, повседневность, школа), romantic (нежная, романтика), dark (мрачная, хоррор, триллер), comic (весёлая, комедия), action (быстрая, бои, драйв), synthwave (киберпанк, будущее, неон), piano (камерная, трогательная драма), mystic (таинственная, мистика, детектив). Ответ строго в формате JSON: {"style":"opening"}"""

fun musicFromName(s: String): Int = when (s.trim().lowercase()) {
    "calm" -> 0
    "sad" -> 1
    "tense" -> 2
    "opening" -> 3
    "epic" -> 4
    "lofi" -> 5
    "romantic" -> 6
    "dark" -> 7
    "comic" -> 8
    "action" -> 9
    "synthwave" -> 10
    "piano" -> 11
    "mystic" -> 12
    else -> -1
}

fun pickMusicStyle(key: String, title: String, script: String): Int {
    val content = chat(key, MUSIC_PROMPT, "Название: $title\n\nДанные и текст:\n${script.take(2500)}", 0.2)
    val v = musicFromName(JSONObject(content).optString("style", "opening"))
    return if (v >= 0) v else 3
}

private val RATE_PROMPT = """Ты главный редактор вирусных вертикальных видео и эксперт по удержанию зрителя в TikTok, Reels и Shorts. Владелец аккаунта нарезает аниме, стримы и обычные видео. Тебе дают клипы: текст реплик, у каждой реплики номер в квадратных скобках. Если есть блок КОНТЕКСТ СЕРИИ, опирайся на него, чтобы понимать, что важно. Оцени каждый клип как самостоятельный ролик по шкале 1-10: 9-10 готовый вирусный ролик, 7-8 хороший, 5-6 средний, 3-4 слабый, 1-2 непригоден. Что повышает оценку: цепляющее начало в первые 1-3 секунды, законченная мысль, сильная эмоция, конфликт или интрига, юмор, неожиданный поворот, понятность без знания контекста, финал, после которого хочется досмотреть или пересмотреть. Что понижает: долгое вступление, вода, титры и реклама, тишина или музыка без слов, обрыв на полуслове, зависимость от контекста, которого зритель не знает. Если у клипа указана громкость речи (например x2.3 от обычной), это признак эмоций: крик, смех, азарт. Высокая громкость повышает шанс яркого момента, но проверь по тексту: громкая реклама или фоновая музыка не считаются. Оценивай речь основного говорящего. Будь строгим и честным: используй весь диапазон оценок, не ставь всем подряд 7-8, разброс оценок должен отражать реальную разницу между клипами. Для каждого клипа выбери лучший момент для ролика с хайлайтами: подряд идущие реплики от from до to (номера), самая яркая законченная мысль, не длиннее 12 секунд. Если реплик нет, from и to равны 0. Заголовок: цепляющий, до 50 символов, вызывает любопытство, не пересказывает реплики и не обманывает, без мата и без эмодзи. Укажи роль клипа: hook (цепляющее начало), buildup (развитие), climax (кульминация), payoff (развязка), filler (проходной). Ответ строго в формате JSON: {"clips":[{"n":1,"score":7,"why":"причина по-русски до 90 символов","title":"цепляющий заголовок до 50 символов","from":2,"to":4,"role":"hook"}]}"""

suspend fun aiRate(p: Project, all: List<Pair<Long, Long>>) {
    val key = p.groqKey
    // Клипы, где почти нет речи и нет громких моментов, ИИ не отправляем: так экономятся лимиты.
    val clips = ArrayList<Pair<Long, Long>>()
    for (c in all) {
        val words = p.segs.filter { it.endMs > c.first && it.startMs < c.second }.sumOf { it.text.split(' ').size }
        if (p.segs.isNotEmpty() && words < 4 && excitement(p, c) < 1.4f) {
            p.rates[c.first] = Rate(2, "почти нет речи", "", false)
        } else {
            clips.add(c)
        }
    }
    val per = 10
    val starts = (0 until clips.size step per).toList()
    // Пачки клипов оцениваются параллельно (по 2). Лимиты Groq по токенам всё равно держат темп, но ожидание ответов перекрывается.
    val gate = Semaphore(2)
    val finished = AtomicInteger(0)
    val failed = AtomicInteger(0)
    coroutineScope {
        for (i in starts) {
            gate.acquire()
            launch {
                try {
                    val part = clips.subList(i, minOf(i + per, clips.size))
                    val sb = StringBuilder()
                    val phrases = ArrayList<List<Seg>>()
                    part.forEachIndexed { j, c ->
                        val segs = p.segs.filter { it.endMs > c.first && it.startMs < c.second }
                        val used = ArrayList<Seg>()
                        val line = StringBuilder(loudTag(p, c))
                        for (s in segs) {
                            if (line.length > 450) break
                            used.add(s)
                            line.append("[${used.size}] ${s.text} ")
                        }
                        phrases.add(used)
                        sb.append("Клип ${j + 1} (${(c.second - c.first) / 1000} с): ${if (used.isEmpty()) "[тишина или музыка]" else line.toString().trim()}\n")
                    }
                    val content = withContext(Dispatchers.IO) { chat(key, RATE_PROMPT + "\n\n" + kindRules(p.kind), ctxLine(p) + sb.toString(), 0.2, "medium") }
                    val arr = JSONObject(content).getJSONArray("clips")
                    for (k in 0 until arr.length()) {
                        val o = arr.getJSONObject(k)
                        val n = o.optInt("n", -1)
                        if (n in 1..part.size) {
                            val used = phrases[n - 1]
                            val from = o.optInt("from", 0)
                            val to = o.optInt("to", 0)
                            val best = if (from in 1..used.size && to in from..used.size) used[from - 1].startMs to used[to - 1].endMs else null
                            p.rates[part[n - 1].first] = Rate(o.optInt("score", 5).coerceIn(1, 10), o.optString("why", ""), o.optString("title", ""), true, best, o.optString("role", ""))
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val m = e.message ?: ""
                    if (m.contains("401") || m.contains("403")) throw e
                    failed.incrementAndGet()
                } finally {
                    gate.release()
                    val n = finished.incrementAndGet()
                    p.aiStatus = "ИИ оценивает клипы: ${minOf(n * per, clips.size)} из ${clips.size}"
                }
            }
        }
    }
    if (starts.isNotEmpty() && failed.get() == starts.size) throw Exception("не удалось оценить клипы: проверь интернет и VPN")
    p.aiStatus = if (failed.get() > 0) "Клипы оценены, но ${failed.get()} из ${starts.size} пачек не удались. Нажми ещё раз, чтобы добить." else "Клипы оценены."
}

// Выбираем лучшие моменты так, чтобы набрать нужную длину, и ставим их по порядку серии.
fun planMoments(p: Project, clips: List<Pair<Long, Long>>, targetSec: Int): List<Pair<Long, Long>> {
    val ranked = clips.mapIndexedNotNull { idx, c -> p.rates[c.first]?.let { Triple(idx, c, it) } }
        .sortedByDescending { it.third.score }
    val chosen = ArrayList<Pair<Int, Pair<Long, Long>>>()
    var total = 0L
    for ((idx, c, r) in ranked) {
        var s = r.best?.first ?: c.first
        var e = r.best?.second ?: minOf(c.second, c.first + 8000L)
        s = maxOf(c.first, s - 200L)
        e = minOf(c.second, e + 300L)
        if (e - s < 2500L) continue
        if (e - s > 15000L) e = s + 15000L
        chosen.add(idx to (s to e))
        total += e - s
        if (total >= targetSec * 1000L) break
    }
    return chosen.sortedBy { it.first }.map { it.second }
}

suspend fun montage(ctx: Context, p: Project) {
    val clips = p.rateTargets
    if (p.montageMode == 1) {
        p.aiStatus = "ИИ пересказывает сюжет…"
        val story = try {
            aiStory(p, p.montageSec)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val m = e.message ?: ""
            if (m.contains("401") || m.contains("403")) throw e
            null
        }
        if (story != null) {
            renderMoments(ctx, p, story.first, story.second)
            return
        }
        p.aiStatus = "Пересказ не получился, собираю из лучших моментов…"
    }
    val need = clips.filter { p.rates[it.first]?.best == null }
    if (need.isNotEmpty()) aiRate(p, need)
    p.aiStatus = "ИИ составляет монтаж…"
    val plan = try {
        aiPlan(p, clips, p.montageSec)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
    val moments = plan?.first ?: planMoments(p, clips, p.montageSec)
    if (moments.isEmpty()) throw Exception("не нашёл подходящих моментов")
    val title = plan?.second?.takeIf { it.isNotBlank() } ?: (clips.mapNotNull { p.rates[it.first] }.maxByOrNull { it.score }?.title ?: "")
    renderMoments(ctx, p, moments, title)
}

// Нарезает каждый момент с эффектами и субтитрами и склеивает в один ролик.
private suspend fun renderMoments(ctx: Context, p: Project, moments: List<Pair<Long, Long>>, title: String) {
    val files = ArrayList<java.io.File>()
    p.busy = true
    try {
        p.safe.clear()
        p.aiStatus = "Ищу вебку и лица…"
        safePrepare(ctx, p, moments)
        for ((i, m) in moments.withIndex()) {
            currentCoroutineContext().ensureActive()
            p.aiStatus = "Монтирую: кусок ${i + 1} из ${moments.size}"
            p.trProgress = i.toFloat() / moments.size
            val f = java.io.File(ctx.cacheDir, "mt_$i.mp4")
            try {
                withContext(Dispatchers.Main) { runTransformer(ctx, buildClipItem(p, m, if (i == 0) title else ""), f) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!p.safe.add(m.first)) throw e
                p.plans.remove(m.first)
                withContext(Dispatchers.Main) { runTransformer(ctx, buildClipItem(p, m, if (i == 0) title else ""), f) }
            }
            files.add(f)
        }
        p.aiStatus = "Склеиваю ролик…"
        val out = java.io.File(ctx.cacheDir, "montage.mp4")
        try {
            withContext(Dispatchers.IO) { muxFiles(files, out, null, null) }
        } catch (e: Exception) {
            p.aiStatus = "Склеиваю другим способом…"
            withContext(Dispatchers.Main) { concatViaTransformer(ctx, files, out) }
        }
        saveToGallery(ctx, out, "montage_${System.currentTimeMillis() / 1000}.mp4")
        p.status = "Ролик готов, он в галерее, папка Movies/Klipper."
        p.aiStatus = p.status
        p.trProgress = 1f
    } finally {
        p.busy = false
        for (f in files) f.delete()
    }
}

// ---------- пересказ сюжета: ключевые реплики по всему эпизоду, из них склеивается связный ролик
private val STORY_MAP_PROMPT = """Ты монтажёр пересказов видео. Тебе дают реплики одного отрывка (номер|время|текст). Выбери не больше 5 реплик, без которых зритель не поймёт, что здесь происходит: завязка, ключевое действие, поворот, итог. Предпочитай законченные мысли, понятные без соседних реплик, и избегай приветствий, междометий, воды и повторов. Если в отрывке нет ничего важного, верни пустой список. Дай gist: одно предложение о том, что происходит в отрывке, и weight: важность отрывка для всей истории от 1 до 10. Ответ строго в формате JSON: {"gist":"...","weight":6,"keep":[12,15]}"""

private val STORY_PLAN_PROMPT = """Ты опытный монтажёр коротких пересказов. Из ключевых моментов эпизода собери один ролик заданной длины, который пересказывает историю так, чтобы зритель, не видевший серию, понял, что происходит. Моменты даны по отрывкам в порядке времени: у каждого отрывка есть краткое содержание и важность. Каждый момент записан как номер|длина|текст. Правила: 1) сохраняй хронологию; 2) начни с момента, который вводит в ситуацию (кто, где, что случилось) или сразу цепляет; 3) дальше причина и следствие, без пропусков, из-за которых непонятно, что произошло; 4) закончи кульминацией или законченной мыслью, не обрывай на полуслове; 5) не бери два момента об одном и том же; 6) уложись в заданную длину, превышать можно не больше чем на 15%. Ответ строго в формате JSON: {"pick":[4,7,9,12],"title":"заголовок до 50 символов"}"""

private class Beat(val a: Int, val b: Int, val win: Int, val s: Long, val e: Long)

private fun endsSentence(t: String): Boolean {
    val c = t.trimEnd().lastOrNull() ?: return true
    return c == '.' || c == '!' || c == '?' || c == '…'
}

suspend fun aiStory(p: Project, targetSec: Int): Pair<List<Pair<Long, Long>>, String>? {
    val key = p.groqKey
    val segs = p.segs.toList().sortedBy { it.startMs }
    if (segs.size < 8) return null
    // 1) делим эпизод на отрывки по ~2400 знаков
    val wins = ArrayList<IntRange>()
    var from = 0
    var len = 0
    for (i in segs.indices) {
        len += segs[i].text.length + 12
        if (len >= 2400) {
            wins.add(from..i)
            from = i + 1
            len = 0
        }
    }
    if (from < segs.size) {
        if (wins.isNotEmpty() && segs.size - from < 6) {
            wins[wins.size - 1] = wins.last().first..(segs.size - 1)
        } else {
            wins.add(from..(segs.size - 1))
        }
    }
    // 2) для каждого отрывка ИИ выбирает ключевые реплики, кратко пересказывает его и оценивает важность
    val gists = Array(wins.size) { "" }
    val weights = IntArray(wins.size) { 1 }
    val keeps = Array(wins.size) { ArrayList<Int>() }
    val gate = Semaphore(2)
    val finished = AtomicInteger(0)
    val failed = AtomicInteger(0)
    coroutineScope {
        for ((wi, r) in wins.withIndex()) {
            gate.acquire()
            launch {
                try {
                    val sb = StringBuilder()
                    if (p.synopsis.isNotBlank()) sb.append("КОНТЕКСТ СЕРИИ: ").append(p.synopsis.take(700)).append("\n\n")
                    sb.append("РЕПЛИКИ (номер|время|текст):\n")
                    for (i in r) sb.append(i + 1).append('|').append(fmt(segs[i].startMs)).append('|').append(segs[i].text).append('\n')
                    val content = withContext(Dispatchers.IO) { chat(key, STORY_MAP_PROMPT + "\n\n" + kindRules(p.kind), sb.toString(), 0.2, "low") }
                    val o = JSONObject(content)
                    gists[wi] = o.optString("gist", "").trim()
                    weights[wi] = o.optInt("weight", 5).coerceIn(1, 10)
                    val arr = o.optJSONArray("keep")
                    if (arr != null) {
                        for (k in 0 until arr.length()) {
                            val id = arr.optInt(k, -1) - 1
                            if (id in r && keeps[wi].size < 5) keeps[wi].add(id)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val m = e.message ?: ""
                    if (m.contains("401") || m.contains("403")) throw e
                    failed.incrementAndGet()
                } finally {
                    gate.release()
                    val n = finished.incrementAndGet()
                    p.aiStatus = "ИИ разбирает эпизод: $n из ${wins.size}"
                    p.trProgress = 0.5f * n / wins.size
                }
            }
        }
    }
    if (failed.get() == wins.size) throw Exception("не удалось разобрать эпизод: проверь интернет и VPN")
    // 3) каждую выбранную реплику расширяем до законченной мысли: не начинаем и не обрываем посреди фразы
    fun expand(i: Int): IntRange {
        var a = i
        var b = i
        while (a > 0 && !endsSentence(segs[a - 1].text) && segs[a].startMs - segs[a - 1].endMs < 600L && segs[b].endMs - segs[a - 1].startMs < 9000L) a--
        while (b < segs.size - 1 && !endsSentence(segs[b].text) && segs[b + 1].startMs - segs[b].endMs < 600L && segs[b + 1].endMs - segs[a].startMs < 12000L) b++
        while (b < segs.size - 1 && segs[b].endMs - segs[a].startMs < 2500L && segs[b + 1].startMs - segs[b].endMs < 1200L) b++
        return a..b
    }
    val beats = ArrayList<Beat>()
    for (wi in wins.indices) {
        val rs = keeps[wi].distinct().map { expand(it) }.sortedBy { it.first }
        var cur: IntRange? = null
        for (x in rs) {
            val c = cur
            if (c != null && x.first <= c.last + 1) {
                cur = c.first..maxOf(c.last, x.last)
            } else {
                if (c != null) beats.add(Beat(c.first, c.last, wi, segs[c.first].startMs, segs[c.last].endMs))
                cur = x
            }
        }
        val c = cur
        if (c != null) beats.add(Beat(c.first, c.last, wi, segs[c.first].startMs, segs[c.last].endMs))
    }
    if (beats.size < 3) return null
    // слишком длинный эпизод: оставляем 12 самых важных отрывков, порядок по времени сохраняется
    val withBeats = wins.indices.filter { wi -> beats.any { it.win == wi } }
    val allowed = if (withBeats.size > 12) withBeats.sortedByDescending { weights[it] }.take(12).toSet() else withBeats.toSet()
    val pool = beats.filter { it.win in allowed }
    // 4) ИИ собирает из моментов связный пересказ нужной длины
    p.aiStatus = "ИИ собирает пересказ…"
    val sb = StringBuilder()
    sb.append("Нужная длина: $targetSec с.\n\n")
    var lastWin = -1
    for ((idx, bt) in pool.withIndex()) {
        if (bt.win != lastWin) {
            lastWin = bt.win
            val r = wins[bt.win]
            sb.append("ОТРЫВОК ${fmt(segs[r.first].startMs)}–${fmt(segs[r.last].endMs)}, важность ${weights[bt.win]}: ${gists[bt.win]}\n")
        }
        val text = (bt.a..bt.b).joinToString(" ") { segs[it].text }
        sb.append("${idx + 1}|${(bt.e - bt.s + 500L) / 1000L} с|${text.take(110)}\n")
    }
    val content = withContext(Dispatchers.IO) { chat(key, STORY_PLAN_PROMPT + "\n\n" + kindRules(p.kind), sb.toString().take(11000), 0.2, "medium") }
    val o = JSONObject(content)
    val arr = o.getJSONArray("pick")
    val picked = LinkedHashSet<Int>()
    for (k in 0 until arr.length()) {
        val id = arr.optInt(k, -1) - 1
        if (id in pool.indices) picked.add(id)
    }
    if (picked.size < 2) return null
    val chosen = picked.sorted().toMutableList()
    fun total(): Long = chosen.sumOf { pool[it].e - pool[it].s }
    // если вышло длиннее нужного, выбрасываем самые неважные моменты, кроме первого и последнего
    while (chosen.size > 2 && total() > targetSec * 1250L) {
        var worst = 1
        for (k in 1 until chosen.size - 1) {
            if (weights[pool[chosen[k]].win] < weights[pool[chosen[worst]].win]) worst = k
        }
        chosen.removeAt(worst)
    }
    if (total() < targetSec * 500L) return null
    val limit = if (p.durMs > 0L) p.durMs else Long.MAX_VALUE
    val moments = ArrayList<Pair<Long, Long>>()
    for (id in chosen) {
        val bt = pool[id]
        val s0 = maxOf(0L, bt.s - 150L)
        val e0 = minOf(limit, bt.e + 250L)
        val last = moments.lastOrNull()
        if (last != null && s0 - last.second < 1500L) {
            moments[moments.size - 1] = last.first to maxOf(last.second, e0)
        } else {
            moments.add(s0 to e0)
        }
    }
    return moments to o.optString("title", "").trim()
}

private fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k, "")

// Справочные данные о манге из открытой базы AniList (без ключа).
fun anilistInfo(title: String): String? {
    return try {
        val q = "query (\$q: String) { Media(search: \$q, type: MANGA) { title { romaji english native } description(asHtml: false) genres tags { name rank isMediaSpoiler isGeneralSpoiler } averageScore chapters volumes status format countryOfOrigin startDate { year } } }"
        val body = JSONObject().put("query", q).put("variables", JSONObject().put("q", title))
        val resp = post("https://graphql.anilist.co", "", "application/json", body.toString().toByteArray(Charsets.UTF_8), false)
        val m = JSONObject(resp).optJSONObject("data")?.optJSONObject("Media") ?: return null
        val t = m.getJSONObject("title")
        val names = listOf(t.str("english"), t.str("romaji"), t.str("native")).filter { it.isNotBlank() }
        val desc = m.str("description").replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim().take(1500)
        val genres = m.optJSONArray("genres")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        val tags = m.optJSONArray("tags")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }
                .filter { !it.optBoolean("isMediaSpoiler") && !it.optBoolean("isGeneralSpoiler") && it.optInt("rank", 0) >= 60 }
                .take(8).map { it.str("name") }
        } ?: emptyList()
        buildString {
            append("Названия: ${names.joinToString(" / ")}\n")
            append("Жанры: ${genres.joinToString(", ")}\n")
            if (tags.isNotEmpty()) append("Теги: ${tags.joinToString(", ")}\n")
            if (!m.isNull("averageScore")) append("Оценка читателей: ${m.optInt("averageScore")} из 100\n")
            if (!m.isNull("chapters")) append("Глав: ${m.optInt("chapters")}\n")
            append("Статус: ${m.str("status")}, страна: ${m.str("countryOfOrigin")}\n")
            append("Описание: $desc")
        }
    } catch (e: Exception) {
        null
    }
}

class MangaPlan(val text: String, val hook: String, val caption: String, val tags: String, val music: Int)

private val SCRIPT_PROMPT = """Ты топовый сценарист и рассказчик TikTok-роликов о манге и манхве: твои тексты досматривают до конца, потому что они звучат как живая речь умного друга, который советует, что почитать. Тебе дают название и справочные данные. Напиши текст для закадровой озвучки на русском, 90-110 слов. Структура: 1) первая фраза-крючок: острый вопрос, неожиданный контраст или интригующее утверждение, без «Привет» и «Сегодня мы расскажем»; 2) завязка только на уровне первых глав, одной яркой картинкой, а не пересказом; 3) чем цепляет: атмосфера, герой, идея, стиль рисунка, если это есть в данных; 4) для кого подойдёт; 5) короткий финал-призыв или открытый вопрос. Пиши короткими и средними предложениями, в настоящем времени, без канцелярита, штампов вроде «захватывающий сюжет» и «не оставит равнодушным» и пустых прилагательных; лучше конкретика из данных: жанры, автор, год, число глав, место действия. Текст читает нейроголос, поэтому: числа пиши словами, без сокращений, аббревиатур, латиницы, скобок и кавычек; название и имена пиши по-русски, как они читаются. СТРОГО без спойлеров: не раскрывай повороты, судьбы героев и концовку. Не выдумывай фактов, которых нет в данных; если данных мало, пиши осторожно и общо. Без эмодзи и списков. Кроме текста дай: hook (заголовок на экран, до 40 символов, интригующий), caption (описание под видео, до 150 символов), tags (5-7 хэштегов), music (стиль музыки: calm, sad, tense, opening, epic, lofi, romantic, dark, comic, action, synthwave, piano или mystic по жанру и настроению). Ответ строго в формате JSON: {"text":"...","hook":"...","caption":"...","tags":["#манга"],"music":"opening"}"""

fun mangaScript(key: String, title: String, info: String): MangaPlan {
    val user = "Название: $title\n\nДанные:\n" + (if (info.isBlank()) "[данных нет, пиши по памяти осторожно]" else info)
    val o = JSONObject(chat(key, SCRIPT_PROMPT, user, 0.5, "medium"))
    val tags = o.optJSONArray("tags")?.let { a -> (0 until a.length()).joinToString(" ") { a.getString(it) } } ?: o.optString("tags", "")
    return MangaPlan(o.getString("text").trim(), o.optString("hook", "").trim(), o.optString("caption", "").trim(), tags.trim(), musicFromName(o.optString("music", "")))
}

// ---------- понимание сюжета: пересказ по частям, потом общая картина
fun ctxLine(p: Project): String = if (p.synopsis.isBlank()) "" else "КОНТЕКСТ СЕРИИ (пересказ и герои):\n${p.synopsis.take(1800)}\n\n"

private fun synFile(ctx: Context, uri: Uri, durMs: Long) = java.io.File(ctx.filesDir, "syn_${uri.toString().hashCode()}_$durMs.txt")

fun loadSynopsis(ctx: Context, p: Project, uri: Uri) {
    val f = synFile(ctx, uri, p.durMs)
    p.synopsis = if (f.exists()) f.readText() else ""
}

fun saveSynopsis(ctx: Context, p: Project) {
    val u = p.uri ?: return
    try {
        synFile(ctx, u, p.durMs).writeText(p.synopsis)
    } catch (e: Exception) {
    }
}

private val UNDERSTAND_PROMPT = """Ты внимательный аналитик видео. Тебе дают реплики из фрагмента видео с таймкодами: это может быть аниме, стрим, влог, фильм или интервью. Кратко опиши, что происходит в этом отрывке (3-4 предложения): о чём говорят, что случилось, какие ключевые моменты и эмоции. Перечисли участников, которые говорят или упоминаются, с полом (м/ж/?) и ролью (герой, стример, гость, собеседник и так далее) и укажи эмоциональный тон. Для стрима отметь, во что играют или что обсуждают, и яркие реакции. Ничего не выдумывай, опирайся только на текст; если не уверен, так и скажи. Ответ строго в формате JSON: {"events":"...","people":"Имя (м) роль; Имя (ж) роль","tone":"..."}"""

private val MERGE_PROMPT = """Тебе дают краткие описания подряд идущих отрывков одного видео (серия аниме, стрим, влог, фильм). Составь общую картину. Ничего не выдумывай. Ответ строго в формате JSON: {"synopsis":"связный пересказ в 5-8 предложениях: о чём видео и какие главные события","people":"список участников: Имя (м/ж/?) роль","arc":"как меняется напряжение и интерес: завязка, развитие, самые яркие моменты, кульминация, концовка, с таймкодами"}"""

suspend fun aiUnderstand(ctx: Context, p: Project) {
    val key = p.groqKey
    val segs = p.segs.toList().sortedBy { it.startMs }
    if (segs.isEmpty()) return
    val chunks = ArrayList<Pair<Long, String>>()
    val sb = StringBuilder()
    var chunkStart = segs[0].startMs
    for (s in segs) {
        if (sb.length > 2600) {
            chunks.add(chunkStart to sb.toString())
            sb.clear()
            chunkStart = s.startMs
        }
        sb.append('[').append(fmt(s.startMs)).append("] ").append(s.text).append('\n')
    }
    if (sb.isNotEmpty()) chunks.add(chunkStart to sb.toString())
    val notes = ArrayList<String>()
    for ((i, c) in chunks.withIndex()) {
        currentCoroutineContext().ensureActive()
        p.aiStatus = "ИИ разбирает сюжет: ${i + 1} из ${chunks.size}"
        p.trProgress = 0.5f + 0.1f * i / chunks.size
        val o = JSONObject(withContext(Dispatchers.IO) { chat(key, UNDERSTAND_PROMPT + "\n\n" + kindRules(p.kind), c.second, 0.2) })
        notes.add("[${fmt(c.first)}] ${o.optString("events")} Герои: ${o.optString("people")} Тон: ${o.optString("tone")}")
    }
    if (notes.size == 1) {
        p.synopsis = notes[0]
    } else {
        currentCoroutineContext().ensureActive()
        p.aiStatus = "ИИ собирает общую картину…"
        val o = JSONObject(withContext(Dispatchers.IO) { chat(key, MERGE_PROMPT + "\n\n" + kindRules(p.kind), notes.joinToString("\n").take(9000), 0.2, "medium") })
        p.synopsis = "Сюжет: ${o.optString("synopsis")}\nГерои: ${o.optString("people")}\nДинамика: ${o.optString("arc")}"
    }
    saveSynopsis(ctx, p)
    p.aiStatus = "Сюжет разобран."
}

// ---------- монтаж по сюжету: ИИ расставляет моменты так, чтобы вышел цельный тизер
private val PLAN_PROMPT = """Ты опытный монтажёр TikTok. Из кандидатов-моментов видео собери один ролик заданной длины. Выбери 4-8 моментов и расставь в порядке показа. Правила: первый момент самый цепляющий, он должен удержать зрителя за 3 секунды; затем развитие, кульминация и финал с обрывом на интересном или законченной мыслью. Для сюжетного материала (аниме, фильм) сохраняй логику и не показывай то, что делает ролик непонятным; для стрима и влога можно собрать подборку лучших реакций и шуток. Не ставь подряд два похожих момента и не повторяй одну мысль. Можно менять порядок относительно исходного видео, если так сильнее, но ролик должен оставаться понятным и не превращаться в рваную кашу. Каждому моменту дан номер, оценка, роль, длина и текст. Не превышай заданную длину больше чем на 15%. Ответ строго в формате JSON: {"order":[3,7,1],"title":"заголовок до 50 символов"}"""

suspend fun aiPlan(p: Project, clips: List<Pair<Long, Long>>, targetSec: Int): Pair<List<Pair<Long, Long>>, String>? {
    val cand = ArrayList<Triple<Int, Pair<Long, Long>, Rate>>()
    for ((idx, c) in clips.withIndex()) {
        val r = p.rates[c.first] ?: continue
        var s = r.best?.first ?: c.first
        var e = r.best?.second ?: minOf(c.second, c.first + 8000L)
        s = maxOf(c.first, s - 200L)
        e = minOf(c.second, e + 300L)
        if (e - s < 2500L) continue
        if (e - s > 15000L) e = s + 15000L
        cand.add(Triple(idx + 1, s to e, r))
    }
    if (cand.size < 3) return null
    val sb = StringBuilder(ctxLine(p))
    sb.append("Нужная длина: $targetSec с.\nКАНДИДАТЫ (номер|оценка|роль|длина|текст):\n")
    for ((id, m, r) in cand) {
        sb.append("$id|${r.score}|${r.role}|${(m.second - m.first) / 1000} с|${clipText(p, m.first, m.second).take(220)}\n")
    }
    val content = withContext(Dispatchers.IO) { chat(p.groqKey, PLAN_PROMPT + "\n\n" + kindRules(p.kind), sb.toString().take(12000), 0.2, "medium") }
    val o = JSONObject(content)
    val arr = o.getJSONArray("order")
    val byId = cand.associateBy { it.first }
    val out = ArrayList<Pair<Long, Long>>()
    val used = HashSet<Int>()
    var total = 0L
    for (k in 0 until arr.length()) {
        val id = arr.optInt(k, -1)
        val c = byId[id] ?: continue
        if (!used.add(id)) continue
        out.add(c.second)
        total += c.second.second - c.second.first
        if (total >= targetSec * 1150L) break
    }
    if (out.size < 2 || total < targetSec * 600L) return null
    return out to o.optString("title", "")
}

// Во сколько раз громкость речи в клипе выше обычной по всей записи (1, если громкость неизвестна).
fun excitement(p: Project, c: Pair<Long, Long>): Float {
    val l = p.loud
    if (l.size < 20) return 1f
    val base = l.filter { it > 0.001f }.sorted()
    if (base.isEmpty()) return 1f
    val med = base[base.size / 2]
    val a = (c.first / 1000L).toInt().coerceIn(0, l.size - 1)
    val b = (c.second / 1000L).toInt().coerceIn(a + 1, l.size)
    val vals = l.slice(a until b).sorted()
    return vals[(vals.size * 0.9f).toInt().coerceIn(0, vals.size - 1)] / med
}

private val CAPTION_PROMPT = """Ты SMM-специалист по TikTok, Reels и Shorts. Для каждого клипа дан текст реплик. Напиши для него: 1) описание под видео до 120 символов: цепляющее, живое, с вопросом или интригой, без вранья и без хэштегов внутри; 2) 6 хэштегов: два широких (например #fyp, #рекомендации), три по теме клипа и один про жанр или игру. Хэштеги без пробелов, с решёткой, на русском или английском как лучше. Ответ строго в формате JSON: {"clips":[{"n":1,"desc":"...","tags":["#fyp","#тема"]}]}"""

// Описание и хэштеги для клипов. Результат по порядку клипов, null если для клипа ничего не вернулось.
suspend fun aiCaption(p: Project, clips: List<Pair<Long, Long>>): List<Caption?> {
    val out = ArrayList<Caption?>()
    val key = p.groqKey
    var i = 0
    while (i < clips.size) {
        currentCoroutineContext().ensureActive()
        val part = clips.subList(i, minOf(i + 8, clips.size))
        val sb = StringBuilder()
        part.forEachIndexed { j, c -> sb.append("Клип ${j + 1}: ${clipText(p, c.first, c.second).take(400)}\n") }
        val content = withContext(Dispatchers.IO) { chat(key, CAPTION_PROMPT + "\n\n" + kindRules(p.kind), ctxLine(p) + sb.toString(), 0.6, "low") }
        val arr = JSONObject(content).getJSONArray("clips")
        val res = arrayOfNulls<Caption>(part.size)
        for (k in 0 until arr.length()) {
            val o = arr.getJSONObject(k)
            val n = o.optInt("n", -1)
            if (n in 1..part.size) {
                val ta = o.optJSONArray("tags")
                val tags = ArrayList<String>()
                if (ta != null) {
                    for (t in 0 until ta.length()) {
                        var tag = ta.getString(t).trim().replace(" ", "")
                        if (tag.isNotEmpty()) {
                            if (!tag.startsWith("#")) tag = "#" + tag
                            tags.add(tag)
                        }
                    }
                }
                res[n - 1] = Caption(o.optString("desc", "").trim(), tags.take(8))
            }
        }
        for (r in res) out.add(r)
        i += 8
    }
    return out
}

private val TRANSLATE_PROMPT = """Ты профессиональный переводчик субтитров. Переведи пронумерованные реплики на язык: {lang}. Сохраняй смысл, интонацию, юмор и сленг (подбирай естественный эквивалент), имена и названия не переводи. Длина перевода примерно как у оригинала. Не объединяй и не разделяй строки. Ответ строго в формате JSON: {"lines":[{"n":1,"t":"перевод"}]}"""

// Переводит субтитры. Оригиналы запоминаются в p.orig, чтобы их можно было вернуть.
suspend fun aiTranslate(ctx: Context, p: Project, lang: String) {
    val key = p.groqKey
    val segs = p.segs.toList()
    if (segs.isEmpty()) throw Exception("Нет текста для перевода")
    for (s in segs) if (!p.orig.containsKey(s.startMs)) p.orig[s.startMs] = s.text
    var i = 0
    val per = 40
    while (i < segs.size) {
        currentCoroutineContext().ensureActive()
        p.aiStatus = "Перевожу: $i из ${segs.size}"
        p.trProgress = i.toFloat() / segs.size
        val part = segs.subList(i, minOf(i + per, segs.size))
        val sb = StringBuilder()
        part.forEachIndexed { j, s -> sb.append("${j + 1}. ${p.orig[s.startMs] ?: s.text}\n") }
        val content = withContext(Dispatchers.IO) { chat(key, TRANSLATE_PROMPT.replace("{lang}", lang), sb.toString(), 0.2, "low") }
        val arr = JSONObject(content).getJSONArray("lines")
        for (k in 0 until arr.length()) {
            val o = arr.getJSONObject(k)
            val n = o.optInt("n", -1)
            val t = o.optString("t", "").trim()
            if (n in 1..part.size && t.isNotEmpty()) part[n - 1].text = t
        }
        i += per
    }
    p.trProgress = 1f
    p.aiStatus = "Субтитры переведены на язык: $lang."
}

fun revertTranslation(p: Project) {
    for (s in p.segs) {
        val o = p.orig[s.startMs]
        if (o != null) s.text = o
    }
    p.orig.clear()
    p.aiStatus = "Оригинал субтитров возвращён."
}
