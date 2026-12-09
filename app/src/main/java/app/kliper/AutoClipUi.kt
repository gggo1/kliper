package app.kliper

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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

private fun copyText(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
fun AutoClipCard(p: Project) {
    val ctx = LocalContext.current
    CardBox {
        Label("АВТОКЛИП")
        Text("Одна кнопка: приложение само распознает речь, найдёт лучшие моменты, нарежет клипы с эффектами и напишет описания с хэштегами. Результат в «Архиве».", color = Mu, fontSize = 13.sp)
        Spacer(Modifier.height(10.dp))
        Text("Шаблон", color = Tx, fontSize = 15.sp)
        Spacer(Modifier.height(6.dp))
        ChipRow { for ((i, pr) in PRESETS.withIndex()) Chip(pr.name, presetMatches(p, i)) { applyPreset(p, i) } }
        Spacer(Modifier.height(10.dp))
        Text("Сколько клипов", color = Tx, fontSize = 15.sp)
        Spacer(Modifier.height(6.dp))
        Segmented(listOf("3", "5", "8"), p.acCount) { p.acCount = it }
        Spacer(Modifier.height(10.dp))
        Text("Брать клипы с оценкой не ниже", color = Tx, fontSize = 15.sp)
        Spacer(Modifier.height(6.dp))
        Segmented(listOf("6", "7", "8"), p.acMin) { p.acMin = it }
        Spacer(Modifier.height(12.dp))
        val busy = p.busy || p.aiBusy
        Primary(if (busy) "Идёт работа…" else "Сделать автоклипы") {
            if (!busy) {
                if (p.uri == null) {
                    p.aiStatus = "Сначала выбери видео."
                } else if (p.groqKey.isBlank() && !p.modelReady) {
                    p.aiStatus = "Вставь ключ Groq в Настройках или скачай офлайн-модель."
                } else {
                    p.aiBusy = true
                    p.aiStatus = "Начинаю…"
                    p.trProgress = 0f
                    startWork(ctx, "autoclip")
                }
            }
        }
        if (p.aiStatus.isNotEmpty()) {
            Text(p.aiStatus, color = if (p.aiStatus.startsWith("Ошибка")) Err else Ac2, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
fun QueueCard(p: Project) {
    val ctx = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        for (u in uris) {
            try {
                ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
            }
            AppState.queue.add(QItem(u, (u.lastPathSegment ?: "видео").substringAfterLast('/').take(40)))
        }
    }
    val running = AppState.queueRunning
    CardBox {
        Label("ОЧЕРЕДЬ ВИДЕО")
        Text("Добавь несколько видео и запусти. Они обработаются по очереди сами, можно оставить телефон на ночь на зарядке. Результат в «Архиве».", color = Mu, fontSize = 13.sp)
        Spacer(Modifier.height(10.dp))
        Secondary("Добавить видео") { if (!running) pick.launch(arrayOf("video/*")) }
        for (item in AppState.queue.toList()) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    RawText(item.name, color = Tx, fontSize = 13.sp, maxLines = 1)
                    Text(item.status, color = Mu, fontSize = 12.sp)
                }
                if (!running) {
                    Text("Убрать", color = Err, fontSize = 13.sp, modifier = Modifier.clickable { AppState.queue.remove(item) }.padding(8.dp))
                }
            }
        }
        if (AppState.queue.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Primary(if (running) "Остановить очередь" else "Запустить очередь") {
                if (running) {
                    AppState.queueJob?.cancel()
                } else if (p.groqKey.isBlank() && !p.modelReady) {
                    AppState.queueStatus = "Вставь ключ Groq в Настройках или скачай офлайн-модель."
                } else {
                    startWork(ctx, "queue")
                }
            }
        }
        if (AppState.queueStatus.isNotEmpty()) {
            Text(AppState.queueStatus, color = Ac2, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

// Перевод субтитров на другой язык.
@Composable
fun TranslateCard(p: Project) {
    val ctx = LocalContext.current
    var lang by remember { mutableIntStateOf(0) }
    val names = listOf("английский", "испанский", "немецкий")
    CardBox {
        Label("ПЕРЕВОД СУБТИТРОВ")
        Text("ИИ переведёт субтитры на другой язык. Голос остаётся прежним. Перевод живёт, пока открыто приложение. Оригинал можно вернуть.", color = Mu, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        Segmented(listOf("English", "Español", "Deutsch"), lang) { lang = it }
        Spacer(Modifier.height(8.dp))
        Primary(if (p.aiBusy) "Идёт работа…" else "Перевести субтитры") {
            if (!p.aiBusy && !p.transcribing && p.segs.isNotEmpty()) {
                p.translateLang = names[lang]
                p.aiBusy = true
                p.aiStatus = "Начинаю…"
                p.trProgress = 0f
                startWork(ctx, "translate")
            }
        }
        Spacer(Modifier.height(8.dp))
        Secondary("Вернуть оригинал") { revertTranslation(p) }
    }
}

@Composable
fun CaptionDialog(p: Project, c: Pair<Long, Long>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var cap by remember { mutableStateOf(p.captions[c.first]) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Bg).systemBarsPadding()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                Text("Описание для клипа", color = Tx, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(14.dp))
                val cp = cap
                if (cp != null) {
                    CardBox {
                        RawText(cp.desc, color = Tx, fontSize = 15.sp)
                        Spacer(Modifier.height(8.dp))
                        RawText(cp.tags.joinToString(" "), color = Ac, fontSize = 14.sp)
                    }
                    Spacer(Modifier.height(10.dp))
                    Secondary("Скопировать описание и хэштеги") {
                        copyText(ctx, "Описание клипа", cp.text())
                        err = "Скопировано."
                    }
                    Spacer(Modifier.height(10.dp))
                }
                Primary(if (busy) "Пишу…" else if (cp == null) "Сгенерировать" else "Сгенерировать заново") {
                    if (!busy) {
                        if (p.groqKey.isBlank()) {
                            err = "Вставь ключ Groq в Настройках."
                        } else {
                            busy = true
                            err = ""
                            scope.launch {
                                try {
                                    val r = withContext(Dispatchers.Default) { aiCaption(p, listOf(c)) }
                                    val x = r.firstOrNull()
                                    if (x != null) {
                                        cap = x
                                        p.captions[c.first] = x
                                    } else {
                                        err = "ИИ не вернул описание, попробуй ещё раз."
                                    }
                                } catch (e: Exception) {
                                    err = friendlyError(e)
                                }
                                busy = false
                            }
                        }
                    }
                }
                if (err.isNotEmpty()) Text(err, color = if (err == "Скопировано.") Ac2 else Err, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                Spacer(Modifier.height(10.dp))
                Secondary("Закрыть") { onClose() }
            }
        }
    }
}
