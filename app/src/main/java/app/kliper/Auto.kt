package app.kliper

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Автопилот стримов: Termux пишет стрим кусками в папку, Клипер сам берёт готовые куски,
// распознаёт речь, оценивает моменты через ИИ и режет лучшие в архив.
class AutoState {
    var folder by mutableStateOf("")
    var running by mutableStateOf(false)
    var status by mutableStateOf("")
    var minIdx by mutableIntStateOf(1)
    var perIdx by mutableIntStateOf(1)
    var deleteDone by mutableStateOf(false)
    var made by mutableIntStateOf(0)
    val log = mutableStateListOf<String>()
    var job: Job? = null
    val links = mutableStateListOf<String>()
    val durs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    val active: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet<String>())
    private var loaded = false
    private val fails = HashMap<String, Int>()

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val sp = ctx.getSharedPreferences("kliper_auto", 0)
        folder = sp.getString("folder", "") ?: ""
        minIdx = sp.getInt("minIdx", 1)
        perIdx = sp.getInt("perIdx", 1)
        deleteDone = sp.getBoolean("deleteDone", false)
        links.clear()
        links.addAll((sp.getString("links", "") ?: "").split("\n").filter { it.isNotBlank() })
    }

    fun save(ctx: Context) {
        ctx.getSharedPreferences("kliper_auto", 0).edit()
            .putString("folder", folder)
            .putInt("minIdx", minIdx)
            .putInt("perIdx", perIdx)
            .putBoolean("deleteDone", deleteDone)
            .putString("links", links.joinToString("\n"))
            .apply()
    }

    private var lastSay = ""

    fun say(t: String) {
        status = t
        // Одинаковые подряд сообщения (например, нет связи каждую минуту) не засоряют журнал.
        if (t == lastSay) return
        lastSay = t
        AppLog.info("авто", t)
        log.add(0, SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()) + " " + t)
        while (log.size > 8) log.removeAt(log.size - 1)
    }

    fun isDone(ctx: Context, key: String): Boolean {
        val set = ctx.getSharedPreferences("kliper_auto", 0).getStringSet("done", emptySet()) ?: emptySet()
        return set.contains(key)
    }

    fun markDone(ctx: Context, key: String) {
        val sp = ctx.getSharedPreferences("kliper_auto", 0)
        val set = HashSet<String>(sp.getStringSet("done", emptySet()) ?: emptySet())
        set.add(key)
        sp.edit().putStringSet("done", set).apply()
    }

    fun fail(key: String): Int {
        val n = (fails[key] ?: 0) + 1
        fails[key] = n
        return n
    }
}

class AutoFile(val uri: Uri, val name: String, val modified: Long, val size: Long, val file: File? = null) {
    val key: String get() = name + "|" + size
}

fun listAutoFolder(ctx: Context, tree: Uri): List<AutoFile> {
    val out = ArrayList<AutoFile>()
    try {
        val docId = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val cur = ctx.contentResolver.query(children, cols, null, null, null)
        if (cur != null) {
            cur.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: ""
                    val mime = c.getString(4) ?: ""
                    val isVideo = mime.startsWith("video/") || name.endsWith(".mp4", true) || name.endsWith(".ts", true) || name.endsWith(".mkv", true)
                    if (name.isNotEmpty() && isVideo) {
                        out.add(AutoFile(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), name, c.getLong(2), c.getLong(3)))
                    }
                }
            }
        }
    } catch (e: Exception) {
    }
    return out
}

