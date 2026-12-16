package app.kliper

import android.content.Context
import android.content.Intent
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.effect.MatrixTransformation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import java.net.HttpURLConnection
import java.net.URL

// Видео по теме: ИИ пишет сценарий, ролики берутся со стока Pexels, голос Piper или Gemini, субтитры вашим стилем.

fun getPexelsKey(ctx: Context): String = ctx.getSharedPreferences("kliper", 0).getString("pexels", "") ?: ""

fun setPexelsKey(ctx: Context, k: String) {
    ctx.getSharedPreferences("kliper", 0).edit().putString("pexels", k.trim()).apply()
}

fun getPixabayKey(ctx: Context): String = ctx.getSharedPreferences("kliper", 0).getString("pixabay", "") ?: ""

fun setPixabayKey(ctx: Context, k: String) {
    ctx.getSharedPreferences("kliper", 0).edit().putString("pixabay", k.trim()).apply()
}

class TopicScene(say0: String, search0: String, work0: String = "") {
    var say by mutableStateOf(say0)
    var search by mutableStateOf(search0)
    // Название тайтла (аниме, манга, игра) латиницей: по нему берётся обложка из AniList.
    var work by mutableStateOf(work0)
    var coverUrl by mutableStateOf("")
    var coverOff by mutableStateOf(false)
    // Найденные ролики и показанное превью выбранного.
    var cands by mutableStateOf<List<StockPick>>(emptyList())
    var candIdx by mutableIntStateOf(0)
    var thumb by mutableStateOf<ImageBitmap?>(null)
    // Своё видео для сцены (например, отрывок серии). Если не выбрано, ролик берётся со стока.
    var own by mutableStateOf<Uri?>(null)
}

class TopicState {
    var topic by mutableStateOf("")
    var lengthSec by mutableIntStateOf(45)
    var voiceId by mutableStateOf("irina")
    var geminiVoice by mutableIntStateOf(0)
    var music by mutableStateOf(true)
    var stock by mutableStateOf("pixabay")
    var animation by mutableStateOf(false)
    var covers by mutableStateOf(true)
    var finding by mutableStateOf(false)
    var blur by mutableStateOf(true)
    var title by mutableStateOf("")
    var musicStyle by mutableIntStateOf(-1)
    // Ход сборки живёт здесь, а не в общем состоянии проекта: «Видео по теме» работает параллельно с автопилотом и другими задачами.
    var progress by mutableStateOf(0f)
    var job: Job? = null
    val scenes = mutableStateListOf<TopicScene>()
    var scripting by mutableStateOf(false)
    var building by mutableStateOf(false)
    var status by mutableStateOf("")
    var error by mutableStateOf("")
    // Готовый ролик лежит во временной папке, пока пользователь его не посмотрит и не сохранит в галерею.
    var result by mutableStateOf<File?>(null)
    // Черновик уже подгружен с диска (один раз за запуск).
    var draftLoaded = false
}

private const val TOPIC_PROMPT = """Ты сценарист коротких вертикальных видео (TikTok, Reels, Shorts), которые озвучивает закадровый голос. По теме и длине составь сценарий из сцен. Правила: 1) число сцен: для 30 секунд 4 или 5, для 45 секунд 6, для 60 секунд 7 или 8; если тема про топ или список из N пунктов, делай по сцене на пункт плюс короткое вступление (всего не больше 10 сцен), текст на сцену тогда короче; 2) в каждой сцене say: текст озвучки по-русски, одно или два коротких предложения, 12-22 слова; весь текст вместе примерно 2,3 слова на секунду длины ролика; 3) первая сцена цепляет, последняя завершает мысль; 4) только достоверные факты: если не уверен в цифре или имени, не пиши их, говори общими словами; без эмодзи и без markdown; 5) в каждой сцене search: 2-4 слова ПО-АНГЛИЙСКИ, что показать на экране, чтобы такое видео нашлось на стоке: природа, города, предметы, действия, без названий брендов и без конкретных людей; 6) title: заголовок ролика до 50 символов; если тема про аниме, мангу, игры, фильмы или сериалы, в search НЕ пиши названия тайтлов и персонажей (на стоке их нет), а давай атмосферные образы по настроению: ночной город с неоном, цветущая сакура, грозовое небо, фэнтези-лес, японская улица под дождём, горы в тумане, космос; 7) work: если сцена про конкретное аниме, мангу или игру, название тайтла ЛАТИНИЦЕЙ (английское или ромадзи), иначе пустая строка; 8) music: один стиль фоновой музыки из calm, sad, tense, opening, epic, lofi, romantic, dark, comic, action, synthwave, piano, mystic. Ответ строго в формате JSON: {"title":"...","music":"calm","scenes":[{"say":"...","search":"...","work":""}]}"""

