package app.kliper

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Запись стримов и видео по ссылке прямо в приложении: Twitch (эфир и записи), YouTube (эфир), прямые ссылки на .m3u8 и видеофайлы.

class HttpErr(val code: Int) : Exception("HTTP " + code)

fun httpBytes(url: String, method: String = "GET", body: String? = null, headers: Map<String, String> = emptyMap(), readTimeoutMs: Int = 30000): ByteArray {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.requestMethod = method
        c.connectTimeout = 15000
        c.readTimeout = readTimeoutMs
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36")
        for ((k, v) in headers) c.setRequestProperty(k, v)
        if (body != null) {
            c.doOutput = true
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = c.responseCode
        if (code !in 200..299) throw HttpErr(code)
        return c.inputStream.use { it.readBytes() }
    } finally {
        c.disconnect()
    }
}

fun absUrl(base: String, ref: String): String = URL(URL(base), ref).toString()

class Variant(val url: String, val height: Int, val bw: Long)

fun parseMaster(text: String, base: String): List<Variant> {
    val out = ArrayList<Variant>()
    val lines = text.lines()
    var i = 0
    while (i < lines.size) {
        val l = lines[i].trim()
        if (l.startsWith("#EXT-X-STREAM-INF:")) {
            val h = Regex("RESOLUTION=(\\d+)x(\\d+)").find(l)?.groupValues?.get(2)?.toIntOrNull() ?: 0
            val bw = Regex("BANDWIDTH=(\\d+)").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            var j = i + 1
            while (j < lines.size && (lines[j].isBlank() || lines[j].startsWith("#"))) j++
            if (j < lines.size) out.add(Variant(absUrl(base, lines[j].trim()), h, bw))
            i = j
        }
        i++
    }
    return out
}

// Берём лучшее качество не выше 720p: для нарезки хватает, а места уходит вдвое меньше, чем на исходник.
fun pickVariant(all: List<Variant>): Variant? {
    if (all.isEmpty()) return null
    val video = all.filter { it.height > 0 }.ifEmpty { all }
    val ok = video.filter { it.height in 1..720 }
    return if (ok.isNotEmpty()) ok.maxByOrNull { it.height * 100000L + it.bw } else video.minByOrNull { it.bw }
}

class HlsSeg(val url: String, val durMs: Long, val seq: Long, val ad: Boolean)
class MediaPl(val segs: List<HlsSeg>, val ended: Boolean, val initUrl: String?)

fun parseMedia(text: String, base: String): MediaPl {
    var seq = 0L
    var dur = 0.0
    var title = ""
    var ended = false
    var init: String? = null
    var idx = 0L
    val out = ArrayList<HlsSeg>()
    for (raw in text.lines()) {
        val l = raw.trim()
        if (l.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
            seq = l.substringAfter(":").trim().toLongOrNull() ?: 0L
        } else if (l.startsWith("#EXT-X-ENDLIST")) {
            ended = true
        } else if (l.startsWith("#EXT-X-MAP:")) {
            val m = Regex("URI=\"([^\"]+)\"").find(l)
            if (m != null) init = absUrl(base, m.groupValues[1])
        } else if (l.startsWith("#EXTINF:")) {
            val body = l.substringAfter(":")
            dur = body.substringBefore(",").trim().toDoubleOrNull() ?: 0.0
            title = body.substringAfter(",", "")
        } else if (l.isNotEmpty() && !l.startsWith("#")) {
            val ad = title.contains("Amazon", true) || l.contains("stitched", true)
            out.add(HlsSeg(absUrl(base, l), (dur * 1000).toLong(), seq + idx, ad))
            idx++
            dur = 0.0
            title = ""
        }
    }
    return MediaPl(out, ended, init)
}

// Что за ссылка: 0 канал Twitch, 1 запись Twitch, 2 YouTube, 3 HLS-плейлист, 4 видеофайл, -1 не поняли.
class LinkInfo(val kind: Int, val id: String)