// Обрабатывает один готовый кусок записи. Возвращает число сделанных клипов.
suspend fun autoProcess(ctx: Context, base: Project, f: AutoFile, a: AutoState): Int {
    val p = Project()
    p.groqKey = base.groqKey
    p.dict = base.dict
    p.kind = if (base.kind == 0) 2 else base.kind
    p.clipSec = base.clipSec
    p.cropFill = base.cropFill
    p.burnSubs = base.burnSubs
    p.style = base.style
    p.quality = base.quality
    p.autoCorrect = base.autoCorrect
    p.mainOnly = base.mainOnly
    p.layout = base.layout
    p.fxKaraoke = base.fxKaraoke
    p.fxPop = base.fxPop
    p.fxZoom = base.fxZoom
    p.fxBar = base.fxBar
    p.fxBlur = base.fxBlur
    p.fxSat = base.fxSat
    p.fxSatStyle = base.fxSatStyle
    p.fxSatSize = base.fxSatSize
    p.asrMode = 1
    p.uri = f.uri
    p.name = f.name
    p.durMs = a.durs[f.name] ?: readDuration(ctx, f.uri)
    if (p.durMs < 30000L) {
        a.say("Пропускаю " + f.name + ": короткий или не читается")
        return 0
    }
    a.say("Распознаю речь: " + f.name)
    cloudTranscribe(ctx, p, f.uri)
    if (p.segs.isEmpty()) {
        a.say("В " + f.name + " нет речи, пропускаю")
        return 0
    }
    if (p.autoCorrect) {
        a.say("Правлю текст")
        try {
            aiCorrect(ctx, p)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            a.say("Правка текста не вышла: " + friendlyError(e))
        }
    }
    val clips = planClips(p.durMs, p.clipSec * 1000L, emptyList(), p.segs.map { it.endMs })
    p.rateTargets = clips
    a.say("ИИ оценивает клипов: " + clips.size)
    aiRate(p, clips)
    val minScore = intArrayOf(6, 7, 8)[a.minIdx.coerceIn(0, 2)]
    val per = intArrayOf(2, 3, 5)[a.perIdx.coerceIn(0, 2)]
    val good = clips
        .filter { (p.rates[it.first]?.score ?: 0) >= minScore }
        .sortedByDescending { p.rates[it.first]?.score ?: 0 }
        .take(per)
        .sortedBy { it.first }
    if (good.isEmpty()) {
        a.say("В " + f.name + " ничего достойного не нашёл")
        return 0
    }
    a.say("Ищу вебку и лица")
    safePrepare(ctx, p, good)
    val stamp = System.currentTimeMillis() / 1000
    var n = 0
    for (g in good) {
        currentCoroutineContext().ensureActive()
        n++
        val title = p.rates[g.first]?.title ?: ""
        a.say("Режу клип " + n + " из " + good.size)
        val out = File(ctx.cacheDir, "auto_" + n + ".mp4")
        try {
            withContext(Dispatchers.Main) { runTransformer(ctx, buildClipItem(p, g, title), out) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!p.safe.add(g.first)) throw e
            p.plans.remove(g.first)
            a.say("Эффекты не вышли, режу обычно")
            withContext(Dispatchers.Main) { runTransformer(ctx, buildClipItem(p, g, title), out) }
        }
        saveToGallery(ctx, out, "stream_" + stamp + "_" + n + ".mp4")
        a.made++
    }
    a.say("Готово: " + f.name + ", клипов " + n)
    return n
}

fun listLocalDir(dir: File): List<AutoFile> {
    val out = ArrayList<AutoFile>()
    val fs = dir.listFiles() ?: return out
    for (f in fs) {
        if (f.isFile) out.add(AutoFile(Uri.fromFile(f), f.name, f.lastModified(), f.length(), f))
    }
    return out
}

suspend fun autoLoop(ctx: Context, base: Project, a: AutoState) {
    val dir = streamsDir(ctx)
    a.say("Автопилот запущен")
    coroutineScope {
        val watchers = a.links.toList().map { link ->
            launch {
                try {
                    watchLink(a, link, dir)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    a.say(link.takeLast(30) + ": " + friendlyError(e))
                }
            }
        }
        processLoop(ctx, base, a, dir)
        for (w in watchers) w.cancel()
    }
}

private suspend fun processLoop(ctx: Context, base: Project, a: AutoState, dir: File) {
    while (currentCoroutineContext().isActive && a.running) {
        val tree = if (a.folder.isEmpty()) null else Uri.parse(a.folder)
        val now = System.currentTimeMillis()
        val all = ArrayList<AutoFile>()
        if (tree != null) all.addAll(listAutoFolder(ctx, tree))
        all.addAll(listLocalDir(dir))
        val ready = all
            .filter { it.size > 0L && !a.active.contains(it.name) && now - it.modified > 90000L && !a.isDone(ctx, it.key) }
            .sortedBy { it.modified }
        if (ready.isEmpty()) {
            if (a.links.isEmpty() || a.status.isEmpty()) a.status = "Жду новые куски записи"
            delay(30000L)
            continue
        }
        for (f in ready) {
            if (!a.running) break
            try {
                autoProcess(ctx, base, f, a)
                a.markDone(ctx, f.key)
                // Куски, которые скачало само приложение, это временные файлы: после обработки они не нужны.
                if (f.file != null) {
                    f.file.delete()
                } else if (a.deleteDone) {
                    try {
                        DocumentsContract.deleteDocument(ctx.contentResolver, f.uri)
                    } catch (e: Exception) {
                        a.say("Не смог удалить " + f.name)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                a.say("Ошибка в " + f.name + ": " + friendlyError(e))
                if (a.fail(f.key) >= 2) a.markDone(ctx, f.key)
                delay(60000L)
            }
        }
    }
}
