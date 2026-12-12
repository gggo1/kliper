package app.kliper

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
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

// Страницы, где создаются бесплатные ключи.
const val GROQ_KEYS_URL = "https://console.groq.com/keys"
const val GEMINI_KEYS_URL = "https://aistudio.google.com/apikey"
const val PIXABAY_KEYS_URL = "https://pixabay.com/api/docs/"

fun openLink(ctx: Context, url: String) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        AppLog.err("ссылка", e)
    }
}

fun readClipboard(ctx: Context): String {
    return try {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim() ?: ""
    } catch (e: Exception) {
        ""
    }
}

// Две кнопки под полем ключа: открыть страницу, где ключ создаётся, и вставить скопированный ключ.
@Composable
fun KeyActions(url: String, onPaste: (String) -> Unit) {
    val ctx = LocalContext.current
    var note by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (url.isNotEmpty()) {
            Box(Modifier.weight(1f)) { Secondary("Получить ключ") { openLink(ctx, url) } }
        }
        Box(Modifier.weight(1f)) {
            Secondary("Вставить из буфера") {
                val t = readClipboard(ctx)
                if (t.isEmpty()) {
                    note = "Буфер обмена пуст. Скопируй ключ на странице сервиса."
                } else {
                    onPaste(t)
                    note = "Ключ вставлен."
                }
            }
        }
    }
    if (note.isNotEmpty()) Text(note, color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
}

// Окно первого запуска: три шага от создания ключа Groq до проверки связи.
@Composable
fun KeyWizard(p: Project, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var res by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Bg).systemBarsPadding()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                Text("Подключи ИИ", color = Tx, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text("Для точных субтитров, идей и оценки клипов нужен бесплатный ключ Groq. Карта не нужна, это займёт минуту.", color = Mu, fontSize = 14.sp)
                Spacer(Modifier.height(16.dp))
                CardBox {
                    Label("ШАГ 1")
                    Text("Открой страницу сервиса, войди и создай ключ в разделе API Keys. Скопируй его.", color = Tx, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    Secondary("Получить ключ") { openLink(ctx, GROQ_KEYS_URL) }
                }
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("ШАГ 2")
                    Text("Вернись в Клипер и вставь скопированный ключ.", color = Tx, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    Secondary("Вставить из буфера") {
                        val t = readClipboard(ctx)
                        if (t.isEmpty()) {
                            note = "Буфер обмена пуст. Скопируй ключ на странице сервиса."
                        } else {
                            p.groqKey = t
                            setKey(ctx, t)
                            note = "Ключ вставлен."
                        }
                    }
                    if (note.isNotEmpty()) Text(note, color = Ac2, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                }
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("ШАГ 3")
                    Text("Проверь, что ключ принят и связь с сервисом есть.", color = Tx, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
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
                    if (res.isNotEmpty()) Text(res, color = Mu, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "Без ключа работают редактор, стили субтитров, архив и автоклип с офлайн-распознаванием. Если сервис недоступен из твоей сети, проверка не пройдёт, а ИИ-функции будут недоступны. Ключи для озвучки Gemini и для «Видео по теме» (Pixabay) добавляются позже в Настройках.",
                    color = Mu, fontSize = 12.sp
                )
                Spacer(Modifier.height(16.dp))
                Primary(if (p.groqKey.isNotBlank()) "Готово" else "Позже") { onClose() }
            }
        }
    }
}