fun classifyLink(link: String): LinkInfo {
    val s = link.trim()
    val lower = s.lowercase().substringBefore("?")
    Regex("twitch\\.tv/videos/(\\d+)", RegexOption.IGNORE_CASE).find(s)?.let { return LinkInfo(1, it.groupValues[1]) }
    Regex("twitch\\.tv/([A-Za-z0-9_]{2,25})/?(?:[?#].*)?$", RegexOption.IGNORE_CASE).find(s)?.let {
        val n = it.groupValues[1].lowercase()
        if (n != "videos" && n != "directory") return LinkInfo(0, n)
    }
    if (s.contains("youtube.com", true) || s.contains("youtu.be", true)) return LinkInfo(2, s)
    if (lower.endsWith(".m3u8")) return LinkInfo(3, s)
    if (lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".mkv") || lower.endsWith(".webm")) return LinkInfo(4, s)
    return LinkInfo(-1, s)
}

private const val TW_CLIENT = "kimne78kx3ncx6brgo4mv6wki5h1ko"
private const val TW_QUERY = "query PlaybackAccessToken_Template(\$login: String!, \$isLive: Boolean!, \$vodID: ID!, \$isVod: Boolean!, \$playerType: String!) { streamPlaybackAccessToken(channelName: \$login, params: {platform: \"web\", playerBackend: \"mediaplayer\", playerType: \$playerType}) @include(if: \$isLive) { value signature __typename } videoPlaybackAccessToken(id: \$vodID, params: {platform: \"web\", playerBackend: \"mediaplayer\", playerType: \$playerType}) @include(if: \$isVod) { value signature __typename } }"

private fun twitchToken(id: String, live: Boolean, playerType: String): Pair<String, String> {
    val vars = JSONObject()
        .put("isLive", live).put("login", if (live) id else "")
        .put("isVod", !live).put("vodID", if (live) "" else id)
        .put("playerType", playerType)
    val body = JSONObject().put("operationName", "PlaybackAccessToken_Template").put("query", TW_QUERY).put("variables", vars).toString()
    val resp = JSONObject(String(httpBytes("https://gql.twitch.tv/gql", "POST", body, mapOf("Client-ID" to TW_CLIENT, "Content-Type" to "application/json")), Charsets.UTF_8))
    val d = resp.getJSONObject("data")
    val tok = d.getJSONObject(if (live) "streamPlaybackAccessToken" else "videoPlaybackAccessToken")
    return Pair(tok.getString("value"), tok.getString("signature"))
}

// Адрес плейлиста нужного качества. Для канала, который сейчас не в эфире, бросает HttpErr(404).
fun twitchMedia(id: String, live: Boolean): String {
    var tok: Pair<String, String>
    try {
        tok = twitchToken(id, live, "embed")
    } catch (e: HttpErr) {
        throw e
    } catch (e: Exception) {
        tok = twitchToken(id, live, "site")
    }
    val base = if (live) "https://usher.ttvnw.net/api/channel/hls/" + id + ".m3u8" else "https://usher.ttvnw.net/vod/" + id + ".m3u8"
    val url = base + "?player=twitchweb&p=" + (100000..999999).random() +
        "&allow_source=true&allow_audio_only=true&allow_spectre=false&fast_bread=true&sig=" +
        URLEncoder.encode(tok.second, "UTF-8") + "&token=" + URLEncoder.encode(tok.first, "UTF-8")
    val master = String(httpBytes(url), Charsets.UTF_8)
    val v = pickVariant(parseMaster(master, url)) ?: throw Exception("Twitch не отдал поток")
    return v.url
}

private fun ytVideoId(link: String): String? {
    Regex("(?:v=|youtu\\.be/|/live/|/shorts/)([A-Za-z0-9_-]{11})").find(link)?.let { return it.groupValues[1] }
    return null
}

