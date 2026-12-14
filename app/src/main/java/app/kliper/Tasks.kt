package app.kliper

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Одна строка в списке «Задачи»: название, статус, ход (меньше нуля: неизвестен) и действие «Стоп», если задачу можно остановить.
class TaskRow(val title: String, val status: String, val progress: Float, val stop: (() -> Unit)?)

// Все задачи, которые идут прямо сейчас, в одном списке.
fun activeTasks(p: Project): List<TaskRow> {
    val l = ArrayList<TaskRow>()
    val topic = AppState.topic
    val manga = AppState.manga
    val auto = AppState.auto
    if (p.busy) l.add(TaskRow("Сохраняю клипы", p.status, p.progress, null))
    if (p.aiBusy && !manga.working) l.add(TaskRow("ИИ работает", p.aiStatus, p.trProgress) { p.trJob?.cancel() })
    if (manga.working) l.add(TaskRow("Манга в видео", manga.status, -1f) { p.trJob?.cancel() })
    if (topic.building) l.add(TaskRow("Видео по теме", topic.status, topic.progress) { topic.job?.cancel() })
    if (AppState.edits.building) l.add(TaskRow("Эдит под музыку", AppState.edits.status, AppState.edits.progress) { AppState.edits.job?.cancel() })
    if (p.transcribing && !p.aiBusy) l.add(TaskRow("Распознаю речь", "${(p.trProgress * 100).toInt()}%", p.trProgress) { p.trJob?.cancel() })
    if (p.scanning) l.add(TaskRow("Ищу смены сцен", "${(p.scanProgress * 100).toInt()}%", p.scanProgress) { p.scanJob?.cancel() })
    if (auto.running) {
        l.add(TaskRow("Автопилот стримов", auto.status, -1f) {
            auto.running = false
            auto.job?.cancel()
            auto.say("Автопилот остановлен")
        })
    }
    if (AppState.queueRunning) l.add(TaskRow("Очередь видео", AppState.queueStatus, -1f) { AppState.queueJob?.cancel() })
    return l
}

// Полоска под шапкой: что сейчас работает, как идёт и кнопка «Стоп» у каждой задачи.
@Composable
fun TasksBar(p: Project) {
    val tasks = activeTasks(p)
    var open by remember { mutableStateOf(true) }
    if (tasks.isEmpty()) return
    Column(
        Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(12.dp)).background(S1).padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Text("Идёт задач: ${tasks.size}", color = Tx, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(if (open) "Свернуть" else "Показать", color = Mu, fontSize = 12.sp)
        }
        if (open) {
            for (t in tasks) {
                Spacer(Modifier.height(8.dp))
                val eta = key(t.title) { etaText(t.progress) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.title, color = Tx, fontSize = 13.sp)
                        if (t.status.isNotEmpty()) Text(t.status, color = Mu, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (eta.isNotEmpty()) Text(eta, color = Mu, fontSize = 12.sp)
                    }
                    val stop = t.stop
                    if (stop != null) {
                        Text("Стоп", color = Err, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { stop() }.padding(8.dp))
                    }
                }
                if (t.progress >= 0f) {
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { t.progress },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(9.dp)),
                        color = Ac, trackColor = S2
                    )
                }
            }
        }
    }
}

// Плашка о новой версии: появляется после автопроверки при запуске или после ручной проверки.
@Composable
fun UpdateBanner() {
    val info = UpdateState.info
    if (info == null || UpdateState.hidden) return
    val ctx = LocalContext.current
    Column(
        Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(12.dp)).background(S1).padding(12.dp)
    ) {
        Text(UpdateState.msg, color = if (UpdateState.failed) Err else Tx, fontSize = 13.sp)
        Row {
            if (info.apkUrl.isNotEmpty() && !UpdateState.loading) {
                Text(
                    "Скачать и установить", color = Ac, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { startUpdateInstall(ctx) }.padding(end = 20.dp, top = 8.dp, bottom = 4.dp)
                )
            }
            if (!UpdateState.loading) {
                Text("Позже", color = Mu, fontSize = 13.sp, modifier = Modifier.clickable { UpdateState.hidden = true }.padding(top = 8.dp, bottom = 4.dp))
            }
        }
    }
}