// Шаг 1: сценарий. Запускается в фоне, результат попадает в состояние карточки.
fun topicWriteScript(p: Project, ts: TopicState) {
    val topic = ts.topic.trim()
    if (ts.scripting) return
    ts.error = ""
    if (topic.isEmpty()) {
        ts.error = "Напиши тему ролика."
        return
    }
    if (p.groqKey.isBlank()) {
        ts.error = "Для сценария нужен ключ Groq: вставь его в Настройках."
        return
    }
    ts.scripting = true
    val key = p.groqKey
    val len = ts.lengthSec
    AppState.io.launch {
        try {
            val content = chat(key, TOPIC_PROMPT, "Тема: " + topic.take(300) + "\nДлина ролика: " + len + " с", 0.7, "medium")
            val o = JSONObject(content)
            val arr = o.getJSONArray("scenes")
            val list = ArrayList<TopicScene>()
            for (k in 0 until minOf(arr.length(), 10)) {
                val s = arr.getJSONObject(k)
                val say = s.optString("say", "").trim()
                if (say.isNotEmpty()) list.add(TopicScene(say, s.optString("search", "").trim(), s.optString("work", "").trim()))
            }
            if (list.size < 2) throw Exception("ИИ вернул слишком короткий сценарий, попробуй ещё раз.")
            ts.title = o.optString("title", "").trim().take(60)
            ts.musicStyle = musicFromName(o.optString("music", ""))
            ts.scenes.clear()
            ts.scenes.addAll(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.err("сценарий", e)
            ts.error = friendlyError(e)
        } finally {
            ts.scripting = false
        }
    }
}

// ---------- Pexels
class StockPick(val id: Long, val url: String, val durMs: Long, val thumb: String = "")

private fun pexelsError(code: Int): String = when (code) {
    401 -> "Ключ Pexels не подошёл (401). Проверь его в Настройках."
    403 -> "Pexels не пустил запрос (403). Попробуй VPN с другой страной."
    429 -> "Лимит запросов Pexels (429). Подожди немного и повтори."
    else -> "Pexels ответил ошибкой $code."
}

// Ищет вертикальные видео. Если длины хватает, выше стоят ближайшие по длине; иначе самые длинные.
fun pexelsList(key: String, query: String, needMs: Long, quality: Int): List<StockPick> {
    val q = java.net.URLEncoder.encode(query.trim(), "UTF-8")
    val raw = try {
        httpBytes("https://api.pexels.com/videos/search?query=$q&orientation=portrait&size=medium&per_page=15", "GET", null, mapOf("Authorization" to key.trim()))
    } catch (e: HttpErr) {
        throw Exception(pexelsError(e.code))
    }
    val vids = JSONObject(String(raw, Charsets.UTF_8)).optJSONArray("videos") ?: return emptyList()
    val target = if (quality == 0) 720 else 1080
    val scored = ArrayList<Pair<Long, StockPick>>()
    for (i in 0 until vids.length()) {
        val v = vids.getJSONObject(i)
        val id = v.optLong("id")
        val durMs = v.optInt("duration", 0) * 1000L
        val files = v.optJSONArray("video_files") ?: continue
        var link = ""
        var bestDiff = Int.MAX_VALUE
        for (k in 0 until files.length()) {
            val f = files.getJSONObject(k)
            val w = f.optInt("width", 0)
            val h = f.optInt("height", 0)
            if (!f.optString("file_type", "").contains("mp4") || h < w || w <= 0) continue
            val diff = if (w > 1440) 100000 + w else Math.abs(w - target)
            if (diff < bestDiff) {
                bestDiff = diff
                link = f.optString("link", "")
            }
        }
        if (link.isEmpty() || durMs <= 0L) continue
        val score = if (durMs >= needMs) 1_000_000L - (durMs - needMs) / 10L else durMs
        scored.add(Pair(score, StockPick(id, link, durMs, v.optString("image", ""))))
    }
    return scored.sortedByDescending { it.first }.map { it.second }
}

fun pexelsPick(key: String, query: String, needMs: Long, used: MutableSet<Long>, quality: Int): StockPick? {
    val list = pexelsList(key, query, needMs, quality)
    val b = list.firstOrNull { it.id !in used } ?: list.firstOrNull()
    if (b != null) used.add(b.id)
    return b
}

private fun pixabayError(code: Int): String = when (code) {
    400, 401, 403 -> "Pixabay не принял запрос или ключ ($code). Проверь ключ в Настройках."
    429 -> "Лимит запросов Pixabay (429). Подожди минуту и повтори."
    else -> "Pixabay ответил ошибкой $code."
}

// Проверка ключа Pixabay и связи.
fun checkPixabayKey(key: String): String {
    if (key.isBlank()) return "Сначала вставь ключ Pixabay в Настройках."
    return try {
        httpBytes("https://pixabay.com/api/videos/?key=" + key.trim() + "&q=nature&per_page=3")
        "Всё хорошо: ключ Pixabay принят и связь есть."
    } catch (e: HttpErr) {
        pixabayError(e.code)
    } catch (e: Exception) {
        "Нет связи с Pixabay. Проверь интернет и VPN."
    }
}

// Pixabay: бесплатный ключ после регистрации. Вертикальных роликов там меньше, поэтому им даём небольшой плюс при выборе.
fun pixabayList(key: String, query: String, needMs: Long, animation: Boolean): List<StockPick> {
    val q = java.net.URLEncoder.encode(query.trim().take(100), "UTF-8")
    val raw = try {
        httpBytes("https://pixabay.com/api/videos/?key=" + key.trim() + "&q=$q&per_page=20&safesearch=true" + (if (animation) "&video_type=animation" else ""))
    } catch (e: HttpErr) {
        throw Exception(pixabayError(e.code))
    }
    val hits = JSONObject(String(raw, Charsets.UTF_8)).optJSONArray("hits") ?: return emptyList()
    val scored = ArrayList<Pair<Long, StockPick>>()
    for (i in 0 until hits.length()) {
        val h = hits.getJSONObject(i)
        val id = h.optLong("id")
        val durMs = h.optInt("duration", 0) * 1000L
        val vs = h.optJSONObject("videos") ?: continue
        var link = ""
        var portrait = false
        for (name in listOf("large", "medium", "small", "tiny")) {
            val v = vs.optJSONObject(name) ?: continue
            val w = v.optInt("width", 0)
            val hh = v.optInt("height", 0)
            val url = v.optString("url", "")
            if (url.isEmpty() || w <= 0 || w > 2560 || v.optLong("size", 0L) > 120L * 1024L * 1024L) continue
            link = url
            portrait = hh > w
            break
        }
        if (link.isEmpty() || durMs <= 0L) continue
        val thumb = (vs.optJSONObject("medium") ?: vs.optJSONObject("small") ?: vs.optJSONObject("tiny"))?.optString("thumbnail", "") ?: ""
        var score = if (durMs >= needMs) 1_000_000L - (durMs - needMs) / 10L else durMs
        if (portrait) score += 300_000L
        scored.add(Pair(score, StockPick(id, link, durMs, thumb)))
    }
    return scored.sortedByDescending { it.first }.map { it.second }
}

fun pixabayPick(key: String, query: String, needMs: Long, used: MutableSet<Long>, animation: Boolean = false): StockPick? {
    val list = pixabayList(key, query, needMs, animation)
    val b = list.firstOrNull { it.id !in used } ?: list.firstOrNull()
    if (b != null) used.add(b.id)
    return b
}

fun stockList(provider: String, key: String, query: String, needMs: Long, quality: Int, animation: Boolean = false): List<StockPick> =
    if (provider == "pexels") pexelsList(key, query, needMs, quality) else pixabayList(key, query, needMs, animation)

fun stockPick(provider: String, key: String, query: String, needMs: Long, used: MutableSet<Long>, quality: Int, animation: Boolean = false): StockPick? =
    if (provider == "pexels") pexelsPick(key, query, needMs, used, quality) else pixabayPick(key, query, needMs, used, animation)

private fun uriLabel(u: Uri): String = (u.lastPathSegment ?: "видео").substringAfterLast('/').substringAfterLast(':')

// ---------- обложки тайтлов из AniList (без ключа) и показ превью
fun anilistCover(title: String): String? {
    val q = "query (\$q: String, \$t: MediaType) { Media(search: \$q, type: \$t) { coverImage { extraLarge large } } }"
    for (type in listOf("ANIME", "MANGA")) {
        try {
            val body = JSONObject().put("query", q).put("variables", JSONObject().put("q", title.take(100)).put("t", type)).toString()
            val raw = httpBytes("https://graphql.anilist.co", "POST", body, mapOf("Content-Type" to "application/json", "Accept" to "application/json"))
            val img = JSONObject(String(raw, Charsets.UTF_8)).optJSONObject("data")?.optJSONObject("Media")?.optJSONObject("coverImage")
            if (img != null) {
                val url = img.optString("extraLarge", "").ifBlank { img.optString("large", "") }
                if (url.isNotBlank()) return url
            }
        } catch (e: Exception) {
        }
    }
    return null
}

fun loadThumb(url: String): ImageBitmap? {
    if (url.isBlank()) return null
    return try {
        val raw = httpBytes(url)
        val bmp = android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return null
        bmp.asImageBitmap()
    } catch (e: Exception) {
        null
    }
}

// Плавное приближение или отдаление картинки, чтобы статичная обложка не выглядела мёртвой.
class KenBurnsFx(private val durMs: Long, private val zoomIn: Boolean) : MatrixTransformation {
    private var base = -1L

    override fun getMatrix(presentationTimeUs: Long): Matrix {
        if (base < 0) base = presentationTimeUs
        val f = (((presentationTimeUs - base) / 1000f) / maxOf(durMs, 1L)).coerceIn(0f, 1f)
        val s = if (zoomIn) 1f + 0.14f * f else 1.14f - 0.14f * f
        val m = Matrix()
        m.setScale(s, s)
        return m
    }
}

// Сцена из картинки: кадр, приближение и субтитры вашим стилем.
fun buildImageItem(tp: Project, uri: Uri, durMs: Long, title: String, idx: Int): EditedMediaItem {
    val effs = buildEffects(tp, 0L to durMs, title, null)
    if (!tp.safeMode && !tp.safe.contains(0L) && effs.isNotEmpty()) effs.add(minOf(1, effs.size), KenBurnsFx(durMs, idx % 2 == 0))
    return EditedMediaItem.Builder(MediaItem.Builder().setUri(uri).setMimeType("image/jpeg").build())
        .setDurationUs(durMs * 1000L)
        .setFrameRate(30)
        .setEffects(Effects(emptyList(), effs))
        .build()
}

// Сколько примерно будет звучать сцена, чтобы подбирать ролик по длине до озвучки.
private fun estimateNeedMs(text: String): Long = text.trim().split(Regex("\\s+")).size * 430L + 700L

// Подбирает по несколько роликов на каждую сцену и показывает превью, чтобы можно было заменить ненужные.
fun topicFindClips(p: Project, ts: TopicState) {
    if (ts.finding || ts.building || ts.scripting) return
    ts.error = ""
    val scenes = ts.scenes.toList()
    val key = if (ts.stock == "pexels") p.pexelsKey else p.pixabayKey
    if (key.isBlank() && scenes.any { it.own == null && !(ts.covers && it.work.isNotBlank()) }) {
        ts.error = if (ts.stock == "pexels") "Вставь ключ Pexels в Настройках." else "Вставь ключ Pixabay в Настройках: он бесплатный."
        return
    }
    ts.finding = true
    val provider = ts.stock
    val anim = ts.animation
    val quality = p.quality
    val covers = ts.covers
    val topic = ts.topic
    AppState.io.launch {
        try {
            val used = HashSet<Long>()
            for ((i, sc) in scenes.withIndex()) {
                ts.status = "Ищу ролики: сцена ${i + 1} из ${scenes.size}"
                if (sc.own != null) continue
                sc.cands = emptyList()
                sc.candIdx = 0
                sc.thumb = null
                sc.coverUrl = ""
                if (covers && !sc.coverOff && sc.work.isNotBlank()) {
                    val url = anilistCover(sc.work)
                    if (url != null) {
                        sc.coverUrl = url
                        sc.thumb = loadThumb(url)
                        continue
                    }
                }
                if (key.isBlank()) continue
                val need = estimateNeedMs(sc.say)
                val query = sc.search.ifBlank { topic.ifBlank { "nature" } }
                var list = stockList(provider, key, query, need, quality, anim)
                if (list.isEmpty()) list = stockList(provider, key, "nature landscape", need, quality, anim)
                val ordered = list.filter { it.id !in used } + list.filter { it.id in used }
                sc.cands = ordered
                if (ordered.isNotEmpty()) {
                    used.add(ordered[0].id)
                    sc.thumb = loadThumb(ordered[0].thumb)
                }
            }
            ts.status = "Ролики подобраны. Если сцена не подходит, нажми «Другой ролик»."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.err("подбор роликов", e)
            ts.error = friendlyError(e)
        } finally {
            ts.finding = false
        }
    }
}

fun downloadTo(url: String, file: File, maxBytes: Long = 150L * 1024L * 1024L) {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = 20000
        c.readTimeout = 60000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36")
        val code = c.responseCode
        if (code !in 200..299) throw Exception("Не удалось скачать видео ($code).")
        c.inputStream.use { ins ->
            file.outputStream().use { os ->
                val buf = ByteArray(65536)
                var total = 0L
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw Exception("Видео слишком большое.")
                    os.write(buf, 0, n)
                }
            }
        }
    } finally {
        c.disconnect()
    }
}