// Для ссылки на канал ищем видео, которое идёт в эфире прямо сейчас.
private fun ytLiveId(link: String): String? {
    val direct = ytVideoId(link)
    if (direct != null) return direct
    val base = link.trim().substringBefore("?").trimEnd('/').removeSuffix("/live").removeSuffix("/streams")
    val html = String(httpBytes(base + "/live", "GET", null, mapOf("Accept-Language" to "en-US,en;q=0.9", "Cookie" to "SOCS=CAI")), Charsets.UTF_8)
    return Regex("rel=\"canonical\" href=\"https://www\\.youtube\\.com/watch\\?v=([A-Za-z0-9_-]{11})\"").find(html)?.groupValues?.get(1)
}

private fun ytMedia(videoId: String): String {
    val client = JSONObject().put("clientName", "IOS").put("clientVersion", "19.45.4").put("deviceMake", "Apple")
        .put("deviceModel", "iPhone16,2").put("osName", "iPhone").put("osVersion", "18.1.0.22B83").put("hl", "en").put("gl", "US")
    val body = JSONObject().put("videoId", videoId).put("context", JSONObject().put("client", client))
        .put("contentCheckOk", true).put("racyCheckOk", true).toString()
    val resp = JSONObject(String(httpBytes(
        "https://www.youtube.com/youtubei/v1/player?prettyPrint=false", "POST", body,
        mapOf(
            "Content-Type" to "application/json",
            "User-Agent" to "com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X;)",
            "X-Youtube-Client-Name" to "5", "X-Youtube-Client-Version" to "19.45.4"
        )
    ), Charsets.UTF_8))
    val sd = resp.optJSONObject("streamingData")
    val hls = sd?.optString("hlsManifestUrl", "") ?: ""
    if (hls.isEmpty()) {
        val why = resp.optJSONObject("playabilityStatus")?.optString("reason", "") ?: ""
        throw Exception("YouTube не отдал поток" + (if (why.isNotEmpty()) " ($why)" else ""))
    }
    val master = String(httpBytes(hls), Charsets.UTF_8)
    val v = pickVariant(parseMaster(master, hls)) ?: throw Exception("YouTube не отдал качество видео")
    return v.url
}

// Пишет кусками по ~10 минут. Файл считается незаконченным, пока он в a.active.
private class Sink(val a: AutoState, val dir: File, val prefix: String, val segMs: Long) {
    private val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    private var out: FileOutputStream? = null
    private var file: File? = null
    private var ms = 0L
    private var part = 0

    fun write(bytes: ByteArray, durMs: Long, init: ByteArray?) {
        var o = out
        if (o == null) {
            part++
            val ext = if (init != null) ".mp4" else ".ts"
            val f = File(dir, prefix + "_" + stamp + "_" + part.toString().padStart(3, '0') + ext)
            a.active.add(f.name)
            o = FileOutputStream(f)
            if (init != null) o.write(init)
            out = o
            file = f
        }
        o.write(bytes)
        ms += durMs
        if (ms >= segMs) close()
    }

    fun close() {
        try {
            out?.close()
        } catch (e: Exception) {
        }
        val f = file
        if (f != null) {
            a.durs[f.name] = ms
            a.active.remove(f.name)
        }
        out = null
        file = null
        ms = 0L
    }
}

// Скачивает HLS. Эфир: следит за плейлистом, пока поток не закончится. Запись: берёт все куски подряд.
suspend fun recordHls(a: AutoState, dir: File, prefix: String, mediaUrl: String, segSec: Int) {
    withContext(Dispatchers.IO) {
        dir.mkdirs()
        val sink = Sink(a, dir, prefix, segSec * 1000L)
        var lastSeq = -1L
        var initBytes: ByteArray? = null
        var errors = 0
        try {
            while (isActive) {
                val text = try {
                    String(httpBytes(mediaUrl), Charsets.UTF_8)
                } catch (e: HttpErr) {
                    if (e.code == 403 || e.code == 404 || e.code == 410) break
                    throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    errors++
                    if (errors > 10) throw e
                    delay(3000L)
                    continue
                }
                val pl = parseMedia(text, mediaUrl)
                var got = false
                for (s in pl.segs) {
                    currentCoroutineContext().ensureActive()
                    if (s.seq <= lastSeq) continue
                    lastSeq = s.seq
                    if (s.ad) continue
                    var bytes: ByteArray? = null
                    var tries = 0
                    while (bytes == null && tries < 3) {
                        try {
                            bytes = httpBytes(s.url)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            tries++
                            delay(1000L)
                        }
                    }
                    if (bytes == null) continue
                    if (pl.initUrl != null && initBytes == null) initBytes = httpBytes(pl.initUrl)
                    sink.write(bytes, s.durMs, initBytes)
                    got = true
                    errors = 0
                }
                if (pl.ended) break
                delay(if (got) 1000L else 2000L)
            }
        } finally {
            sink.close()
        }
    }
}

