package app.kliper

import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

// Редактор монтажа в стиле CapCut: ряд кусков, предпросмотр, обрезка, разделение, порядок, скорость, звук, эффекты.

class SegData(val id: Long, val start: Long, val end: Long, val speed: Float, val mute: Boolean)

private fun snapshotOf(segs: List<EditSeg>): List<SegData> = segs.map { SegData(it.id, it.start, it.end, it.speed, it.mute) }

class EditSeg(val id: Long, start: Long, end: Long, speed: Float = 1f, mute: Boolean = false) {
    var start by mutableLongStateOf(start)
    var end by mutableLongStateOf(end)
    var speed by mutableFloatStateOf(speed)
    var mute by mutableStateOf(mute)

    // Сколько секунд занимает кусок в готовом ролике.
    val outMs: Long get() = ((end - start) / speed).toLong()
}

fun newSeg(p: Project, s: Long, e: Long, speed: Float = 1f, mute: Boolean = false): EditSeg = EditSeg(p.nextSegId++, s, e, speed, mute)

private fun secs(ms: Long): String = String.format(Locale.US, "%.1f", ms / 1000f).replace('.', ',') + " с"

private fun speedLabel(v: Float): String = when (v) {
    0.5f -> "0,5×"
    1f -> "1×"
    1.5f -> "1,5×"
    else -> "2×"
}

private fun applySeg(player: ExoPlayer, s: EditSeg) {
    player.setPlaybackSpeed(s.speed)
    player.volume = if (s.mute) 0f else 1f
}

