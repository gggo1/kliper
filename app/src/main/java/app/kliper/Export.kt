package app.kliper

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.*
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.TextureOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import java.io.File

class Seg(val startMs: Long, val endMs: Long, text: String, var g: Int = 0) {
    var text by mutableStateOf(text)
    // Голос не основной говорящий (игра, озвучка доната, чужой ролик).
    var other: Boolean = false
}

class Project {
    var uri by mutableStateOf<Uri?>(null)
    var name by mutableStateOf("")
    var durMs by mutableLongStateOf(0L)
    var clipSec by mutableIntStateOf(45)
    var cropFill by mutableStateOf(false)
    var smart by mutableStateOf(true)
    var cuts by mutableStateOf<List<Long>>(emptyList())
    var scanning by mutableStateOf(false)
    var scanProgress by mutableFloatStateOf(0f)
    var progress by mutableFloatStateOf(0f)
    var status by mutableStateOf("")
    var busy by mutableStateOf(false)
    var scanJob: Job? = null
    var scanGen = 0
    val segs = mutableStateListOf<Seg>()
    // Фразы чужих голосов: скрыты из субтитров, пока включено «только основной голос».
    val hidden = mutableStateListOf<Seg>()
    var mainOnly by mutableStateOf(true)
    // Громкость речи по секундам (для оценки ярких моментов).
    var loud: FloatArray = FloatArray(0)
    var transcribing by mutableStateOf(false)
    var trProgress by mutableFloatStateOf(0f)
    var trStatus by mutableStateOf("")
    var trJob: Job? = null
    var modelReady by mutableStateOf(false)
    var modelChecked = false
    var modelStatus by mutableStateOf("")
    var burnSubs by mutableStateOf(true)
    var dict by mutableStateOf("")
    var groqKey by mutableStateOf("")
    var asrMode by mutableIntStateOf(2)
    var partLabel by mutableStateOf(true)
    var montageSec by mutableIntStateOf(45)
    var montageMode by mutableIntStateOf(0)
    var packAudio by mutableStateOf(true)
    // Окно «Идеи от ИИ» на вкладке «Видео»
    var ideaQ by mutableStateOf("")
    var ideaA by mutableStateOf("")
    var ideaBusy by mutableStateOf(false)
    var ideaErr by mutableStateOf("")
    val ideaHistory = ArrayList<Pair<String, String>>()
    val ideaSaved = mutableStateListOf<SavedIdea>()
    val myStyles = mutableStateListOf<MyStyle>()
    var quality by mutableIntStateOf(1)
    var showSettings by mutableStateOf(false)
    var autoCorrect by mutableStateOf(true)
    var autoUnderstand by mutableStateOf(true)
    // Что за материал: 0 авто, 1 аниме, 2 стрим, 3 обычное видео (влияет на промпты ИИ).
    var kind by mutableIntStateOf(0)
    var showHelp by mutableStateOf(false)
    var keepScreen by mutableStateOf(true)
    // Раскладка клипа: 0 авто, 1 обычная, 2 вебка сверху, 3 фокус на лице.
    var layout by mutableIntStateOf(0)
    val plans = HashMap<Long, ClipPlan>()
    var scan: LayoutScan? = null
    var scanKey: String = ""
    // Эффекты для ТикТока (общие настройки).
    var fxKaraoke by mutableStateOf(false)
    var fxPop by mutableStateOf(false)
    var fxZoom by mutableIntStateOf(0)
    var fxBar by mutableStateOf(false)
    var fxTitle by mutableStateOf(false)
    var fxBlur by mutableStateOf(false)
    // Залипалка внизу клипа: вкл, анимация (0 туннель, 1 шарики, 2 блоки, 3 узор, 4 любая), размер (0 узкая, 1 средняя, 2 большая).
    var fxSat by mutableStateOf(false)
    var fxSatStyle by mutableIntStateOf(0)
    var fxSatSize by mutableIntStateOf(1)
    var geminiKey by mutableStateOf("")
    var pexelsKey by mutableStateOf("")
    var pixabayKey by mutableStateOf("")
    // Редактор монтажа: куски по порядку, окно редактора и счётчик номеров кусков.
    val edit = mutableStateListOf<EditSeg>()
    var showEditor by mutableStateOf(false)
    // Музыка в монтаже: файл, громкость (0 тише, 1 средне, 2 громче) и приглушение под голос.
    var editMusic by mutableStateOf<Uri?>(null)
    var editMusicVol by mutableIntStateOf(1)
    var editDuck by mutableStateOf(true)
    var nextSegId = 1L
    // Безопасный режим: без эффектов, раскладок и скорости, только обычная нарезка.
    var safeMode by mutableStateOf(false)
    // Свой стиль субтитров (стиль 3).
    var csFill by mutableIntStateOf(0xFFFFFFFF.toInt())
    var csStroke by mutableIntStateOf(0xFF000000.toInt())
    var csBgOn by mutableStateOf(false)
    var csBgColor by mutableIntStateOf(0xFFFF5C8A.toInt())
    var csSize by mutableFloatStateOf(1f)
    var csPos by mutableIntStateOf(0)
    // Описания клипов, оригиналы фраз до перевода, настройки автоклипа и язык перевода.
    val captions = HashMap<Long, Caption>()
    val orig = HashMap<Long, String>()
    var acCount by mutableIntStateOf(1)
    var acMin by mutableIntStateOf(1)
    var translateLang = "английский"
    // Сдвиг субтитров манги относительно голоса в миллисекундах (плюс: субтитры позже).
    var subLagMs by mutableIntStateOf(90)
    // Ручные настройки клипов: по началу клипа в плане, а при экспорте по началу готового отрезка.
    val custom = HashMap<Long, ClipCustom>()
    val rangeInfo = HashMap<Long, RangeInfo>()
    // Клипы, которые пришлось сделать без эффектов, потому что с ними вышла ошибка.
    val safe = HashSet<Long>()
    var synopsis by mutableStateOf("")