// Скачивает один видеофайл по прямой ссылке.
private suspend fun downloadFile(a: AutoState, dir: File, url: String) {
    withContext(Dispatchers.IO) {
        dir.mkdirs()
        val ext = url.substringBefore("?").substringAfterLast('.', "mp4").take(4)
        val f = File(dir, "video_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + "." + ext)
        a.active.add(f.name)
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Chrome/124.0 Mobile Safari/537.36")
            val code = c.responseCode
            if (code !in 200..299) throw HttpErr(code)
            c.inputStream.use { ins ->
                FileOutputStream(f).use { o ->
                    val buf = ByteArray(65536)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = ins.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                    }
                }
            }
        } finally {
            c.disconnect()
            a.active.remove(f.name)
        }
    }
}

fun streamsDir(ctx: Context): File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "streams")

private fun nameOf(link: String): String =
    link.substringBefore("?").trimEnd('/').substringAfterLast('/').replace(Regex("[^A-Za-z0-9_-]"), "_").take(30).ifEmpty { "stream" }

// Следит за одной ссылкой. Канал: ждёт начала эфира и сам включает запись. Запись или файл: скачивает один раз.
suspend fun watchLink(a: AutoState, link: String, dir: File) {
    val info = classifyLink(link)
    when (info.kind) {
        0, 2 -> {
            val label = if (info.kind == 0) info.id else "YouTube"
            while (currentCoroutineContext().isActive && a.running) {
                try {
                    val media = withContext(Dispatchers.IO) {
                        if (info.kind == 0) {
                            twitchMedia(info.id, true)
                        } else {
                            val vid = ytLiveId(info.id) ?: throw HttpErr(404)
                            ytMedia(vid)
                        }
                    }
                    a.say(label + ": эфир идёт, пишу")
                    recordHls(a, dir, if (info.kind == 0) info.id else nameOf(info.id), media, 600)
                    a.say(label + ": запись остановилась, жду эфир")
                    delay(30000L)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HttpErr) {
                    if (e.code == 404) {
                        a.status = label + ": сейчас не в эфире, проверяю раз в минуту"
                    } else {
                        a.say(label + ": сервер ответил " + e.code)
                    }
                    delay(60000L)
                } catch (e: Exception) {
                    a.say(label + ": " + friendlyError(e))
                    delay(60000L)
                }
            }
        }
        1 -> {
            a.say("Скачиваю запись Twitch " + info.id)
            val media = withContext(Dispatchers.IO) { twitchMedia(info.id, false) }
            recordHls(a, dir, "vod" + info.id, media, 600)
            a.say("Запись Twitch " + info.id + " скачана")
        }
        3 -> {
            a.say("Скачиваю плейлист")
            val text = withContext(Dispatchers.IO) { String(httpBytes(info.id), Charsets.UTF_8) }
            val media = if (text.contains("#EXT-X-STREAM-INF")) (pickVariant(parseMaster(text, info.id))?.url ?: info.id) else info.id
            recordHls(a, dir, nameOf(info.id), media, 600)
            a.say("Плейлист скачан")
        }
        4 -> {
            a.say("Скачиваю файл")
            downloadFile(a, dir, info.id)
            a.say("Файл скачан")
        }
        else -> a.say("Не понял ссылку: " + link)
    }
}
