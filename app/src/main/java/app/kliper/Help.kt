package app.kliper

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URLEncoder

// Адрес проекта на GitHub. Если выложишь под другим именем, поменяй здесь.
const val REPO_URL = "https://github.com/gggo1/kliper"

// Автор приложения.
const val AUTHOR = "SkyRise"

// Стадия выпуска: показывается в шапке, в «О приложении» и в журнале.
const val CHANNEL = "бета"

// Проверка ключа Groq и связи: понятный ответ вместо сырой ошибки сервера.
fun checkGroqKey(key: String): String {
    if (key.isBlank()) return "Сначала вставь ключ выше."
    return try {
        val c = java.net.URL("https://api.groq.com/openai/v1/models").openConnection() as java.net.HttpURLConnection
        var code = -1
        var snippet = ""
        try {
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("Authorization", "Bearer " + key.trim())
            code = c.responseCode
            if (code !in 200..299) snippet = (c.errorStream?.bufferedReader()?.use { it.readText() } ?: "").replace(Regex("\\s+"), " ").take(120)
        } finally {
            c.disconnect()
        }
        val tail = if (snippet.isNotEmpty()) " Ответ сервера: $snippet" else ""
        when (code) {
            in 200..299 -> "Всё хорошо: ключ принят и связь с Groq есть."
            401 -> "Ключ не подошёл (401). Проверь, что скопировал его целиком, без пробелов."
            403 -> "Groq не пустил запрос (403). Обычно это страна выхода VPN: смени страну и проверь снова. Без Groq автоклип сам распознаёт речь на телефоне, если скачана офлайн-модель." + tail
            429 -> "Слишком много запросов (429). Подожди минуту и проверь снова."
            else -> "Groq ответил ошибкой $code. Попробуй позже." + tail
        }
    } catch (e: Exception) {
        "Нет связи с Groq (" + e.javaClass.simpleName + "). Проверь интернет и VPN."
    }
}