    fun outW(): Int = if (quality == 0) 720 else 1080
    fun outH(): Int = if (quality == 0) 1280 else 1920
    fun scale(): Float = outW() / 1080f
    var aiBusy by mutableStateOf(false)
    var aiStatus by mutableStateOf("")
    var style by mutableIntStateOf(0)
    val rates = mutableStateMapOf<Long, Rate>()
    var rateTargets: List<Pair<Long, Long>> = emptyList()
    var pending: List<Pair<Long, Long>> = emptyList()
    // Ручная подрезка клипов: ключ = начало клипа по плану, значение = сдвиг начала и конца в мс.
    val trims = mutableStateMapOf<Long, Pair<Long, Long>>()
}

object AppState {
    val project = Project()
    val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val manga = MangaState()
    val topic = TopicState()
    val edits = EditsState()
    val auto = AutoState()
    val queue = mutableStateListOf<QItem>()
    var queueRunning by mutableStateOf(false)
    var queueStatus by mutableStateOf("")
    var queueJob: kotlinx.coroutines.Job? = null
}

fun fmt(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

// Итоговые границы клипа с учётом ручной подрезки.
fun effRange(p: Project, c: Pair<Long, Long>): Pair<Long, Long> {
    val d = p.trims[c.first] ?: return c
    val s = c.first + d.first
    val e = c.second + d.second
    if (s < 0L || e - s < 3000L || (p.durMs > 0L && e > p.durMs)) return c
    return Pair(s, e)
}

// Сдвинуть начало и конец клипа; слишком короткий клип (меньше 3 с) и выход за видео не допускаются.
fun trimBy(p: Project, c: Pair<Long, Long>, ds: Long, de: Long) {
    val d = p.trims[c.first] ?: Pair(0L, 0L)
    val nd = Pair(d.first + ds, d.second + de)
    val s = c.first + nd.first
    val e = c.second + nd.second
    if (s < 0L || e - s < 3000L || (p.durMs > 0L && e > p.durMs)) return
    p.trims[c.first] = nd
}

fun readDuration(ctx: Context, uri: Uri): Long {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(ctx, uri)
        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } catch (e: Exception) {
        0L
    } finally {
        r.release()
    }
}

fun saveToGallery(ctx: Context, file: File, name: String): Boolean {
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, name)
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Klipper")
    }
    val target = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    ctx.contentResolver.openOutputStream(target)?.use { out ->
        file.inputStream().use { it.copyTo(out) }
    }
    file.delete()
    return true
}

fun exportClips(ctx: Context, p: Project, ranges: List<Pair<Long, Long>>, onFinished: () -> Unit) {
    val source = p.uri
    if (source == null || ranges.isEmpty()) {
        p.busy = false
        onFinished()
        return
    }
    val queue = ArrayDeque(ranges)
    val stamp = System.currentTimeMillis() / 1000
    var done = 0

    fun next() {
        val r = queue.removeFirstOrNull()
        if (r == null) {
            p.busy = false
            p.progress = 1f
            p.status = "Готово: клипов $done. Они в галерее, папка Movies/Klipper."
            onFinished()
            return
        }
        val n = done + 1
        p.status = "Клип $n из ${ranges.size}…"
        p.progress = done.toFloat() / ranges.size

        val item = MediaItem.Builder()
            .setUri(source)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(r.first)
                    .setEndPositionMs(r.second)
                    .build()
            )
            .build()

        val hook = if (p.fxTitle) (p.rangeInfo[r.first]?.hook ?: "") else ""
        val effects = buildEffects(p, r, hook, if (p.partLabel && ranges.size > 1) "Часть $n/${ranges.size}" else null)
        val edited = EditedMediaItem.Builder(item)
            .setEffects(Effects(emptyList(), effects))
            .build()

        val out = File(ctx.cacheDir, "clip_$n.mp4")
        out.delete()

        val transformer = Transformer.Builder(ctx)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    saveToGallery(ctx, out, "klip_${stamp}_part$n.mp4")
                    done++
                    next()
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    AppLog.err("экспорт", exportException)
                    if (p.safe.add(r.first)) {
                        // Эффекты не получились на этом телефоне: повторяем клип обычным способом.
                        p.plans.remove(r.first)
                        queue.addFirst(r)
                        p.status = "Эффекты не вышли, режу обычно…"
                        next()
                        return
                    }
                    p.busy = false
                    p.status = "Ошибка на клипе $n: ${exportException.message}"
                    onFinished()
                }
            })
            .build()
        transformer.start(edited, out.absolutePath)
    }

    next()
}
