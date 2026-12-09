package app.kliper

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

// Отдельная область для запроса: ответ не пропадает, если сменить вкладку.
private val ideaScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private val IDEA_EXAMPLES = listOf(
    "Малоизвестное аниме" to "Напиши малоизвестное аниме с хорошей оценкой и скажи, какая серия лучше всего подходит для клипов.",
    "Малоизвестная манга" to "Напиши малоизвестную мангу с хорошей оценкой и скажи, какие главы лучше всего подходят для клипов.",
    "Что сейчас заходит" to "Какие жанры и темы аниме-клипов сейчас лучше всего заходят в TikTok и Shorts и почему."
)

private fun askIdeas(p: Project) {
    val q = p.ideaQ.trim()
    if (p.ideaBusy) return
    if (q.isEmpty()) {
        p.ideaErr = "Напиши, что подсказать."
        return
    }
    if (p.groqKey.isBlank()) {
        p.ideaErr = "Для идей нужен ключ Groq: вставь его в Настройках."
        return
    }
    p.ideaBusy = true
    p.ideaErr = ""
    val key = p.groqKey
    val hist = p.ideaHistory.toList()
    ideaScope.launch {
        try {
            val a = aiAsk(key, q, hist)
            if (a.isEmpty()) throw Exception("ИИ вернул пустой ответ, попробуй ещё раз.")
            p.ideaA = a
            p.ideaHistory.add(q to a)
            if (p.ideaHistory.size > 6) p.ideaHistory.removeAt(0)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.err("идеи", e)
            p.ideaErr = friendlyError(e)
        } finally {
            p.ideaBusy = false
        }
    }
}

@Composable
fun IdeasCard(p: Project) {
    val ctx = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    CardBox {
        Label("ИДЕИ ОТ ИИ")
        Text("Спроси, что снять: например, малоизвестное аниме с хорошей оценкой и серию, которая лучше всего подойдёт для клипов.", color = Mu, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = p.ideaQ,
            onValueChange = { p.ideaQ = it },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 5,
            placeholder = { Text("Твой запрос", color = Mu) }
        )
        Spacer(Modifier.height(6.dp))
        ChipRow {
            for ((label, full) in IDEA_EXAMPLES) Chip(label, false) { p.ideaQ = full }
            if (p.ideaA.isNotEmpty()) Chip("Ещё вариант", false) { p.ideaQ = "Предложи другой вариант, не повторяя прошлые." }
        }
        Spacer(Modifier.height(8.dp))
        Primary(if (p.ideaBusy) "ИИ думает…" else "Спросить ИИ") { askIdeas(p) }
        if (p.ideaErr.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(p.ideaErr, color = Err, fontSize = 13.sp)
        }
        if (p.ideaA.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(p.ideaA, color = Tx, fontSize = 14.sp)
            Spacer(Modifier.height(6.dp))
            Text("Оценки и номера серий ИИ мог перепутать. Проверь их на Shikimori или MyAnimeList, прежде чем брать видео.", color = Mu, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Secondary(if (copied) "Скопировано" else "Копировать ответ") {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("идеи", p.ideaA))
                copied = true
            }
            Spacer(Modifier.height(6.dp))
            val saved = p.ideaSaved.any { it.a == p.ideaA }
            Secondary(if (saved) "В избранном" else "В избранное") {
                if (!saved) {
                    p.ideaSaved.add(0, SavedIdea(p.ideaQ.trim(), p.ideaA))
                    while (p.ideaSaved.size > 30) p.ideaSaved.removeAt(p.ideaSaved.size - 1)
                    saveIdeas(ctx, p)
                }
            }
            Spacer(Modifier.height(6.dp))
            Secondary("Очистить") {
                p.ideaA = ""
                p.ideaErr = ""
                p.ideaHistory.clear()
                copied = false
            }
        }
        if (p.ideaSaved.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Label("ИЗБРАННОЕ")
            for (si in p.ideaSaved.toList()) {
                val title = si.a.lineSequence().firstOrNull { l -> l.isNotBlank() }?.trim()?.take(70) ?: si.q.take(70)
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    RawText(
                        title, color = Tx, fontSize = 14.sp, maxLines = 2,
                        modifier = Modifier.weight(1f).clickable {
                            p.ideaQ = si.q
                            p.ideaA = si.a
                            copied = false
                        }.padding(vertical = 8.dp)
                    )
                    RawText(
                        "✕", color = Mu, fontSize = 16.sp,
                        modifier = Modifier.clickable {
                            p.ideaSaved.remove(si)
                            saveIdeas(ctx, p)
                        }.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}