// ---------- сборка: голос, ролики, субтитры, склейка, музыка
// ---------- черновик и рабочая папка: работа не теряется при сбое или закрытии приложения
private fun sha1Short(s: String): String =
    MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(16)

private fun topicWorkDir(ctx: Context): File {
    val d = File(ctx.filesDir, "topic_work")
    d.mkdirs()
    return d
}

private fun topicResultFile(ctx: Context): File = File(ctx.filesDir, "topic_result.mp4")

// Старые куски сборки (дольше трёх суток) удаляются при запуске.
fun cleanupTopicWork(ctx: Context) {
    try {
        val old = System.currentTimeMillis() - 3L * 24L * 60L * 60L * 1000L
        File(ctx.filesDir, "topic_work").listFiles()?.forEach { if (it.lastModified() < old) it.delete() }
    } catch (e: Exception) {
    }
}

private fun draftJson(ts: TopicState): String {
    val o = JSONObject()
    o.put("topic", ts.topic)
    o.put("lengthSec", ts.lengthSec)
    o.put("voiceId", ts.voiceId)
    o.put("geminiVoice", ts.geminiVoice)
    o.put("music", ts.music)
    o.put("stock", ts.stock)
    o.put("animation", ts.animation)
    o.put("covers", ts.covers)
    o.put("blur", ts.blur)
    o.put("title", ts.title)
    o.put("musicStyle", ts.musicStyle)
    val arr = JSONArray()
    for (sc in ts.scenes) {
        arr.put(JSONObject().put("say", sc.say).put("search", sc.search).put("work", sc.work).put("coverOff", sc.coverOff).put("own", sc.own?.toString() ?: ""))
    }
    o.put("scenes", arr)
    return o.toString()
}

