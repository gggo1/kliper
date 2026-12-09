package app.kliper

import android.content.ContentUris
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Архив: все ролики, которые приложение сохранило в галерею (папка Movies/Klipper).
class LibItem(val uri: Uri, val name: String, val dateSec: Long, val durMs: Long, val size: Long)

fun loadLibrary(ctx: Context): List<LibItem> {
    val out = ArrayList<LibItem>()
    val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val proj = arrayOf(
        MediaStore.Video.Media._ID,
        MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.DATE_ADDED,
        MediaStore.Video.Media.DURATION,
        MediaStore.Video.Media.SIZE
    )
    try {
        val cur = ctx.contentResolver.query(
            base, proj, MediaStore.Video.Media.RELATIVE_PATH + " LIKE ?", arrayOf("Movies/Klipper%"),
            MediaStore.Video.Media.DATE_ADDED + " DESC"
        )
        if (cur != null) {
            cur.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val iDate = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val iDur = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val iSize = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                while (c.moveToNext()) {
                    out.add(
                        LibItem(
                            ContentUris.withAppendedId(base, c.getLong(iId)),
                            c.getString(iName) ?: "клип",
                            c.getLong(iDate), c.getLong(iDur), c.getLong(iSize)
                        )
                    )
                }
            }
        }
    } catch (e: Exception) {
    }
    return out
}

private fun libDate(sec: Long): String = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(sec * 1000L))

private fun libDur(ms: Long): String {
    val s = ms / 1000L
    return (s / 60L).toString() + ":" + (s % 60L).toString().padStart(2, '0')
}