@Composable
fun HelpDialog(onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Bg).systemBarsPadding()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                Text("Как начать", color = Tx, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text("Это справка на минуту. Её можно открыть снова: Настройки, Как пользоваться.", color = Mu, fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                CardBox {
                    Label("БЕТА-ВЕРСИЯ")
                    Text(
                        "Приложение ещё проверяется, возможны ошибки. Если что-то не работает, открой Настройки, нажми «Скопировать журнал ошибок» и пришли его автору. Ключей в журнале нет.",
                        color = Tx, fontSize = 14.sp
                    )
                }
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("1. КЛЮЧИ (БЕСПЛАТНО)")
                    Text(
                        "Распознавание речи и ИИ работают через Groq. Зайди на console.groq.com, войди, открой API Keys и создай ключ. Карта не нужна. Вставь ключ в Настройки, поле «Ключ Groq», потом нажми «Проверить ключ и связь».",
                        color = Tx, fontSize = 14.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("По желанию: ключ Gemini (aistudio.google.com/apikey) для живой озвучки, ключ Pixabay (pixabay.com, страница pixabay.com/api/docs) для видео по теме.", color = Mu, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("Если сайт не открывается или приложение пишет 403, включи VPN с выходом не из России. Без Groq автоклип работает, если скачана офлайн-модель распознавания.", color = Mu, fontSize = 13.sp)
                }
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("2. СЕРИЯ ИЛИ СТРИМ В КЛИПЫ")
                    Text(
                        "Вкладка «Видео»: выбери видеофайл и нажми «Сделать автоклипы», это одна кнопка на всё. Или по шагам: вкладка «Текст» распознаёт речь, вкладка «Клипы» оценивает моменты ИИ, отметь лучшие и нажми «Сохранить». Вкладка «Стиль»: вид субтитров, свои стили можно сохранить под именем.",
                        color = Tx, fontSize = 14.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Если приложение закрылось на длинном видео, открой его снова: видео вернётся само, а «Распознать на телефоне» продолжит с того места, где остановилось. Для фильма на час и больше распознавание через Groq обычно намного быстрее.", color = Mu, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("На Xiaomi смахивание приложения из списка недавних закрывает его вместе с задачей. Чтобы так не было, закрепи Клипер в списке недавних (замок на карточке) и поставь для него экономию батареи «Без ограничений».", color = Mu, fontSize = 13.sp)
                }
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("ЭДИТЫ ПОД МУЗЫКУ")
                    Text("Вкладка «Эдиты»: выбери фильм или серию на вкладке «Видео», добавь свою музыку и один из десяти стилей: бит, глитч, кино, фонк, неон, грусть, хаос, чёрно-белый, тёплый или микс. Приложение найдёт ритм, нарежет кадры на биты и добавит эффекты. Готовый ролик лежит в галерее и во вкладке «Архив».", color = Tx, fontSize = 14.sp)
                }
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("3. ИИ-МОНТАЖ И РЕДАКТОР")
                    Text(
                        "Вкладка «Клипы», карточка «ИИ-монтаж»: «Лучшие моменты» собирает один ролик из самых сильных кусков, «Пересказ сюжета» склеивает связный пересказ эпизода (лучше для видео до 30 минут). Кнопка «Открыть в редакторе»: лента кусков с кадрами, перемотка пальцем, панель инструментов (разделить, обрезать, скорость, звук, эффекты, музыка), отмена и повтор, «Экспорт» вверху.",
                        color = Tx, fontSize = 14.sp
                    )
                }
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("4. ИДЕИ ОТ ИИ")
                    Text(
                        "В начале вкладки «Видео»: напиши, что снять (например, малоизвестное аниме и серию для клипов), или нажми пример. Хороший ответ сохрани «В избранное». ИИ может перепутать оценки и номера серий: проверь их на Shikimori или MyAnimeList.",
                        color = Tx, fontSize = 14.sp
                    )
                }
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("5. ВИДЕО ПО ТЕМЕ")
                    Text(
                        "Вкладка «Видео»: напиши тему, выбери длину, голос и музыку, нажми «Написать сценарий» и поправь его. Для сцен про аниме и мангу приложение берёт обложку из AniList, для остальных ролик со стока Pixabay или твоё видео («Своё видео для сцены»). «Подобрать ролики и показать превью» покажет выбор, «Другой ролик» его меняет. Потом нажми «Собрать видео»: нужны ключи Groq и Pixabay (если сцены берутся не из своих видео и обложек). Готовый ролик появится внизу карточки: посмотри его и нажми «Сохранить в галерею».",
                        color = Tx, fontSize = 14.sp
                    )
                }
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("6. МАНГА В ВИДЕО")
                    Text(
                        "Вкладка «Манга»: выбери скриншоты страниц и название. Приложение напишет текст, озвучит его и добавит музыку. Встроенные голоса скачиваются при первом запуске. Для живой озвучки вставь бесплатный ключ Gemini в Настройках.",
                        color = Tx, fontSize = 14.sp
                    )
                }
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("7. СТРИМЫ САМИ")
                    Text(
                        "Вкладка «Архив», карточка «Автопилот стримов»: вставь ссылку на канал Twitch или прямой эфир YouTube и нажми «Запустить». Приложение дождётся эфира, запишет его кусками и само вырежет лучшие моменты. Готовые клипы появятся в «Архиве». Держи приложение без ограничений по батарее.",
                        color = Tx, fontSize = 14.sp
                    )
                }
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("ВАЖНО")
                    Text(
                        "Звук и текст отправляются в Groq для распознавания и ИИ, слова для поиска роликов в Pixabay или Pexels, названия тайтлов в AniList. Ключи хранятся только на твоём телефоне. Используй только те видео и стримы, на которые у тебя есть права, и соблюдай правила Twitch, YouTube, TikTok и сайтов с роликами.",
                        color = Mu, fontSize = 13.sp
                    )
                }
                Spacer(Modifier.height(16.dp))
                Primary("Понятно") { onClose() }
                Spacer(Modifier.height(14.dp))
                Text("Клипер, автор: " + AUTHOR, color = Mu, fontSize = 12.sp)
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
fun HelpCard(p: Project) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var res by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var logMsg by remember { mutableStateOf("") }
    val ver = remember {
        try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
        } catch (e: Exception) {
            ""
        }
    }
    CardBox {
        Label("ПОМОЩЬ И О ПРИЛОЖЕНИИ")
        Secondary(if (busy) "Проверяю…" else "Проверить ключ и связь") {
            if (!busy) {
                busy = true
                res = ""
                scope.launch {
                    res = withContext(Dispatchers.IO) { checkGroqKey(p.groqKey) }
                    busy = false
                }
            }
        }
        if (res.isNotEmpty()) {
            Text(res, color = Tx, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        }
        Spacer(Modifier.height(10.dp))
        Secondary("Проверить ключ Gemini") {
            if (!busy) {
                busy = true
                res = ""
                scope.launch {
                    res = withContext(Dispatchers.IO) { checkGeminiKey(p.geminiKey) }
                    busy = false
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Secondary("Проверить ключ Pixabay") {
            if (!busy) {
                busy = true
                res = ""
                scope.launch {
                    res = withContext(Dispatchers.IO) { checkPixabayKey(p.pixabayKey) }
                    busy = false
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Secondary(if (UpdateState.checking) "Проверяю…" else "Проверить обновление") { startUpdateCheck(ver) }
        if (UpdateState.msg.isNotEmpty()) {
            Text(UpdateState.msg, color = if (UpdateState.failed) Err else Mu, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        }
        val upd = UpdateState.info
        if (upd != null && upd.apkUrl.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Primary(if (UpdateState.loading) "Скачиваю…" else "Скачать и установить") { startUpdateInstall(ctx) }
        }
        if (upd != null && (upd.apkUrl.isEmpty() || UpdateState.failed)) {
            Spacer(Modifier.height(8.dp))
            Secondary("Открыть страницу релиза") {
                try {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(upd.page)))
                } catch (e: Exception) {
                }
            }
        }
        var autoUpd by remember { mutableStateOf(autoUpdateEnabled(ctx)) }
        ToggleRow("Проверять обновления при запуске", autoUpd, "Раз в сутки приложение смотрит список релизов на GitHub. Выключи, если не хочешь, чтобы оно обращалось к сети само.") {
            autoUpd = it
            setAutoUpdate(ctx, it)
        }
        var keepScr by remember { mutableStateOf(keepScreenEnabled(ctx)) }
        ToggleRow("Не гасить экран, пока идёт работа", keepScr, "Android замедляет приложения, когда экран выключен или Клипер свёрнут. Пока работа идёт и Клипер открыт, экран не гаснет, и всё делается быстрее.") {
            keepScr = it
            setKeepScreen(ctx, it)
            p.keepScreen = it
        }
        Spacer(Modifier.height(10.dp))
        Secondary("Работа в фоне без ограничений") { requestBatteryUnrestricted(ctx) }
        Spacer(Modifier.height(10.dp))
        var cacheBytes by remember { mutableStateOf(-1L) }
        var cacheMsg by remember { mutableStateOf("") }
        val cacheScope = rememberCoroutineScope()
        LaunchedEffect(Unit) { cacheBytes = withContext(Dispatchers.IO) { cacheSize(ctx) } }
        Text(
            if (cacheBytes >= 0L) "Кэш: ${fmtBytes(cacheBytes)}. Это скачанные ролики для «Видео по теме», недоделанные куски и загруженные обновления. Ключи, настройки, тексты и модели не удаляются." else "Считаю кэш…",
            color = Mu, fontSize = 12.sp
        )
        Spacer(Modifier.height(8.dp))
        Secondary("Очистить кэш") {
            if (activeTasks(p).isNotEmpty() || UpdateState.loading) {
                cacheMsg = "Сейчас идёт работа: дождись конца и повтори."
            } else {
                cacheScope.launch {
                    val freed = withContext(Dispatchers.IO) { clearCache(ctx) }
                    cacheBytes = withContext(Dispatchers.IO) { cacheSize(ctx) }
                    cacheMsg = if (freed > 0L) "Освобождено: ${fmtBytes(freed)}." else "Кэш уже пуст."
                }
            }
        }
        if (cacheMsg.isNotEmpty()) Text(cacheMsg, color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(10.dp))
        Secondary("Как пользоваться") { p.showHelp = true }
        Spacer(Modifier.height(10.dp))
        Secondary("Скопировать журнал ошибок") {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Журнал Клипера", AppLog.report(ctx, p)))
            logMsg = "Журнал скопирован. Вставь его в сообщение об ошибке."
        }
        Spacer(Modifier.height(10.dp))
        Secondary("Отправить журнал") {
            try {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, AppLog.report(ctx, p).takeLast(60000))
                }
                ctx.startActivity(Intent.createChooser(send, tr("Отправить журнал")))
            } catch (e: Exception) {
                logMsg = "Не удалось открыть список приложений."
            }
        }
        Spacer(Modifier.height(10.dp))
        Secondary("Очистить журнал") {
            AppLog.clear()
            logMsg = "Журнал очищен."
        }
        if (logMsg.isNotEmpty()) {
            Text(logMsg, color = Tx, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        }
        Text("В журнале нет ключей и личных данных, только версия, телефон и ошибки.", color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(10.dp))
        Secondary("Сообщить об ошибке") {
            val tail = AppLog.lines(12).joinToString("\n").takeLast(1500)
            val body = "Версия приложения: " + ver + " (" + CHANNEL + ")\nAndroid: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\nТелефон: " +
                Build.MANUFACTURER + " " + Build.MODEL + "\n\nЧто случилось:\n\nТекст ошибки или скриншот (ключи не присылай):\n\nЖурнал:\n" + tail + "\n"
            try {
                val url = REPO_URL + "/issues/new?title=" + URLEncoder.encode("Ошибка в версии " + ver, "UTF-8") + "&body=" + URLEncoder.encode(body, "UTF-8")
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e: Exception) {
            }
        }
        Spacer(Modifier.height(10.dp))
        Secondary("Политика конфиденциальности") {
            try {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL + "/blob/main/PRIVACY.md")))
            } catch (e: Exception) {
            }
        }
        Spacer(Modifier.height(10.dp))
        Secondary("Поделиться приложением") {
            try {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "Клипер: режет видео и стримы на клипы для TikTok с помощью ИИ. Скачать: " + REPO_URL + "/releases")
                }
                ctx.startActivity(Intent.createChooser(send, tr("Поделиться приложением")))
            } catch (e: Exception) {
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Клипер, версия " + ver + " (" + CHANNEL + ")", color = Tx, fontSize = 13.sp)
        Text("Автор: " + AUTHOR, color = Tx, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
        Text(
            "Исходный код, релизы и сообщения об ошибках: " + REPO_URL,
            color = Ac, fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp).clickable {
                try {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL)))
                } catch (e: Exception) {
                }
            }
        )
        Text(
            "Приложение не связано с Twitch, YouTube, TikTok, Groq, Pixabay и Pexels. Лицензия MIT.",
            color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)
        )
    }
}