private fun loadTopicDraft(ctx: Context, ts: TopicState) {
    if (ts.draftLoaded) return
    ts.draftLoaded = true
    if (ts.building || ts.topic.isNotEmpty() || ts.scenes.isNotEmpty()) return
    val f = File(ctx.filesDir, "topic_draft.json")
    if (!f.exists()) return
    try {
        val o = JSONObject(f.readText())
        ts.topic = o.optString("topic", "")
        ts.lengthSec = o.optInt("lengthSec", 45)
        ts.voiceId = o.optString("voiceId", "irina")
        ts.geminiVoice = o.optInt("geminiVoice", 0)
        ts.music = o.optBoolean("music", true)
        ts.stock = o.optString("stock", "pixabay")
        ts.animation = o.optBoolean("animation", false)
        ts.covers = o.optBoolean("covers", true)
        ts.blur = o.optBoolean("blur", true)
        ts.title = o.optString("title", "")
        ts.musicStyle = o.optInt("musicStyle", -1)
        val arr = o.optJSONArray("scenes")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val so = arr.getJSONObject(i)
                val sc = TopicScene(so.optString("say", ""), so.optString("search", ""), so.optString("work", ""))
                sc.coverOff = so.optBoolean("coverOff", false)
                val own = so.optString("own", "")
                if (own.isNotEmpty()) sc.own = Uri.parse(own)
                ts.scenes.add(sc)
            }
        }
    } catch (e: Exception) {
        AppLog.err("видео по теме", e)
    }
}

// Готовый, но не сохранённый ролик лежит на диске: после перезапуска показываем его снова.
private fun restoreTopicResult(ctx: Context, ts: TopicState) {
    val f = topicResultFile(ctx)
    if (ts.result == null && !ts.building && f.exists() && f.length() > 0L) {
        ts.result = f
        ts.status = "Найден несохранённый ролик. Посмотри его и сохрани в галерею."
    }
}

// Скачивает во временный файл и переименовывает, чтобы оборванная загрузка не выглядела готовой.
// Похож ли файл на видео по первым байтам: mp4 и mov начинаются с «ftyp» и подобных, webm с метки EBML.
// Страница ошибки или обрезанный файл не пройдут, и их не придётся открывать.
private fun looksLikeVideo(f: File): Boolean {
    try {
        if (!f.exists() || f.length() < 4096L) return false
        val h = ByteArray(12)
        f.inputStream().use { if (it.read(h) < 12) return false }
        val tag = String(h, 4, 4, Charsets.ISO_8859_1)
        if (tag == "ftyp" || tag == "moov" || tag == "mdat" || tag == "free" || tag == "wide" || tag == "skip") return true
        return h[0] == 0x1A.toByte() && h[1] == 0x45.toByte() && h[2] == 0xDF.toByte() && h[3] == 0xA3.toByte()
    } catch (e: Exception) {
        return false
    }
}

private fun cachedDownload(url: String, dest: File) {
    val video = dest.name.endsWith(".mp4")
    // Из кэша берём только целый файл. Раньше брался любой непустой, и один испорченный скачанный ролик ломал сцену насовсем.
    if (dest.exists() && dest.length() > 0L && (!video || looksLikeVideo(dest))) return
    dest.delete()
    val part = File(dest.parentFile, dest.name + ".part")
    part.delete()
    downloadTo(url, part)
    if (!part.renameTo(dest)) {
        part.copyTo(dest, overwrite = true)
        part.delete()
    }
    if (video && !looksLikeVideo(dest)) {
        dest.delete()
        throw Exception("сервис вернул не видео")
    }
}