// Кадр-миниатюра для ленты монтажа. Загрузка с небольшой задержкой, чтобы не дёргать диск при обрезке.
@Composable
fun Frame(uri: Uri, ms: Long, modifier: Modifier) {
    val ctx = LocalContext.current
    var bmp by remember(uri) { mutableStateOf<ImageBitmap?>(null) }
    val q = (ms / 400L) * 400L
    LaunchedEffect(uri, q) {
        delay(120L)
        val b = withContext(Dispatchers.IO) { thumbOf(ctx, uri, q) }
        if (b != null) bmp = b
    }
    Box(modifier.background(S2)) {
        val b = bmp
        if (b != null) Image(b, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

// Кнопка панели инструментов: значок сверху, подпись снизу.
@Composable
private fun Tool(glyph: String, label: String, active: Boolean = false, onClick: () -> Unit) {
    Column(
        Modifier.width(66.dp).clip(RoundedCornerShape(10.dp))
            .background(if (active) S2 else Color.Transparent)
            .clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        RawText(glyph, color = if (active) Ac else Tx, fontSize = 20.sp)
        Text(label, color = if (active) Ac else Mu, fontSize = 11.sp, maxLines = 1)
    }
}

// Ограничивает число без исключения, даже если границы перепутались.
private fun Long.clampSafe(lo: Long, hi: Long): Long = if (hi < lo) lo else if (this < lo) lo else if (this > hi) hi else this

@Composable
fun EditorDialog(p: Project, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val uri = p.uri
    val segs = p.edit
    var sel by remember { mutableIntStateOf(0) }
    // Что открыто под лентой: 0 ничего, 1 скорость, 2 обрезка.
    var panel by remember { mutableIntStateOf(0) }
    var trimLo by remember { mutableLongStateOf(0L) }
    var trimHi by remember { mutableLongStateOf(0L) }
    // Границы обрезки считаются для выбранного куска. Если выбрать другой, пока панель открыта, пересчитываем.
    LaunchedEffect(sel) {
        val cur = segs.getOrNull(sel)
        if (panel == 2 && cur != null) {
            trimLo = (cur.start - 20000L).coerceAtLeast(0L)
            trimHi = maxOf(minOf(cur.end + 20000L, maxOf(p.durMs, cur.end)), trimLo + 2000L)
        }
    }
    var fxFor by remember { mutableStateOf<EditSeg?>(null) }
    var musicOpen by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var curIdx by remember { mutableIntStateOf(0) }
    var posMs by remember { mutableLongStateOf(0L) }
    var scrub by remember { mutableStateOf<Float?>(null) }
    var msg by remember { mutableStateOf("") }
    if (sel >= segs.size) sel = (segs.size - 1).coerceAtLeast(0)
    // История для отмены и повтора.
    val undoStack = remember { ArrayList<List<SegData>>() }
    val redoStack = remember { ArrayList<List<SegData>>() }
    fun pushUndo() {
        undoStack.add(snapshotOf(segs))
        if (undoStack.size > 50) undoStack.removeAt(0)
        redoStack.clear()
    }
    fun restore(d: List<SegData>) {
        segs.clear()
        for (x in d) segs.add(EditSeg(x.id, x.start, x.end, x.speed, x.mute))
        if (sel >= segs.size) sel = (segs.size - 1).coerceAtLeast(0)
    }

    val player = remember { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val i = player.currentMediaItemIndex
                if (i in p.edit.indices) {
                    sel = i
                    curIdx = i
                    applySeg(player, p.edit[i])
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }
        }
        player.addListener(l)
        onDispose {
            player.removeListener(l)
            player.release()
        }
    }

    // Плейлист пересобирается, когда меняется состав или границы кусков. Пока открыта обрезка, не трогаем.
    val sig = segs.joinToString(",") { "${it.id}:${it.start}:${it.end}" }
    LaunchedEffect(if (panel == 2) "trim" else sig) {
        if (panel != 2 && uri != null && segs.isNotEmpty()) {
            val items = segs.map { s ->
                MediaItem.Builder().setUri(uri)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(s.start).setEndPositionMs(s.end).build()
                    ).build()
            }
            val start = sel.coerceIn(0, items.size - 1)
            player.setMediaItems(items, start, 0L)
            player.prepare()
            player.pause()
            curIdx = start
            applySeg(player, segs[start])
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            posMs = player.currentPosition
            curIdx = player.currentMediaItemIndex.coerceIn(0, (segs.size - 1).coerceAtLeast(0))
            delay(100L)
        }
    }

    val total = segs.sumOf { it.outMs }
    var elapsed = 0L
    for (k in 0 until curIdx.coerceAtMost(segs.size)) elapsed += segs[k].outMs
    elapsed += (posMs / (segs.getOrNull(curIdx)?.speed ?: 1f)).toLong()
    val cur = segs.getOrNull(curIdx)
    val caption = if (cur == null) "" else {
        val t = cur.start + posMs
        p.segs.firstOrNull { t >= it.startMs && t < it.endMs }?.text ?: ""
    }

    // Перемотка по общей шкале: время готового ролика переводим в кусок и позицию внутри него.
    fun seekTotal(t: Long) {
        var acc = 0L
        for ((i, g) in segs.withIndex()) {
            if (t < acc + g.outMs || i == segs.size - 1) {
                val off = ((t - acc).coerceIn(0L, g.outMs) * g.speed).toLong().coerceIn(0L, (g.end - g.start).coerceAtLeast(0L))
                sel = i
                player.seekTo(i, off)
                applySeg(player, g)
                posMs = off
                curIdx = i
                return
            }
            acc += g.outMs
        }
    }
    fun togglePlay() {
        if (segs.isEmpty()) return
        if (player.isPlaying) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_ENDED) {
                player.seekTo(0, 0L)
                sel = 0
            }
            player.play()
        }
    }
    fun doExport() {
        if (!p.busy && !p.aiBusy && segs.isNotEmpty()) {
            player.pause()
            panel = 0
            p.aiBusy = true
            p.aiStatus = "Начинаю…"
            p.trProgress = 0f
            startWork(ctx, "edit")
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(curIdx) {
        if (curIdx in segs.indices) listState.animateScrollToItem(curIdx)
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding().padding(12.dp)) {
            // Шапка: название, отмена и повтор, экспорт, закрыть.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Монтаж", color = Tx, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                RawText(
                    "↶", color = if (undoStack.isNotEmpty()) Tx else Mu, fontSize = 22.sp,
                    modifier = Modifier.clickable {
                        if (undoStack.isNotEmpty()) {
                            redoStack.add(snapshotOf(segs))
                            restore(undoStack.removeAt(undoStack.size - 1))
                        }
                    }.padding(horizontal = 10.dp, vertical = 4.dp)
                )
                RawText(
                    "↷", color = if (redoStack.isNotEmpty()) Tx else Mu, fontSize = 22.sp,
                    modifier = Modifier.clickable {
                        if (redoStack.isNotEmpty()) {
                            undoStack.add(snapshotOf(segs))
                            restore(redoStack.removeAt(redoStack.size - 1))
                        }
                    }.padding(horizontal = 10.dp, vertical = 4.dp)
                )
                Box(
                    Modifier.clip(RoundedCornerShape(10.dp)).background(if (p.busy || p.aiBusy) S2 else Ac)
                        .clickable { doExport() }.padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(if (p.busy || p.aiBusy) "Идёт работа…" else "Экспорт", color = if (p.busy || p.aiBusy) Mu else OnAc, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                Text("✕", color = Mu, fontSize = 18.sp, modifier = Modifier.clickable { onClose() }.padding(horizontal = 12.dp, vertical = 6.dp))
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                if (uri == null || segs.isEmpty()) {
                    Text("Нет кусков. Отметь клипы на вкладке «Клипы» и нажми «Открыть в редакторе».", color = Mu, textAlign = TextAlign.Center)
                } else {
                    Box(Modifier.fillMaxHeight().aspectRatio(9f / 16f).clip(RoundedCornerShape(10.dp)).background(Color.Black)) {
                        AndroidView(
                            factory = { c ->
                                PlayerView(c).apply {
                                    this.player = player
                                    useController = false
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                        if (caption.isNotEmpty()) {
                            RawText(
                                caption, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                                modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)
                            )
                        }
                        // Нажатие по видео запускает и останавливает просмотр.
                        Box(
                            Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { togglePlay() },
                            contentAlignment = Alignment.Center
                        ) {
                            if (!playing) RawText("▶", color = Color.White.copy(alpha = 0.85f), fontSize = 44.sp)
                        }
                    }
                }
            }
            Text("Предпросмотр без эффектов и раскладки: они появятся в готовом ролике.", color = Mu, fontSize = 11.sp)
            Spacer(Modifier.height(6.dp))
            // Воспроизведение, время и перемотка пальцем по всему ролику.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(Ac).clickable { togglePlay() },
                    contentAlignment = Alignment.Center
                ) {
                    RawText(if (playing) "❚❚" else "▶", color = OnAc, fontSize = 15.sp)
                }
                Spacer(Modifier.width(10.dp))
                Text(fmt(elapsed) + " / " + fmt(total), color = Tx, fontSize = 13.sp)
                Slider(
                    value = scrub ?: (if (total > 0L) (elapsed.toFloat() / total).coerceIn(0f, 1f) else 0f),
                    onValueChange = { v ->
                        if (player.isPlaying) player.pause()
                        scrub = v
                        seekTotal((v * total).toLong())
                    },
                    onValueChangeFinished = { scrub = null },
                    modifier = Modifier.weight(1f).padding(start = 8.dp)
                )
            }
            Spacer(Modifier.height(4.dp))
            // Лента монтажа: у каждого куска кадры из видео, длина и отметка текущего места.
            LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(segs, key = { _, s -> s.id }) { i, s ->
                    val w = (s.outMs / 1000f * 16f).coerceIn(96f, 240f).dp
                    Box(
                        Modifier.width(w).height(64.dp).clip(RoundedCornerShape(8.dp)).background(S2)
                            .border(if (i == sel) 2.dp else 1.dp, if (i == sel) Ac else Line, RoundedCornerShape(8.dp))
                            .clickable {
                                if (panel == 2) panel = 0
                                sel = i
                                if (segs.isNotEmpty()) {
                                    player.seekTo(i, 0L)
                                    applySeg(player, s)
                                }
                            }
                            .pointerInput(s.id) {
                                // Долгое нажатие и перетаскивание меняют порядок кусков.
                                var dragX = 0f
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        pushUndo()
                                        sel = segs.indexOf(s).coerceAtLeast(0)
                                        dragX = 0f
                                    },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        dragX += amount.x
                                        val stepPx = w.toPx() + 6.dp.toPx()
                                        val now = segs.indexOf(s)
                                        if (dragX > stepPx / 2f && now in 0 until segs.size - 1) {
                                            segs.add(now + 1, segs.removeAt(now))
                                            sel = now + 1
                                            dragX -= stepPx
                                        } else if (dragX < -stepPx / 2f && now > 0) {
                                            segs.add(now - 1, segs.removeAt(now))
                                            sel = now - 1
                                            dragX += stepPx
                                        }
                                    },
                                    onDragEnd = { dragX = 0f },
                                    onDragCancel = { dragX = 0f }
                                )
                            }
                    ) {
                        if (uri != null) {
                            val n = (w.value / 64f).toInt().coerceIn(1, 4)
                            Row(Modifier.fillMaxSize()) {
                                for (k in 0 until n) {
                                    val t = s.start + (s.end - s.start) * (2 * k + 1) / (2 * n)
                                    Frame(uri, t, Modifier.weight(1f).fillMaxHeight())
                                }
                            }
                        }
                        RawText(
                            "" + (i + 1) + (if (s.speed != 1f) " " + speedLabel(s.speed) else "") + (if (s.mute) " 🔇" else ""),
                            color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.align(Alignment.TopStart).padding(3.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(5.dp)).padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                        RawText(
                            secs(s.outMs), color = Color.White, fontSize = 11.sp,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(3.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(5.dp)).padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                        if (i == curIdx) {
                            val frac = (posMs.toFloat() / (s.end - s.start).coerceAtLeast(1L)).coerceIn(0f, 1f)
                            Box(Modifier.offset(x = w * frac).fillMaxHeight().width(2.dp).background(Color.White))
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            val s = segs.getOrNull(sel)
            if (s != null) {
                // Панель под лентой: скорость или обрезка выбранного куска.
                if (panel == 1) {
                    ChipRow {
                        for (v in listOf(0.5f, 1f, 1.5f, 2f)) {
                            Chip(speedLabel(v), s.speed == v) {
                                pushUndo()
                                s.speed = v
                                applySeg(player, s)
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
                if (panel == 2) {
                    CardBox {
                        Text("Начало ${fmt(s.start)}, конец ${fmt(s.end)}, длина ${secs(s.end - s.start)}", color = Mu, fontSize = 12.sp)
                        Text("Начало", color = Tx, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                        Slider(
                            value = (s.start / 1000f).coerceIn(trimLo / 1000f, trimHi / 1000f),
                            onValueChange = { v -> s.start = (v * 1000f).toLong().clampSafe(trimLo, s.end - 1000L) },
                            valueRange = (trimLo / 1000f)..(trimHi / 1000f)
                        )
                        Text("Конец", color = Tx, fontSize = 13.sp)
                        Slider(
                            value = (s.end / 1000f).coerceIn(trimLo / 1000f, trimHi / 1000f),
                            onValueChange = { v -> s.end = (v * 1000f).toLong().clampSafe(s.start + 1000L, trimHi) },
                            valueRange = (trimLo / 1000f)..(trimHi / 1000f)
                        )
                        ChipRow {
                            Chip("Начало −0,1 с", false) { s.start = (s.start - 100L).coerceAtLeast(trimLo) }
                            Chip("Начало +0,1 с", false) { s.start = (s.start + 100L).coerceAtMost(s.end - 1000L) }
                            Chip("Конец −0,1 с", false) { s.end = (s.end - 100L).coerceAtLeast(s.start + 1000L) }
                            Chip("Конец +0,1 с", false) { s.end = (s.end + 100L).coerceAtMost(trimHi) }
                        }
                        Spacer(Modifier.height(6.dp))
                        Secondary("Готово") { panel = 0 }
                    }
                    Spacer(Modifier.height(4.dp))
                }
                // Панель инструментов: значок и подпись, листается вбок.
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    Tool("✂️", "Разделить") {
                        val i = player.currentMediaItemIndex.coerceIn(0, segs.size - 1)
                        val g = segs[i]
                        val t = g.start + player.currentPosition
                        if (t - g.start < 500L || g.end - t < 500L) {
                            msg = "Поставь воспроизведение внутри куска, подальше от краёв."
                        } else {
                            pushUndo()
                            val a = newSeg(p, g.start, t, g.speed, g.mute)
                            val b = newSeg(p, t, g.end, g.speed, g.mute)
                            segs.removeAt(i)
                            segs.add(i, b)
                            segs.add(i, a)
                            sel = i
                            msg = ""
                        }
                    }
                    Tool("📏", "Обрезать", panel == 2) {
                        if (panel == 2) {
                            panel = 0
                        } else {
                            pushUndo()
                            trimLo = (s.start - 20000L).coerceAtLeast(0L)
                            trimHi = maxOf(minOf(s.end + 20000L, maxOf(p.durMs, s.end)), trimLo + 2000L)
                            panel = 2
                        }
                    }
                    Tool("⏱", "Скорость", panel == 1) { panel = if (panel == 1) 0 else 1 }
                    Tool(if (s.mute) "🔇" else "🔊", "Звук", s.mute) {
                        pushUndo()
                        s.mute = !s.mute
                        applySeg(player, s)
                    }
                    Tool("✨", "Эффекты") { fxFor = s }
                    Tool("🎵", "Музыка", p.editMusic != null) { musicOpen = true }
                    Tool("📋", "Дубль") {
                        pushUndo()
                        segs.add(sel + 1, newSeg(p, s.start, s.end, s.speed, s.mute))
                        sel = sel + 1
                    }
                    Tool("⬅️", "Влево") {
                        if (sel > 0) {
                            pushUndo()
                            val x = segs.removeAt(sel)
                            segs.add(sel - 1, x)
                            sel = sel - 1
                        }
                    }
                    Tool("➡️", "Вправо") {
                        if (sel < segs.size - 1) {
                            pushUndo()
                            val x = segs.removeAt(sel)
                            segs.add(sel + 1, x)
                            sel = sel + 1
                        }
                    }
                    Tool("➕", "+10 с") {
                        val st = s.end
                        val en = minOf(p.durMs.coerceAtLeast(st + 1000L), st + 10000L)
                        if (en - st >= 1000L) {
                            pushUndo()
                            segs.add(sel + 1, newSeg(p, st, en))
                            sel = sel + 1
                        } else {
                            msg = "Дальше видео заканчивается."
                        }
                    }
                    Tool("🗑", "Удалить") {
                        pushUndo()
                        panel = 0
                        segs.removeAt(sel)
                        if (sel >= segs.size) sel = (segs.size - 1).coerceAtLeast(0)
                    }
                }
            }
            if (msg.isNotEmpty()) Text(msg, color = Err, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            if (p.aiBusy || p.trProgress > 0f) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { p.trProgress },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(9.dp)),
                    color = Ac2,
                    trackColor = S1
                )
                val eta = etaText(p.trProgress)
                if (eta.isNotEmpty()) Text(eta, color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            }
            if (p.aiStatus.isNotEmpty()) Text(p.aiStatus, color = if (p.aiStatus.startsWith("Ошибка")) Err else Ac2, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
    val f = fxFor
    if (f != null) ClipCustomDialog(p, Pair(-f.id, f.end)) { fxFor = null }
    if (musicOpen) MusicDialog(p) { musicOpen = false }
}

@Composable
private fun MusicDialog(p: Project, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? ->
        if (u != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
            }
            p.editMusic = u
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Bg).systemBarsPadding()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                Text("Музыка в монтаже", color = Tx, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(14.dp))
                CardBox {
                    val u = p.editMusic
                    if (u != null) {
                        RawText((u.lastPathSegment ?: "").substringAfterLast('/'), color = Tx, fontSize = 14.sp)
                        Spacer(Modifier.height(8.dp))
                    }
                    Secondary("Выбрать файл с музыкой") { pick.launch(arrayOf("audio/*")) }
                    Spacer(Modifier.height(12.dp))
                    Label("ГРОМКОСТЬ МУЗЫКИ")
                    Segmented(listOf("Тише", "Средне", "Громче"), p.editMusicVol) { p.editMusicVol = it }
                    Spacer(Modifier.height(12.dp))
                    Label("ПРИГЛУШАТЬ ПОД ГОЛОС")
                    Segmented(listOf("Выкл", "Вкл"), if (p.editDuck) 1 else 0) { p.editDuck = it == 1 }
                    Text("Когда в клипе говорят, музыка сама становится тише.", color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                    Spacer(Modifier.height(12.dp))
                    Secondary("Убрать музыку") { p.editMusic = null }
                }
                Spacer(Modifier.height(16.dp))
                Primary("Готово") { onClose() }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

// Экспорт монтажа: каждый кусок собирается отдельно с эффектами, потом куски склеиваются.
suspend fun exportTimeline(ctx: Context, p: Project) {
    val segs = p.edit.toList()
    if (segs.isEmpty()) throw Exception("В монтаже нет кусков")
    val files = ArrayList<File>()
    p.busy = true
    try {
        p.safe.clear()
        p.rangeInfo.clear()
        // Начала кусков должны быть разными: по ним хранятся эффекты.
        val ranges = ArrayList<Pair<Long, Long>>()
        val used = HashSet<Long>()
        for (s in segs) {
            var st = s.start
            while (!used.add(st)) st++
            ranges.add(Pair(st, maxOf(s.end, st + 500L)))
        }
        for ((i, s) in segs.withIndex()) p.rangeInfo[ranges[i].first] = RangeInfo(p.custom[-s.id], "")
        p.aiStatus = "Ищу вебку и лица…"
        safePrepare(ctx, p, ranges)
        for ((i, s) in segs.withIndex()) {
            currentCoroutineContext().ensureActive()
            p.aiStatus = "Монтирую: кусок ${i + 1} из ${segs.size}"
            p.trProgress = i.toFloat() / segs.size
            val f = File(ctx.cacheDir, "ed_$i.mp4")
            try {
                withContext(Dispatchers.Main) { runTransformer(ctx, buildClipItem(p, ranges[i], "", s.speed, s.mute), f) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.err("монтаж", e)
                if (!p.safe.add(ranges[i].first)) throw e
                p.plans.remove(ranges[i].first)
                p.aiStatus = "Эффекты не вышли, режу обычно: кусок ${i + 1}"
                withContext(Dispatchers.Main) { runTransformer(ctx, buildClipItem(p, ranges[i], "", s.speed, s.mute), f) }
            }
            files.add(f)
        }
        p.aiStatus = "Склеиваю ролик…"
        val out = File(ctx.cacheDir, "edit.mp4")
        val music = p.editMusic
        try {
            if (music == null) {
                withContext(Dispatchers.IO) { muxFiles(files, out, null, null) }
            } else {
                // Сначала склеиваем куски, потом подмешиваем музыку под их звук и заменяем звуковую дорожку.
                val raw = File(ctx.cacheDir, "edit_raw.mp4")
                withContext(Dispatchers.IO) { muxFiles(files, raw, null, null) }
                p.aiStatus = "Добавляю музыку…"
                val aac = withContext(Dispatchers.Default) {
                    val totalMs = readDuration(ctx, android.net.Uri.fromFile(raw)).coerceAtLeast(1000L)
                    val voice = try {
                        decodeStereo44(ctx, android.net.Uri.fromFile(raw), totalMs + 500L)
                    } catch (e: Exception) {
                        FloatArray(0)
                    }
                    val mus = decodeStereo44(ctx, music, totalMs + 500L)
                    val vol = floatArrayOf(0.2f, 0.35f, 0.55f)[p.editMusicVol.coerceIn(0, 2)]
                    encodeAac(mixDucking(voice, mus, (totalMs * 44100L / 1000L).toInt(), vol, p.editDuck))
                }
                withContext(Dispatchers.IO) { muxFiles(listOf(raw), out, aac, null) }
                raw.delete()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.err("монтаж", e)
            p.aiStatus = "Склеиваю другим способом…"
            withContext(Dispatchers.Main) { concatViaTransformer(ctx, files, out) }
        }
        saveToGallery(ctx, out, "edit_${System.currentTimeMillis() / 1000}.mp4")
        p.aiStatus = "Ролик готов, он в галерее, папка Movies/Klipper."
        p.status = p.aiStatus
        p.trProgress = 1f
    } finally {
        p.busy = false
        for (f in files) f.delete()
    }
}
