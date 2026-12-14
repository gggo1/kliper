package app.kliper

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// Обновление внутри приложения: проверка по списку релизов GitHub (публичный репозиторий из REPO_URL),
// скачивание файла обновления и запуск установщика Android. Тихой установки без подтверждения Android не даёт.
// Берём список релизов, а не /releases/latest: latest не показывает пре-релизы, а беты выходят именно ими.

class UpdateInfo(val version: String, val page: String, val apkUrl: String, val apkSize: Long)

class UpdateResult(val msg: String, val info: UpdateInfo? = null)

private fun versionParts(v: String): List<Int> =
    v.trim().trimStart('v', 'V').split('.', '-', ' ').mapNotNull { it.toIntOrNull() }

private fun isNewerVersion(remote: String, local: String): Boolean {
    val a = versionParts(remote)
    val b = versionParts(local)
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}

fun checkUpdate(local: String): UpdateResult {
    try {
        val api = REPO_URL.replace("https://github.com/", "https://api.github.com/repos/") + "/releases?per_page=10"
        val raw = httpBytes(api, "GET", null, mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "Kliper"), 20000)
        val arr = JSONArray(String(raw, Charsets.UTF_8))
        var bestTag = ""
        var bestIdx = -1
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optBoolean("draft", false)) continue
            val tag = o.optString("tag_name", "")
            if (versionParts(tag).isEmpty()) continue
            if (bestTag.isEmpty() || isNewerVersion(tag, bestTag)) {
                bestTag = tag
                bestIdx = i
            }
        }
        if (bestIdx < 0) return UpdateResult("Релизов пока нет.")
        val shown = bestTag.trimStart('v', 'V')
        if (isNewerVersion(local, bestTag)) return UpdateResult("У тебя версия $local, она новее опубликованной ($shown). Релиз появится, когда в публичном репозитории будет тег с этой версией.")
        if (!isNewerVersion(bestTag, local)) return UpdateResult("У тебя последняя версия: $local.")
        val rel = arr.getJSONObject(bestIdx)
        val page = rel.optString("html_url", "").ifEmpty { REPO_URL + "/releases" }
        var apkUrl = ""
        var apkSize = 0L
        val assets = rel.optJSONArray("assets")
        if (assets != null) {
            for (j in 0 until assets.length()) {
                val a = assets.getJSONObject(j)
                if (a.optString("name", "").endsWith(".apk")) {
                    apkUrl = a.optString("browser_download_url", "")
                    apkSize = a.optLong("size", 0L)
                    break
                }
            }
        }
        val info = UpdateInfo(shown, page, apkUrl, apkSize)
        if (apkUrl.isEmpty()) return UpdateResult("Вышла новая версия $shown, у тебя $local. В релизе нет файла обновления, открой страницу релиза.", info)
        return UpdateResult("Вышла новая версия $shown, у тебя $local.", info)
    } catch (e: HttpErr) {
        if (e.code == 403 || e.code == 429) return UpdateResult("GitHub временно ограничил запросы. Попробуй через несколько минут.")
        return UpdateResult("GitHub ответил ошибкой ${e.code}. Попробуй позже.")
    } catch (e: Exception) {
        return UpdateResult("Нет связи с GitHub. Проверь интернет и попробуй ещё раз.")
    }
}

// Скачивает файл обновления в кэш приложения и сообщает, сколько байт уже получено.
suspend fun downloadUpdate(ctx: Context, info: UpdateInfo, onProgress: (Long, Long) -> Unit): File = withContext(Dispatchers.IO) {
    val dir = File(ctx.cacheDir, "updates")
    dir.deleteRecursively()
    dir.mkdirs()
    val out = File(dir, "kliper-" + info.version + ".apk")
    val c = URL(info.apkUrl).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = 20000
        c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "Kliper")
        if (c.responseCode !in 200..299) throw HttpErr(c.responseCode)
        val total = if (c.contentLengthLong > 0L) c.contentLengthLong else info.apkSize
        var done = 0L
        var last = 0L
        c.inputStream.use { ins ->
            out.outputStream().use { os ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = ins.read(buf)
                    if (n < 0) break
                    os.write(buf, 0, n)
                    done += n
                    val now = System.currentTimeMillis()
                    if (now - last > 300L) {
                        last = now
                        onProgress(done, total)
                    }
                }
            }
        }
        onProgress(done, total)
        if (info.apkSize > 0L && out.length() != info.apkSize) throw Exception("Файл скачался не полностью. Попробуй ещё раз.")
        out
    } catch (e: Exception) {
        out.delete()
        throw e
    } finally {
        c.disconnect()
    }
}