// Подбирает и скачивает ролик для сцены. Если он не скачался или не открывается, убирает его из кэша и берёт другой (до трёх попыток).
private suspend fun fetchSceneClip(
    ctx: Context, work: File, ts: TopicState, sc: TopicScene, i: Int, need: Long,
    used: MutableSet<Long>, stockKey: String, quality: Int
): Uri {
    val pickFile = File(work, "pick_" + sha1Short(ts.stock + "|" + i + "|" + sc.search + "|" + sc.say) + ".txt")
    var lastError = ""
    for (attempt in 0 until 3) {
        currentCoroutineContext().ensureActive()
        var pick: StockPick? = if (attempt == 0) sc.cands.getOrNull(sc.candIdx) else null
        if (pick == null && attempt == 0 && pickFile.exists()) {
            val parts3 = pickFile.readText().split("|", limit = 3)
            val pid = parts3.getOrNull(0)?.toLongOrNull()
            val pdur = parts3.getOrNull(1)?.toLongOrNull()
            val purl = parts3.getOrNull(2)?.trim() ?: ""
            if (pid != null && pdur != null && purl.isNotEmpty()) pick = StockPick(pid, purl, pdur)
        }
        if (pick == null) {
            val query = sc.search.ifBlank { ts.topic.ifBlank { "nature" } }
            pick = withContext(Dispatchers.IO) { stockPick(ts.stock, stockKey, query, need, used, quality, ts.animation) }
            if (pick == null) pick = withContext(Dispatchers.IO) { stockPick(ts.stock, stockKey, "nature landscape", need, used, quality, ts.animation) }
            if (pick != null) pickFile.writeText(pick.id.toString() + "|" + pick.durMs + "|" + pick.url)
        }
        val pk = pick ?: throw Exception("Не нашёл видео для сцены ${i + 1}. Измени слова для поиска.")
        val src = File(work, "s_" + sha1Short(pk.url) + ".mp4")
        try {
            withContext(Dispatchers.IO) { cachedDownload(pk.url, src) }
            val uri = Uri.fromFile(src)
            if (withContext(Dispatchers.IO) { readDuration(ctx, uri) } > 0L) return uri
            lastError = "файл не открывается"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = e.message ?: "ошибка скачивания"
        }
        AppLog.info("видео по теме", "ролик для сцены " + (i + 1) + " не подошёл (" + lastError + "), попытка " + (attempt + 1))
        src.delete()
        File(src.path + ".part").delete()
        pickFile.delete()
        used.add(pk.id)
    }
    throw Exception("Не удалось открыть видео для сцены ${i + 1} ($lastError). Проверь интернет и VPN и нажми «Собрать видео» ещё раз.")
}

