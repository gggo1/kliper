package app.kliper

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

// Автоклип: одна кнопка делает всё. Распознаёт речь, оценивает моменты, режет клипы с эффектами и пишет описания.

class AutoOpts(val count: Int, val minScore: Int)

// Видео в очереди на обработку.
class QItem(val uri: Uri, val name: String) {
    var status by mutableStateOf("ждёт")
}

fun cloneSettings(from: Project, to: Project) {
    to.groqKey = from.groqKey
    to.geminiKey = from.geminiKey
    to.dict = from.dict
    to.kind = from.kind
    to.clipSec = from.clipSec
    to.cropFill = from.cropFill
    to.burnSubs = from.burnSubs
    to.style = from.style
    to.quality = from.quality
    to.autoCorrect = from.autoCorrect
    to.mainOnly = from.mainOnly
    to.layout = from.layout
    to.safeMode = from.safeMode
    to.fxKaraoke = from.fxKaraoke
    to.fxPop = from.fxPop
    to.fxZoom = from.fxZoom
    to.fxBar = from.fxBar
    to.fxTitle = from.fxTitle
    to.fxBlur = from.fxBlur
    to.fxSat = from.fxSat
    to.fxSatStyle = from.fxSatStyle
    to.fxSatSize = from.fxSatSize
    to.csFill = from.csFill
    to.csStroke = from.csStroke
    to.csBgOn = from.csBgOn
    to.csBgColor = from.csBgColor
    to.csSize = from.csSize
    to.csPos = from.csPos
    to.asrMode = 1
}

// Возвращает число готовых клипов. say: что сейчас делаем и доля готовности от 0 до 1.
suspend fun autoClipRun(ctx: Context, base: Project, uri: Uri, name: String, opts: AutoOpts, say: (String, Float) -> Unit): Int {
    val p = Project()
    cloneSettings(base, p)
    p.uri = uri
    p.name = name
    p.durMs = readDuration(ctx, uri)
    if (p.durMs < 15000L) throw Exception("Видео слишком короткое или не читается")
    say("Ищу сохранённый текст…", 0.02f)
    loadTranscript(ctx, p, uri)
    var fresh = false
    // Если Groq недоступен (регион VPN, сеть), работаем без него: речь на телефоне, оценка по правилам.
    var aiOk = true
    if (p.segs.isEmpty()) {
        say("Распознаю речь…", 0.05f)
        val hasModel = File(ctx.filesDir, "model.bin").length() > 30_000_000L
        if (p.groqKey.isBlank()) {
            if (!hasModel) throw Exception("Нет ключа Groq и офлайн-модели. Вставь ключ в Настройках или скачай офлайн-модель.")
            aiOk = false
            say("Ключа Groq нет, распознаю на телефоне (это дольше)…", 0.05f)
            transcribe(ctx, p, uri)
        } else {
            try {
                cloudTranscribe(ctx, p, uri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val m = e.message ?: ""
                if (m.contains("401")) throw e
                AppLog.err("автоклип", e)
                if (!hasModel) {
                    throw Exception(friendlyError(e) + " Можно скачать офлайн-модель в Настройках: тогда речь распознаётся на телефоне без интернета.")
                }
                aiOk = false
                say("Groq недоступен, распознаю на телефоне (это дольше)…", 0.05f)
                transcribe(ctx, p, uri)
            }
        }
        fresh = true
    }
    if (p.segs.isEmpty()) throw Exception("В видео не нашлось речи")
    // Длинное видео: текст правим не весь, а только у выбранных клипов, это экономит токены Groq.
    val lazyCorrect = fresh && p.autoCorrect && aiOk && p.durMs > 25L * 60_000L
    if (fresh && p.autoCorrect && aiOk && !lazyCorrect) {
        say("Правлю текст…", 0.3f)
        try {
            aiCorrect(ctx, p)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.err("автоклип", e)
        }
    }
    val clips = planClips(p.durMs, p.clipSec * 1000L, emptyList(), p.segs.map { it.endMs })
    p.rateTargets = clips
    if (aiOk) {
        say("ИИ оценивает моменты…", 0.4f)
        try {
            aiRate(p, clips)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if ((e.message ?: "").contains("401")) throw e
            AppLog.err("автоклип", e)
            aiOk = false
        }
    } else {
        say("Оцениваю моменты по правилам…", 0.4f)
    }
    // Оценка ИИ важнее всего, громкая речь (смех, крик) добавляет немного баллов. Без ИИ оценка по правилам.
    fun score(c: Pair<Long, Long>): Int = p.rates[c.first]?.score ?: ruleRate(clipText(p, c.first, c.second), (c.second - c.first) / 1000L)
    fun rank(c: Pair<Long, Long>): Float = score(c) * 10f + minOf(excitement(p, c), 3f) * 3f
    var picks = if (aiOk) {
        clips.filter { (p.rates[it.first]?.score ?: 0) >= opts.minScore }.sortedByDescending { rank(it) }.take(opts.count)
    } else {
        clips.sortedByDescending { rank(it) }.take(opts.count)
    }
    if (picks.isEmpty()) picks = clips.sortedByDescending { rank(it) }.take(minOf(opts.count, 2))
    if (picks.isEmpty()) throw Exception("Не нашёл подходящих моментов")
    picks = picks.sortedBy { it.first }
    if (lazyCorrect && aiOk) {
        say("Правлю текст выбранных клипов…", 0.45f)
        try {
            aiCorrectRanges(ctx, p, picks)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.err("автоклип", e)
        }
    }
    say("Ищу вебку и лица…", 0.5f)
    safePrepare(ctx, p, picks)
    val safeName = name.substringAfterLast('/').replace(Regex("[^A-Za-zА-Яа-я0-9_-]"), "_").take(24).ifEmpty { "video" }
    val stamp = System.currentTimeMillis() / 1000
    val made = ArrayList<Pair<String, Pair<Long, Long>>>()
    var n = 0
    for (c in picks) {
        currentCoroutineContext().ensureActive()
        n++
        say("Режу клип $n из ${picks.size}", 0.55f + 0.4f * n / picks.size)
        val title = if (p.fxTitle) (p.rates[c.first]?.title ?: "") else ""
        val out = File(ctx.cacheDir, "ac_$n.mp4")
        try {
            withContext(Dispatchers.Main) { runTransformer(ctx, buildClipItem(p, c, title), out) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.err("автоклип", e)
            if (!p.safe.add(c.first)) throw e
            p.plans.remove(c.first)
            say("Эффекты не вышли, режу обычно", 0.55f + 0.4f * n / picks.size)
            withContext(Dispatchers.Main) { runTransformer(ctx, buildClipItem(p, c, title), out) }
        }
        val fname = "auto_${safeName}_${stamp}_$n.mp4"
        saveToGallery(ctx, out, fname)
        made.add(Pair(fname, c))
    }
    if (aiOk) {
        try {
            say("Пишу описания…", 0.96f)
            val caps = aiCaption(p, picks)
            for ((k, m) in made.withIndex()) {
                val cap = caps.getOrNull(k)
                if (cap != null) CaptionStore.put(m.first, cap)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.err("описания", e)
        }
    }
    say(if (aiOk) "Готово" else "Готово. Groq был недоступен, часть работы сделана без ИИ.", 1f)
    return n
}
