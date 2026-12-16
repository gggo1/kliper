package app.kliper

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// Восстановление после перезапуска: последнее видео, промежуточное распознавание, причина прошлого закрытия.

fun saveLastVideo(ctx: Context, uri: Uri, name: String) {
    ctx.getSharedPreferences("kliper", 0).edit()
        .putString("lastVideoUri", uri.toString())
        .putString("lastVideoName", name)
        .apply()
}

// Возвращает последнее открытое видео, если приложение перезапустилось и ничего не открыто.
// Если доступ к файлу пропал или файл удалён, ничего не делает.
suspend fun restoreLastVideo(ctx: Context, p: Project) {
    if (p.uri != null) return
    val sp = ctx.getSharedPreferences("kliper", 0)
    val s = sp.getString("lastVideoUri", null) ?: return
    val saved = sp.getString("lastVideoName", "") ?: ""
    val uri = Uri.parse(s)
    val granted = ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    if (!granted) return
    val dur = withContext(Dispatchers.IO) { readDuration(ctx, uri) }
    if (dur <= 0L || p.uri != null) return
    p.uri = uri
    p.name = if (saved.isNotEmpty()) saved else (uri.lastPathSegment ?: "видео")
    p.durMs = dur
    loadTranscript(ctx, p, uri)
    loadSynopsis(ctx, p, uri)
    val cached = loadCuts(ctx, uri, dur)
    if (cached != null) p.cuts = cached
    AppLog.info("запуск", "вернул последнее видео: " + p.name + ", " + fmt(dur))
}

// Одна строка про память: по ней видно, не упёрлись ли мы в предел.
fun memLine(ctx: Context): String {
    return try {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val rt = Runtime.getRuntime()
        "память: свободно " + (mi.availMem / 1048576L) + " из " + (mi.totalMem / 1048576L) + " МБ, куча " +
            ((rt.totalMemory() - rt.freeMemory()) / 1048576L) + " из " + (rt.maxMemory() / 1048576L) + " МБ"
    } catch (e: Exception) {
        "память: неизвестно"
    }
}

// Пишет в журнал, почему закрылся прошлый запуск (Android 11 и новее). Каждую запись один раз.
// Если процесс убила система или упал машинный код, в обычном журнале об этом ничего нет.
fun logLastExit(ctx: Context) {
    if (Build.VERSION.SDK_INT < 30) return
    try {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val sp = ctx.getSharedPreferences("kliper", 0)
        val last = sp.getLong("lastExitTs", 0L)
        var newest = last
        val list = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 5).sortedBy { it.timestamp }
        for (e in list) {
            if (e.timestamp <= last) continue
            if (e.timestamp > newest) newest = e.timestamp
            val why = when (e.reason) {
                1 -> "приложение закрылось само"
                2 -> "процесс убит сигналом"
                3 -> "системе не хватило памяти"
                4 -> "сбой приложения"
                5 -> "сбой машинного кода (распознавание, кодек или видео)"
                6 -> "приложение зависло (ANR)"
                9 -> "система закрыла за большой расход ресурсов"
                10 -> "закрыто пользователем"
                11 -> "остановлено пользователем"
                14 -> "заморожено системой"
                16 -> "приложение обновлено"
                else -> "код причины " + e.reason
            }
            val d = e.description ?: ""
            val at = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(e.timestamp))
            AppLog.info("прошлый запуск", "закрыт в " + at + ": " + why + (if (d.isNotEmpty()) " (" + d + ")" else "") + ", занимал " + (e.rss / 1024L) + " МБ")
        }
        if (newest != last) sp.edit().putLong("lastExitTs", newest).apply()
    } catch (e: Throwable) {
    }
}

// Промежуточные файлы распознавания старше трёх суток удаляются при запуске.
fun cleanupPartials(ctx: Context) {
    try {
        val old = System.currentTimeMillis() - 3L * 24L * 60L * 60L * 1000L
        ctx.filesDir.listFiles()?.forEach { if (it.name.startsWith("trpart_") && it.lastModified() < old) it.delete() }
        // Куски эдита остаются в кэше, если приложение убили посреди сборки.
        val dayAgo = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        ctx.cacheDir.listFiles()?.forEach {
            if ((it.name.startsWith("edit_piece_") || it.name == "edit_final.mp4") && it.lastModified() < dayAgo) it.delete()
        }
    } catch (e: Exception) {
    }
}

// Нужно, когда меняется модель: старый промежуточный текст от другой модели не продолжаем.
fun clearPartials(ctx: Context) {
    try {
        ctx.filesDir.listFiles()?.forEach { if (it.name.startsWith("trpart_")) it.delete() }
    } catch (e: Exception) {
    }
}

// Просит систему не ограничивать Клипер в фоне. Если окно запроса не открылось, открывает общий список.
fun requestBatteryUnrestricted(ctx: Context) {
    try {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(ctx.packageName)) return
        ctx.startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (e: Exception) {
        try {
            ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e2: Exception) {
        }
    }
}

// Имя файла, как его видит человек. У документов из галереи в пути стоит номер вида «video:1000024726».
fun fileDisplayName(ctx: Context, uri: Uri, fallback: String): String {
    var found: String? = null
    try {
        ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) found = c.getString(0)
        }
    } catch (e: Exception) {
    }
    val n = found
    if (n != null && n.isNotBlank()) return n
    return (uri.lastPathSegment ?: fallback).substringAfterLast('/')
}

// ---------- кэш ----------

fun dirSize(f: File): Long {
    try {
        if (f.isFile) return f.length()
        var sum = 0L
        f.listFiles()?.forEach { sum += dirSize(it) }
        return sum
    } catch (e: Exception) {
        return 0L
    }
}

// Кэш: временные файлы сборки и скачанные ролики для «Видео по теме». Всё это приложение скачает или соберёт заново.
// Ключи, настройки, готовые тексты, модели и черновик сценария сюда не входят.
fun cacheSize(ctx: Context): Long = dirSize(ctx.cacheDir) + dirSize(File(ctx.filesDir, "topic_work"))

fun clearCache(ctx: Context): Long {
    var freed = 0L
    val roots = listOf(ctx.cacheDir, File(ctx.filesDir, "topic_work"))
    for (r in roots) {
        val kids = r.listFiles() ?: continue
        for (k in kids) {
            val s = dirSize(k)
            if (k.deleteRecursively()) freed += s
        }
    }
    return freed
}

fun fmtBytes(b: Long): String {
    val k = 1024.0
    return when {
        b < 1024L * 1024L -> (b / 1024L).toString() + " КБ"
        b < 1024L * 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f", b / (k * k)).replace('.', ',') + " МБ"
        else -> String.format(java.util.Locale.US, "%.2f", b / (k * k * k)).replace('.', ',') + " ГБ"
    }
}

