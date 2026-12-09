package app.kliper

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Свои стили: сохраняем настройки раздела «Свой стиль» под именем и применяем одним нажатием.
@Composable
fun MyStylesCard(p: Project) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf("") }
    val current = p.myStyles.indexOfFirst { it.matches(p) }
    CardBox {
        Label("МОИ СТИЛИ")
        if (p.myStyles.isEmpty()) {
            Text("Настрой стиль выше и сохрани его, чтобы вернуться к нему в один тап.", color = Mu, fontSize = 13.sp)
        } else {
            ChipRow {
                for (m in p.myStyles.toList()) Chip(m.name, m.matches(p)) { m.applyTo(p) }
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(24) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Название стиля", color = Mu) }
        )
        Spacer(Modifier.height(8.dp))
        if (current >= 0) {
            Secondary("Этот стиль уже сохранён") { }
            Spacer(Modifier.height(6.dp))
            Secondary("Удалить стиль «${p.myStyles[current].name}»") {
                p.myStyles.removeAt(current)
                saveMyStyles(ctx, p)
            }
        } else {
            Secondary("Сохранить текущий стиль") {
                val n = name.trim().ifEmpty { "Стиль ${p.myStyles.size + 1}" }
                val st = MyStyle(n, p.csFill, p.csStroke, p.csBgOn, p.csBgColor, p.csSize, p.csPos)
                val same = p.myStyles.indexOfFirst { it.name == n }
                if (same >= 0) {
                    p.myStyles[same] = st
                } else if (p.myStyles.size < 12) {
                    p.myStyles.add(st)
                }
                saveMyStyles(ctx, p)
                name = ""
            }
            if (p.myStyles.size >= 12) {
                Spacer(Modifier.height(6.dp))
                Text("Максимум 12 стилей. Удали ненужный.", color = Mu, fontSize = 12.sp)
            }
        }
    }
}
