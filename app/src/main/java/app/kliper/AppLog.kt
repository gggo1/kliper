package app.kliper

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Журнал ошибок. Хранится на телефоне, ключей в нём нет. Человек может скопировать его и прислать автору.
object AppLog {
    private val buf = ArrayDeque<String>()
    private var file: File? = null
    private val timeFmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    fun init(ctx: Context) {
        if (file != null) return
        val f = File(ctx.filesDir, "kliper.log")
        file = f
        try {
            if (f.exists()) {
                for (l in f.readLines().takeLast(300)) buf.addLast(l)
            }
        } catch (e: Exception) {
        }
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                err("СБОЙ", e)
            } catch (x: Throwable) {
            }
            if (prev != null) prev.uncaughtException(t, e)
        }
        info("запуск", "приложение открыто")
    }

    private fun clean(s: String): String {
        var r = s
        r = Regex("gsk_[A-Za-z0-9]+").replace(r, "gsk_***")
        r = Regex("AIza[0-9A-Za-z_\\-]{20,}").replace(r, "AIza***")
        r = Regex("(token|sig|key|Bearer)[=: ]+[^&\\s\"']+", RegexOption.IGNORE_CASE).replace(r) { it.groupValues[1] + "=***" }
        return r
    }

    @Synchronized
    private fun add(level: String, tag: String, msg: String) {
        val line = timeFmt.format(Date()) + " " + level + "/" + tag + " " + clean(msg).replace("\n", "\n    ")
        buf.addLast(line)
        while (buf.size > 400) buf.removeFirst()
        val f = file ?: return
        try {
            f.appendText(line + "\n")
            if (f.length() > 300000L) f.writeText(buf.toList().takeLast(200).joinToString("\n") + "\n")
        } catch (e: Exception) {
        }
    }

    fun info(tag: String, msg: String) = add("I", tag, msg)

    fun err(tag: String, msg: String) = add("E", tag, msg)

    fun err(tag: String, t: Throwable) {
        if (t is kotlinx.coroutines.CancellationException) {
            // Остановка пользователем не ошибка.
            add("I", tag, "остановлено")
            return
        }
        if (t is java.net.UnknownHostException || t is java.net.ConnectException || t is java.net.SocketTimeoutException || t is javax.net.ssl.SSLException) {
            // Проблема сети: стек вызовов ничего не добавляет.
            add("E", tag, "нет связи: " + t.javaClass.simpleName + ": " + (t.message ?: ""))
            return
        }
        add("E", tag, t.javaClass.simpleName + ": " + (t.message ?: "") + "\n" + t.stackTrace.take(10).joinToString("\n") { "at $it" })
    }

    @Synchronized
    fun lines(n: Int): List<String> = buf.toList().takeLast(n)

    @Synchronized
    fun clear() {
        buf.clear()
        try {
            file?.writeText("")
        } catch (e: Exception) {
        }
    }

    // Текст для отправки автору: версия, телефон, основные настройки и последние строки журнала.
    fun report(ctx: Context, p: Project?): String {
        val ver = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
        } catch (e: Exception) {
            "?"
        }
        val sb = StringBuilder()
        sb.append("Клипер ").append(ver).append(" (").append(CHANNEL).append(")\n")
        sb.append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append("), ")
            .append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\n")
        if (p != null) {
            sb.append(
                "Настройки: материал=" + p.kind + ", раскладка=" + p.layout + ", подсветка=" + p.fxKaraoke +
                    ", зум=" + p.fxZoom + ", залипалка=" + p.fxSat + ", основной голос=" + p.mainOnly + "\n"
            )
        }
        sb.append("---\n")
        for (l in lines(150)) sb.append(l).append("\n")
        return sb.toString()
    }
}

// Понятный человеку текст ошибки.
fun friendlyError(e: Throwable): String = when (e) {
    is kotlinx.coroutines.CancellationException -> "Остановлено."
    is java.net.UnknownHostException, is java.net.ConnectException, is java.net.NoRouteToHostException ->
        "Нет связи с интернетом или сервис недоступен. Проверь интернет и VPN, потом повтори."
    is java.net.SocketTimeoutException -> "Сервер слишком долго не отвечает. Проверь интернет и VPN и повтори."
    is javax.net.ssl.SSLException -> "Не удалось установить защищённое соединение. Проверь интернет и VPN."
    else -> e.message ?: e.javaClass.simpleName
}