@Composable
fun AutoCard(p: Project) {
    val ctx = LocalContext.current
    val a = AppState.auto
    LaunchedEffect(Unit) { a.load(ctx) }
    var draft by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            } catch (e: Exception) {
            }
            a.folder = uri.toString()
            a.save(ctx)
        }
    }
    CardBox(Modifier.padding(bottom = 14.dp)) {
        Label("Автопилот стримов")
        Text(
            "Termux пишет стрим кусками в папку. Клипер сам берёт готовые куски, распознаёт речь, оценивает моменты и режет лучшие. Клипы появятся ниже.",
            color = Mu, fontSize = 13.sp
        )
        Spacer(Modifier.height(12.dp))
        Text("Ссылка на стрим или видео", color = Tx, fontSize = 15.sp)
        Text(
            "Twitch (канал и записи), YouTube (прямой эфир), ссылка на .m3u8 или видеофайл. Для канала приложение само дождётся начала эфира.",
            color = Mu, fontSize = 12.sp
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            singleLine = true,
            placeholder = { Text("https://www.twitch.tv/имя_канала") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Secondary("Добавить ссылку") {
            val t = draft.trim()
            if (a.running) {
                a.say("Останови автопилот, чтобы менять ссылки")
            } else if (t.isNotEmpty() && classifyLink(t).kind >= 0) {
                if (!a.links.contains(t)) a.links.add(t)
                a.save(ctx)
                draft = ""
            } else if (t.isNotEmpty()) {
                a.say("Не понял ссылку. Нужен Twitch, YouTube, .m3u8 или видеофайл")
            }
        }
        for (l in a.links.toList()) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(l, color = Tx, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text("Убрать", color = Err, fontSize = 13.sp, modifier = Modifier.clickable {
                    if (!a.running) {
                        a.links.remove(l)
                        a.save(ctx)
                    }
                })
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            if (a.folder.isEmpty()) "Папка записей не выбрана (нужна только если пишешь через Termux)" else "Папка: " + Uri.decode(a.folder).substringAfterLast(":"),
            color = Tx, fontSize = 13.sp
        )
        Spacer(Modifier.height(8.dp))
        Secondary(if (a.folder.isEmpty()) "Выбрать папку записей" else "Сменить папку") { if (!a.running) pick.launch(null) }
        Spacer(Modifier.height(12.dp))
        Text("Минимальная оценка клипа", color = Tx, fontSize = 15.sp)
        Spacer(Modifier.height(6.dp))
        Segmented(listOf("6 и выше", "7 и выше", "8 и выше"), a.minIdx) { if (!a.running) { a.minIdx = it; a.save(ctx) } }
        Spacer(Modifier.height(10.dp))
        Text("Клипов с одного куска записи, не больше", color = Tx, fontSize = 15.sp)
        Spacer(Modifier.height(6.dp))
        Segmented(listOf("2", "3", "5"), a.perIdx) { if (!a.running) { a.perIdx = it; a.save(ctx) } }
        Spacer(Modifier.height(10.dp))
        Segmented(listOf("Оставлять куски", "Удалять после"), if (a.deleteDone) 1 else 0) { if (!a.running) { a.deleteDone = it == 1; a.save(ctx) } }
        Text("Относится к папке Termux. Куски, которые скачало приложение, после обработки удаляются само. Запись занимает много места: около 400 МБ за 10 минут.", color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(12.dp))
        Primary(if (a.running) "Остановить автопилот" else "Запустить автопилот") {
            if (a.running) {
                a.running = false
                a.job?.cancel()
                a.say("Автопилот остановлен")
            } else if (a.folder.isEmpty() && a.links.isEmpty()) {
                a.say("Добавь ссылку на стрим или выбери папку записей")
            } else if (p.groqKey.isBlank()) {
                a.say("Вставь ключ Groq в настройках")
            } else {
                a.running = true
                startWork(ctx, "auto")
            }
        }
        if (a.log.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            for (line in a.log) {
                Text(line, color = Mu, fontSize = 12.sp)
            }
        }
        if (a.made > 0) {
            Spacer(Modifier.height(6.dp))
            Text("Сделано клипов за этот запуск: " + a.made, color = Ac, fontSize = 12.sp)
        }
    }
}

@Composable
fun LibraryScreen() {
    val ctx = LocalContext.current
    var list by remember { mutableStateOf<List<LibItem>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<LibItem?>(null) }
    val madeNow = AppState.auto.made
    LaunchedEffect(reload, madeNow) {
        list = withContext(Dispatchers.IO) { loadLibrary(ctx) }
        loaded = true
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item { Title("Архив клипов", "Всё, что приложение уже сделало. Нажми на ролик, чтобы посмотреть.") }
        item { AutoCard(AppState.project) }
        if (!loaded) {
            item { Text("Загружаю…", color = Mu, fontSize = 13.sp) }
        } else if (list.isEmpty()) {
            item { Text("Пока пусто. Готовые клипы и ролики из манги появятся здесь.", color = Mu, fontSize = 13.sp) }
        } else {
            item { Text("Всего роликов: " + list.size, color = Mu, fontSize = 12.sp, modifier = Modifier.padding(bottom = 10.dp)) }
            items(list) { x ->
                CardBox(Modifier.padding(bottom = 10.dp).clickable { open = x }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Thumb(x.uri, 500L)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            RawText(x.name, color = Tx, fontSize = 14.sp, maxLines = 1)
                            Spacer(Modifier.height(4.dp))
                            Text(libDate(x.dateSec) + " · " + libDur(x.durMs) + " · " + (x.size / 1048576L) + " МБ", color = Mu, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
    val cur = open
    if (cur != null) {
        LibraryPlayer(cur, { open = null }, { open = null; reload++ })
    }
}

@Composable
fun LibraryPlayer(x: LibItem, onClose: () -> Unit, onDeleted: () -> Unit) {
    val ctx = LocalContext.current
    val player = remember(x.uri) {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(MediaItem.fromUri(x.uri))
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    var sure by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
            AndroidView(
                factory = { c ->
                    PlayerView(c).apply {
                        this.player = player
                        useController = true
                    }
                },
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                val cap = remember(x.name) { CaptionStore.get(x.name) }
                if (cap != null) {
                    RawText(cap.desc, color = Color.White, fontSize = 13.sp)
                    RawText(cap.tags.joinToString(" "), color = Ac, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp, bottom = 6.dp))
                    Secondary("Скопировать описание и хэштеги") {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Описание клипа", cap.text()))
                        msg = "Скопировано."
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (msg.isNotEmpty()) {
                    Text(msg, color = Err, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
                }
                Primary("Поделиться") {
                    try {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "video/mp4"
                            putExtra(Intent.EXTRA_STREAM, x.uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        ctx.startActivity(Intent.createChooser(send, tr("Поделиться клипом")))
                    } catch (e: Exception) {
                        msg = "Не удалось открыть список приложений."
                    }
                }
                Spacer(Modifier.height(8.dp))
                Secondary(if (sure) "Точно удалить?" else "Удалить") {
                    if (!sure) {
                        sure = true
                    } else {
                        val ok = try {
                            ctx.contentResolver.delete(x.uri, null, null) > 0
                        } catch (e: Exception) {
                            false
                        }
                        if (ok) {
                            onDeleted()
                        } else {
                            sure = false
                            msg = "Не удалось удалить. Удали файл через галерею."
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Secondary("Закрыть") { onClose() }
            }
        }
    }
}