suspend fun topicBuild(ctx: Context, p: Project, ts: TopicState) {
    val scenes = ts.scenes.toList().filter { it.say.isNotBlank() }
    val tmp = ArrayList<File>()
    fun say(msg: String, prog: Float) {
        ts.status = msg
        ts.progress = prog
    }
    ts.building = true
    ts.error = ""
    ts.result?.delete()
    topicResultFile(ctx).delete()
    ts.result = null
    val work = topicWorkDir(ctx)
    try {
        if (scenes.isEmpty()) throw Exception("Сначала напиши сценарий.")
        val stockKey = if (ts.stock == "pexels") p.pexelsKey else p.pixabayKey
        if (stockKey.isBlank() && scenes.any { it.own == null }) {
            throw Exception(if (ts.stock == "pexels") "Вставь ключ Pexels в Настройках." else "Вставь ключ Pixabay в Настройках: он бесплатный.")
        }
        val started = System.currentTimeMillis()
        val n = scenes.size
        val engine = ts.voiceId
        // 1) голос по сценам
        if (engine == "gemini") {
            if (p.geminiKey.isBlank()) throw Exception("Для голоса Gemini нужен ключ Gemini в Настройках.")
        } else if (!Piper.ready(ctx, engine)) {
            say("Скачиваю голос…", 0.01f)
            withContext(Dispatchers.IO) { Piper.download(ctx, engine) { pct -> say("Скачиваю голос: $pct%", 0.01f + 0.04f * pct / 100f) } }
        }
        val voiceFiles = ArrayList<File>()
        val voiceMs = ArrayList<Long>()
        for ((i, sc) in scenes.withIndex()) {
            currentCoroutineContext().ensureActive()
            val vKey = sha1Short(engine + "|" + (if (engine == "gemini") ts.geminiVoice.toString() else "") + "|" + sc.say)
            val vf = File(work, "v_$vKey.wav")
            val vm = File(work, "v_$vKey.ms")
            val cachedMs = if (vf.exists() && vf.length() > 0L && vm.exists()) (vm.readText().trim().toLongOrNull() ?: 0L) else 0L
            if (cachedMs > 0L) {
                say("Озвучка сцены ${i + 1} из $n уже готова", 0.05f + 0.25f * i / n)
                voiceFiles.add(vf)
                voiceMs.add(cachedMs)
            } else {
                say("Озвучиваю: сцена ${i + 1} из $n", 0.05f + 0.25f * i / n)
                val r = speakScene(ctx, p, ts, i, n, sc.say) { m, f -> say(m, f) }
                r.file.copyTo(vf, overwrite = true)
                vm.writeText(r.ms.toString())
                voiceFiles.add(vf)
                voiceMs.add(r.ms)
            }
        }
        // 2) ролики и 3) отрисовка кусков с субтитрами вашим стилем
        val used = HashSet<Long>()
        val parts = ArrayList<File>()
        val partMs = ArrayList<Long>()
        val sceneMs = ArrayList<Long>()
        for ((i, sc) in scenes.withIndex()) {
            currentCoroutineContext().ensureActive()
            val need = voiceMs[i] + 500L
            val srcUri: Uri
            var isImage = false
            val own = sc.own
            if (own != null) {
                say("Беру твоё видео: сцена ${i + 1} из $n", 0.3f + 0.1f * i / n)
                srcUri = own
            } else {
                var coverUrl = if (ts.covers && !sc.coverOff) sc.coverUrl else ""
                if (coverUrl.isBlank() && ts.covers && !sc.coverOff && sc.work.isNotBlank() && sc.cands.isEmpty()) {
                    coverUrl = withContext(Dispatchers.IO) { anilistCover(sc.work) } ?: ""
                }
                if (coverUrl.isNotBlank()) {
                    say("Беру обложку: сцена ${i + 1} из $n", 0.3f + 0.1f * i / n)
                    val cf = File(work, "c_" + sha1Short(coverUrl) + ".jpg")
                    withContext(Dispatchers.IO) { cachedDownload(coverUrl, cf) }
                    srcUri = Uri.fromFile(cf)
                    isImage = true
                } else {
                    say("Подбираю видео: сцена ${i + 1} из $n", 0.3f + 0.1f * i / n)
                    srcUri = fetchSceneClip(ctx, work, ts, sc, i, need, used, stockKey, p.quality)
                }
            }
            val rawDur = if (isImage) need else readDuration(ctx, srcUri)
            if (rawDur <= 0L) throw Exception("Не удалось открыть видео для сцены ${i + 1}.")
            val clipMs = rawDur.coerceAtLeast(1000L)
            // у длинного видео берём случайный отрывок, чтобы сцены не повторялись
            val startBase = if (!isImage && clipMs > need + 1500L) (Math.random() * (clipMs - need - 1000L)).toLong() else 0L
            // подписи сцены: делим текст на короткие строки по времени голоса
            val subEnd = maxOf(voiceMs[i] - 200L, 600L)
            val sub = buildSubs(listOf(Seg(150L, subEnd, sc.say)), 0L, voiceMs[i] + 1000L, false)
            var done = 0L
            var sceneTotal = 0L
            var k = 0
            while (done < voiceMs[i] + 200L && k < 4) {
                currentCoroutineContext().ensureActive()
                say("Монтирую: сцена ${i + 1} из $n", 0.4f + 0.5f * i / n)
                val take = (if (isImage) need - done else minOf(clipMs - startBase, need - done)).coerceAtLeast(700L)
                val tp = Project()
                cloneSettings(p, tp)
                tp.uri = srcUri
                tp.durMs = clipMs
                tp.cropFill = !ts.blur
                tp.burnSubs = true
                tp.fxBlur = ts.blur
                tp.fxSat = false
                tp.layout = 0
                tp.segs.clear()
                for (t in sub) {
                    if (t.second > done && t.first < done + take) {
                        tp.segs.add(Seg(maxOf(t.first - done, 0L) + startBase, minOf(t.second - done, take) + startBase, t.third))
                    }
                }
                val title = if (i == 0 && k == 0 && p.fxTitle) ts.title else ""
                val out = File(ctx.cacheDir, "topic_part_${i}_$k.mp4")
                val range = startBase to (startBase + take)
                try {
                    withContext(Dispatchers.Main) { runTransformer(ctx, if (isImage) buildImageItem(tp, srcUri, take, title, i) else buildClipItem(tp, range, title, 1f, true), out) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.err("видео по теме", e)
                    tp.safe.add(startBase)
                    withContext(Dispatchers.Main) { runTransformer(ctx, if (isImage) buildImageItem(tp, srcUri, take, title, i) else buildClipItem(tp, range, title, 1f, true), out) }
                }
                tmp.add(out)
                val actual = readDuration(ctx, Uri.fromFile(out)).coerceAtLeast(300L)
                parts.add(out)
                partMs.add(actual)
                sceneTotal += actual
                done += take
                k++
            }
            sceneMs.add(sceneTotal)
        }
        // 4) звук: голос сцен точно по времени кусков и, по желанию, музыка
        say("Собираю звук…", 0.92f)
        val totalMs = sceneMs.sum()
        val aac = withContext(Dispatchers.Default) {
            val first = readWav(voiceFiles[0]) ?: throw Exception("не удалось прочитать озвучку")
            val rate = first.rate
            val combined = FloatArray((totalMs * rate / 1000L).toInt() + rate)
            var startMs = 0L
            for (i in scenes.indices) {
                val w = readWav(voiceFiles[i])
                if (w != null) {
                    val mono = if (w.channels <= 1) w.data else FloatArray(w.data.size / w.channels) { idx ->
                        var s = 0f
                        for (c in 0 until w.channels) s += w.data[idx * w.channels + c]
                        s / w.channels
                    }
                    val off = (startMs * rate / 1000L).toInt()
                    val len = minOf(mono.size, combined.size - off)
                    if (len > 0) System.arraycopy(mono, 0, combined, off, len)
                }
                startMs += sceneMs[i]
            }
            var music: FloatArray? = null
            if (ts.music) {
                val style = if (ts.musicStyle >= 0) ts.musicStyle else 3
                music = readWav(genMusic(ctx, style, (totalMs / 1000L + 2L).toInt()))?.data
            }
            encodeAac(mixAudio(Wav(combined, 1, rate), music, totalMs))
        }
        say("Склеиваю ролик…", 0.96f)
        val out = topicResultFile(ctx)
        tmp.add(out)
        withContext(Dispatchers.IO) { muxFiles(parts, out, aac, partMs.map { it * 1000L }) }
        // в галерею не сохраняем: сначала пользователь смотрит ролик на вкладке «Видео»
        tmp.remove(out)
        ts.result = out
        work.deleteRecursively()
        say("Ролик готов за ${(System.currentTimeMillis() - started) / 1000} с. Открой вкладку «Видео», посмотри его и сохрани в галерею.", 1f)
        p.status = ts.status
    } catch (e: CancellationException) {
        ts.status = "Остановлено."
        throw e
    } catch (e: Exception) {
        AppLog.err("видео по теме", e)
        ts.error = friendlyError(e)
        throw e
    } finally {
        ts.building = false
        for (f in tmp) f.delete()
    }
}

// ---------- озвучка одной сцены
// Отдельные потоки для голоса: автопилот и другие задачи не занимают их.
private val ttsPool = Executors.newFixedThreadPool(2) { r -> Thread(r, "kliper-tts") }.asCoroutineDispatcher()
private val ttsScope = CoroutineScope(SupervisorJob() + ttsPool)

// Озвучивает сцену с таймаутом и живым счётчиком секунд в статусе. Если голос не ответил, сборка останавливается с понятной ошибкой,
// а не висит молча. Сборку можно остановить и кнопкой: ожидание прерывается сразу.
private suspend fun speakScene(ctx: Context, p: Project, ts: TopicState, i: Int, n: Int, text: String, say: (String, Float) -> Unit): Spoken {
    val engine = ts.voiceId
    val limitMs = if (engine == "gemini") 270000L else 240000L
    val t0 = System.currentTimeMillis()
    val note = AtomicReference("")
    AppLog.info("видео по теме", "озвучка сцены ${i + 1} из $n: старт, голос $engine")
    val work = ttsScope.async {
        if (engine == "gemini") {
            geminiSpeak(ctx, p.geminiKey, GEMINI_VOICES[ts.geminiVoice.coerceIn(0, GEMINI_VOICES.size - 1)].id, 1, 1, text, limitMs - 20000L) { m -> note.set(m) }
        } else {
            piperSpeak(ctx, engine, text, 1.0f, 0) { }
        }
    }
    val ticker = CoroutineScope(currentCoroutineContext()).launch {
        while (true) {
            delay(1000L)
            val sec = (System.currentTimeMillis() - t0) / 1000L
            val extra = note.get()
            say("Озвучиваю: сцена ${i + 1} из $n, идёт $sec с" + (if (extra.isEmpty()) "" else ". $extra"), 0.05f + 0.25f * i / n)
        }
    }
    try {
        val r = withTimeoutOrNull(limitMs) { work.await() }
        if (r == null) {
            AppLog.err("видео по теме", "озвучка сцены ${i + 1} не ответила за ${limitMs / 1000L} с")
            throw Exception("Озвучка сцены ${i + 1} не ответила за ${limitMs / 1000L} с. Телефон занят или нет связи с голосом. Попробуй ещё раз или выбери другой голос.")
        }
        AppLog.info("видео по теме", "озвучка сцены ${i + 1} из $n: готово за ${(System.currentTimeMillis() - t0) / 1000L} с")
        return r
    } finally {
        ticker.cancel()
        if (work.isActive) work.cancel()
    }
}

// ---------- карточка на вкладке «Видео»
@Composable
fun TopicCard(p: Project) {
    val ctx = LocalContext.current
    val ts = AppState.topic
    val busy = ts.building || AppState.manga.working
    LaunchedEffect(Unit) {
        loadTopicDraft(ctx, ts)
        restoreTopicResult(ctx, ts)
        snapshotFlow { draftJson(ts) }.collect { text ->
            if (!ts.building) {
                withContext(Dispatchers.IO) {
                    try {
                        File(ctx.filesDir, "topic_draft.json").writeText(text)
                    } catch (e: Exception) {
                    }
                }
            }
        }
    }
    var pendingScene by remember { mutableIntStateOf(-1) }
    val pickOne = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
            }
            val target = ts.scenes.getOrNull(pendingScene)
            if (target != null) target.own = uri
        }
        pendingScene = -1
    }
    val pickMany = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        for ((k, u) in uris.withIndex()) {
            try {
                ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
            }
            val target = ts.scenes.getOrNull(k)
            if (target != null) target.own = u
        }
    }
    CardBox {
        Label("ВИДЕО ПО ТЕМЕ")
        Text("Напиши тему: ИИ придумает сценарий, подберёт ролики со стока, озвучит их и добавит субтитры вашим стилем.", color = Mu, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = ts.topic,
            onValueChange = { ts.topic = it.take(300) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 4,
            placeholder = { Text("Тема ролика, например: 5 фактов о космосе", color = Mu) }
        )
        Spacer(Modifier.height(10.dp))
        Text("Длина", color = Tx, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        Segmented(listOf("30 с", "45 с", "60 с"), listOf(30, 45, 60).indexOf(ts.lengthSec)) { if (!busy) ts.lengthSec = listOf(30, 45, 60)[it] }
        Spacer(Modifier.height(10.dp))
        Text("Голос", color = Tx, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        ChipRow {
            for ((id, name) in Piper.voices) Chip(name, ts.voiceId == id) { if (!busy) ts.voiceId = id }
            Chip("Gemini", ts.voiceId == "gemini") { if (!busy) ts.voiceId = "gemini" }
        }
        if (ts.voiceId == "gemini") {
            Spacer(Modifier.height(8.dp))
            Text("Голос Gemini", color = Mu, fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
            ChipRow {
                for ((gi, gv) in GEMINI_VOICES.withIndex()) Chip(gv.label, ts.geminiVoice == gi) { if (!busy) ts.geminiVoice = gi }
            }
        }
        Spacer(Modifier.height(10.dp))
        Segmented(listOf("Без музыки", "С музыкой"), if (ts.music) 1 else 0) { if (!busy) ts.music = it == 1 }
        Spacer(Modifier.height(10.dp))
        Text("Откуда ролики", color = Tx, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        ChipRow {
            Chip("Pixabay", ts.stock == "pixabay") { if (!busy) ts.stock = "pixabay" }
            Chip("Pexels", ts.stock == "pexels") { if (!busy) ts.stock = "pexels" }
        }
        if (ts.stock == "pixabay") {
            Spacer(Modifier.height(10.dp))
            Text("Тип роликов", color = Tx, fontSize = 14.sp)
            Spacer(Modifier.height(6.dp))
            Segmented(listOf("Любые", "Анимация"), if (ts.animation) 1 else 0) { if (!busy) ts.animation = it == 1 }
        }
        Spacer(Modifier.height(10.dp))
        Text("Обложки аниме и манги (AniList)", color = Tx, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        Segmented(listOf("Да", "Нет"), if (ts.covers) 0 else 1) { if (!busy) ts.covers = it == 0 }
        Spacer(Modifier.height(10.dp))
        Text("Кадр", color = Tx, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        Segmented(listOf("Целиком, фон размыт", "Обрезать по центру"), if (ts.blur) 0 else 1) { if (!busy) ts.blur = it == 0 }
        Spacer(Modifier.height(12.dp))
        Primary(if (ts.scripting) "ИИ пишет сценарий…" else if (ts.scenes.isEmpty()) "Написать сценарий" else "Написать заново") {
            if (!busy && !ts.scripting) topicWriteScript(p, ts)
        }
        if (ts.error.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(ts.error, color = Err, fontSize = 13.sp)
        }
        if (ts.scenes.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Label("СЦЕНАРИЙ")
            if (ts.title.isNotBlank()) Text(ts.title, color = Tx, fontSize = 16.sp)
            Spacer(Modifier.height(4.dp))
            Text("Для топов и обзоров аниме выбери свои видео, например отрывки серий: на стоке аниме нет. Сцены без своего видео возьмут ролик со стока.", color = Mu, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Secondary("Выбрать свои видео по порядку сцен") { if (!busy) pickMany.launch(arrayOf("video/*")) }
            Spacer(Modifier.height(8.dp))
            Secondary(if (ts.finding) "Подбираю ролики…" else "Подобрать ролики и показать превью") { if (!busy && !ts.finding) topicFindClips(p, ts) }
            Spacer(Modifier.height(10.dp))
            for ((i, sc) in ts.scenes.toList().withIndex()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Сцена ${i + 1}", color = Mu, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    if (ts.scenes.size > 2) {
                        RawText(
                            "✕", color = Mu, fontSize = 16.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { if (!busy) ts.scenes.remove(sc) }.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                OutlinedTextField(
                    value = sc.say,
                    onValueChange = { sc.say = it.take(400) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 6
                )
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = sc.search,
                    onValueChange = { sc.search = it.take(80) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Что искать в видеотеке, по-английски", color = Mu) }
                )
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = sc.work,
                    onValueChange = { sc.work = it.take(80) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Название тайтла для обложки, по-английски (по желанию)", color = Mu) }
                )
                Spacer(Modifier.height(6.dp))
                val shown = sc.thumb
                if (shown != null && sc.own == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            bitmap = shown,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.width(72.dp).height(128.dp).clip(RoundedCornerShape(10.dp))
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            if (sc.coverUrl.isNotBlank()) {
                                Text("Обложка из AniList", color = Mu, fontSize = 12.sp)
                                Spacer(Modifier.height(6.dp))
                                ChipRow {
                                    Chip("Без обложки", false) {
                                        if (!busy) {
                                            sc.coverOff = true
                                            sc.coverUrl = ""
                                            sc.thumb = null
                                        }
                                    }
                                }
                            } else if (sc.cands.isNotEmpty()) {
                                Text("Ролик ${sc.candIdx + 1} из ${sc.cands.size}", color = Mu, fontSize = 12.sp)
                                Spacer(Modifier.height(6.dp))
                                if (sc.cands.size > 1) {
                                    ChipRow {
                                        Chip("Другой ролик", false) {
                                            if (!busy) {
                                                sc.candIdx = (sc.candIdx + 1) % sc.cands.size
                                                val c = sc.cands[sc.candIdx]
                                                AppState.io.launch { sc.thumb = loadThumb(c.thumb) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                val ownUri = sc.own
                ChipRow {
                    Chip(if (ownUri == null) "Своё видео для сцены" else "Заменить своё видео", ownUri != null) {
                        if (!busy) {
                            pendingScene = i
                            pickOne.launch(arrayOf("video/*"))
                        }
                    }
                    if (ownUri != null) Chip("Убрать своё видео", false) { if (!busy) sc.own = null }
                }
                if (ownUri != null) Text(uriLabel(ownUri), color = Mu, fontSize = 12.sp, maxLines = 1)
                Spacer(Modifier.height(10.dp))
            }
            Text("ИИ мог ошибиться в фактах. Прочитай сценарий и поправь, прежде чем выкладывать ролик.", color = Mu, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            Primary(if (busy) "Идёт работа…" else "Собрать видео") {
                if (!busy) {
                    ts.error = ""
                    val needStock = ts.scenes.any { it.own == null }
                    if (needStock && ts.stock == "pexels" && p.pexelsKey.isBlank()) {
                        ts.error = "Вставь ключ Pexels в Настройках."
                    } else if (needStock && ts.stock != "pexels" && p.pixabayKey.isBlank()) {
                        ts.error = "Вставь ключ Pixabay в Настройках: он бесплатный."
                    } else if (ts.voiceId == "gemini" && p.geminiKey.isBlank()) {
                        ts.error = "Для голоса Gemini нужен ключ Gemini в Настройках."
                    } else {
                        ts.building = true
                        ts.status = "Начинаю…"
                        ts.progress = 0f
                        startWork(ctx, "topic")
                    }
                }
            }
        }
        if (ts.building) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { ts.progress },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(9.dp)),
                color = Ac2,
                trackColor = S1
            )
            val eta = etaText(ts.progress)
            if (eta.isNotEmpty()) Text(eta, color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(8.dp))
            Secondary("Остановить") { ts.job?.cancel() }
        }
        if (ts.status.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(ts.status, color = Ac2, fontSize = 13.sp)
        }
        val ready = ts.result
        if (ready != null && !ts.building) TopicResult(ts, ready)
    }
}

// Просмотр готового ролика до сохранения: можно посмотреть, сохранить в галерею или не сохранять.
@Composable
private fun TopicResult(ts: TopicState, file: File) {
    val ctx = LocalContext.current
    val player = remember(file) {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    var saving by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    Spacer(Modifier.height(12.dp))
    Label("ГОТОВЫЙ РОЛИК")
    AndroidView(
        factory = { c ->
            PlayerView(c).apply {
                this.player = player
                useController = true
            }
        },
        modifier = Modifier.fillMaxWidth().height(420.dp).clip(RoundedCornerShape(14.dp))
    )
    Spacer(Modifier.height(6.dp))
    Text("Ролик пока не сохранён. Он останется здесь, даже если закрыть приложение, пока ты не сохранишь его в галерею или не нажмёшь «Не сохранять».", color = Mu, fontSize = 12.sp)
    if (msg.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        Text(msg, color = Err, fontSize = 13.sp)
    }
    Spacer(Modifier.height(8.dp))
    Primary(if (saving) "Сохраняю…" else "Сохранить в галерею") {
        if (!saving) {
            saving = true
            msg = ""
            AppState.io.launch {
                val ok = try {
                    saveToGallery(ctx, file, "topic_${System.currentTimeMillis() / 1000}.mp4")
                } catch (e: Exception) {
                    AppLog.err("видео по теме", e)
                    false
                }
                if (ok) {
                    ts.result = null
                    ts.status = "Сохранено в галерею, папка Movies/Klipper."
                } else {
                    saving = false
                    msg = "Не удалось сохранить. Попробуй ещё раз."
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Secondary(if (sure) "Точно не сохранять? Нажми ещё раз" else "Не сохранять") {
        if (!saving) {
            if (sure) {
                file.delete()
                ts.result = null
                ts.status = "Ролик удалён, в галерею не сохранён."
            } else {
                sure = true
            }
        }
    }
}
