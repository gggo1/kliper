package app.kliper

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// Ручная настройка одного клипа. «Как везде» берёт общие настройки из Настроек.
@Composable
fun ClipCustomDialog(p: Project, c: Pair<Long, Long>, onClose: () -> Unit) {
    val cu = p.custom.getOrPut(c.first) { ClipCustom() }
    val ai = p.rates[c.first]?.title ?: ""
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Bg).systemBarsPadding()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                Text("Настроить клип", color = Tx, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text("Эти настройки только для этого клипа. «Как везде» берёт общие из Настроек.", color = Mu, fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                CardBox {
                    Label("ЗАГОЛОВОК В НАЧАЛЕ")
                    OutlinedTextField(
                        value = cu.title,
                        onValueChange = { cu.title = it },
                        placeholder = { Text("Пусто: как везде") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (ai.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Secondary("Взять от ИИ: " + ai.take(40)) { cu.title = ai }
                    }
                }
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("СУБТИТРЫ")
                    Segmented(listOf("Как везде", "Вкл", "Выкл"), cu.subs) { cu.subs = it }
                    Spacer(Modifier.height(12.dp))
                    Label("ПОДСВЕТКА СЛОВ")
                    Segmented(listOf("Как везде", "Да", "Нет"), cu.karaoke) { cu.karaoke = it }
                }
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("РАСКЛАДКА")
                    Segmented(listOf("Как везде", "Обычная", "Вебка", "Лицо"), cu.layout) { cu.layout = it }
                    Spacer(Modifier.height(12.dp))
                    Label("ЗУМ")
                    Segmented(listOf("Как везде", "Нет", "Плавный", "Акценты"), cu.zoom) { cu.zoom = it }
                    Spacer(Modifier.height(12.dp))
                    Label("ПОЛОСКА ПРОГРЕССА")
                    Segmented(listOf("Как везде", "Да", "Нет"), cu.bar) { cu.bar = it }
                    Spacer(Modifier.height(12.dp))
                    Label("ЗАЛИПАЛКА ВНИЗУ")
                    Segmented(listOf("Как везде", "Вкл", "Выкл"), cu.sat) { cu.sat = it }
                }
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("НАДПИСЬ НА КЛИПЕ")
                    OutlinedTextField(
                        value = cu.sticker,
                        onValueChange = { cu.sticker = it },
                        placeholder = { Text("Например: ЖДИ КОНЦА") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Segmented(listOf("Сверху", "В центре", "Снизу"), cu.stickerPos) { cu.stickerPos = it }
                }
                Spacer(Modifier.height(16.dp))
                Primary("Готово") { onClose() }
                Spacer(Modifier.height(8.dp))
                Secondary("Сбросить настройки клипа") {
                    p.custom.remove(c.first)
                    onClose()
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}