// Проверяет скачанный файл до установки: тот же пакет, версия новее, подпись та же. Возвращает текст ошибки или null.
fun verifyUpdate(ctx: Context, apk: File): String? {
    val pm = ctx.packageManager
    val flags = PackageManager.GET_SIGNING_CERTIFICATES
    val archive = try {
        pm.getPackageArchiveInfo(apk.path, flags)
    } catch (e: Exception) {
        null
    } ?: return "Файл обновления повреждён."
    if (archive.packageName != ctx.packageName) return "Файл обновления не от этого приложения."
    val cur = try {
        pm.getPackageInfo(ctx.packageName, flags)
    } catch (e: Exception) {
        return null
    }
    if (archive.longVersionCode <= cur.longVersionCode) return "Эта версия уже установлена."
    val a = archive.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet()
    val b = cur.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet()
    if (a != null && b != null && a != b) {
        return "Подпись новой версии отличается от установленной, поверх она не встанет. Так бывает у личной сборки: поставь публичную версию, предварительно удалив старую."
    }
    return null
}

fun canInstallPackages(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

// Открывает системный экран, где включается разрешение «Установка неизвестных приложений» для Клипера.
fun openInstallSettings(ctx: Context) {
    try {
        ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (e: Exception) {
        AppLog.err("обновление", e)
    }
}

// Запускает установщик Android для скачанного файла. Система сама спросит подтверждение.
fun startInstall(ctx: Context, apk: File): Boolean {
    return try {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (e: Exception) {
        AppLog.err("обновление", e)
        false
    }
}

// Удаляет скачанные файлы обновления: после установки они больше не нужны.
fun cleanupUpdates(ctx: Context) {
    try {
        File(ctx.cacheDir, "updates").deleteRecursively()
    } catch (e: Exception) {
    }
}

// ---------- общее состояние обновления: им пользуются кнопка в «О приложении» и плашка сверху
object UpdateState {
    var info by mutableStateOf<UpdateInfo?>(null)
    var msg by mutableStateOf("")
    var checking by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)
    // плашка скрыта до следующего запуска
    var hidden by mutableStateOf(false)
}

fun updateVersion(ctx: Context): String = try {
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
} catch (e: Exception) {
    ""
}

fun startUpdateCheck(ver: String) {
    if (UpdateState.checking || UpdateState.loading) return
    UpdateState.checking = true
    UpdateState.msg = ""
    UpdateState.info = null
    UpdateState.failed = false
    UpdateState.hidden = false
    AppState.io.launch {
        val r = checkUpdate(ver)
        UpdateState.msg = r.msg
        UpdateState.info = r.info
        UpdateState.checking = false
    }
}

fun startUpdateInstall(ctx: Context) {
    val info = UpdateState.info ?: return
    if (UpdateState.loading || info.apkUrl.isEmpty()) return
    val app = ctx.applicationContext
    if (!canInstallPackages(app)) {
        UpdateState.failed = false
        UpdateState.msg = "Разреши Клиперу устанавливать приложения: включи переключатель на открывшемся экране, вернись и нажми кнопку ещё раз."
        openInstallSettings(app)
        return
    }
    UpdateState.loading = true
    UpdateState.failed = false
    UpdateState.msg = "Скачиваю обновление…"
    AppState.io.launch {
        try {
            val f = downloadUpdate(app, info) { d, t ->
                UpdateState.msg = if (t > 0L) "Скачиваю: ${d / 1048576L} из ${t / 1048576L} МБ" else "Скачиваю обновление…"
            }
            val bad = verifyUpdate(app, f)
            if (bad != null) {
                f.delete()
                UpdateState.failed = true
                UpdateState.msg = bad
            } else if (withContext(Dispatchers.Main) { startInstall(app, f) }) {
                UpdateState.msg = "Готово. Подтверди установку в окне Android."
            } else {
                UpdateState.failed = true
                UpdateState.msg = "Не удалось открыть установщик Android."
            }
        } catch (e: Exception) {
            AppLog.err("обновление", e)
            UpdateState.failed = true
            UpdateState.msg = "Не удалось скачать обновление: " + friendlyError(e)
        }
        UpdateState.loading = false
    }
}

fun autoUpdateEnabled(ctx: Context): Boolean = ctx.getSharedPreferences("kliper", 0).getBoolean("autoUpd", true)

fun keepScreenEnabled(ctx: Context): Boolean = ctx.getSharedPreferences("kliper", 0).getBoolean("keepScreen", true)

fun setKeepScreen(ctx: Context, v: Boolean) {
    ctx.getSharedPreferences("kliper", 0).edit().putBoolean("keepScreen", v).apply()
}

fun setAutoUpdate(ctx: Context, v: Boolean) {
    ctx.getSharedPreferences("kliper", 0).edit().putBoolean("autoUpd", v).apply()
}

// Раз в сутки при запуске смотрит, не вышла ли новая версия. Тихо: без связи или без новой версии ничего не показывает.
fun autoCheckUpdate(ctx: Context, ver: String) {
    if (!autoUpdateEnabled(ctx)) return
    val sp = ctx.getSharedPreferences("kliper", 0)
    val now = System.currentTimeMillis()
    if (now - sp.getLong("updLast", 0L) < 24L * 60L * 60L * 1000L) return
    sp.edit().putLong("updLast", now).apply()
    AppState.io.launch {
        val r = checkUpdate(ver)
        if (r.info != null && !UpdateState.loading) {
            UpdateState.info = r.info
            UpdateState.msg = r.msg
            UpdateState.hidden = false
        }
    }
}
