package app.kliper

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Effect
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextureOverlay
import com.google.common.collect.ImmutableList

// «Залипательные» эффекты для TikTok и ручная настройка каждого клипа.

// Ручные настройки одного клипа. 0 значит «как во всех клипах».
class ClipCustom {
    var title by mutableStateOf("")
    var subs by mutableIntStateOf(0)      // 1 включить, 2 выключить
    var layout by mutableIntStateOf(0)    // 1 обычная, 2 вебка, 3 лицо
    var zoom by mutableIntStateOf(0)      // 1 нет, 2 плавный, 3 акценты
    var karaoke by mutableIntStateOf(0)   // 1 да, 2 нет
    var bar by mutableIntStateOf(0)       // 1 да, 2 нет
    var sat by mutableIntStateOf(0)       // залипалка: 1 включить, 2 выключить
    var sticker by mutableStateOf("")      // надпись поверх клипа
    var stickerPos by mutableIntStateOf(1) // 0 сверху, 1 в центре, 2 снизу
}

// То, что нужно знать про клип при экспорте: ручные настройки и заголовок-крючок от ИИ.
class RangeInfo(val custom: ClipCustom?, val hook: String)

fun satOn(p: Project, cu: ClipCustom?): Boolean = when (cu?.sat ?: 0) {
    1 -> true
    2 -> false
    else -> p.fxSat
}

// Какую долю высоты клипа занимает залипалка: 0, если она выключена.
fun satShare(p: Project, cu: ClipCustom?): Float = if (satOn(p, cu)) floatArrayOf(0.25f, 0.35f, 0.45f)[p.fxSatSize.coerceIn(0, 2)] else 0f

// ---------- простые расчёты (их легко проверить отдельно) ----------

fun wordRanges(text: String): List<IntRange> {
    val out = ArrayList<IntRange>()
    var i = 0
    while (i < text.length) {
        while (i < text.length && text[i] == ' ') i++
        val s = i
        while (i < text.length && text[i] != ' ') i++
        if (i > s) out.add(s until i)
    }
    return out
}

// Какое слово фразы сейчас звучит. f: доля времени фразы от 0 до 1. Время делим по слогам.
fun activeWord(text: String, f: Float): Int {
    val r = wordRanges(text)
    if (r.isEmpty()) return -1
    val w = r.map { syll(text.substring(it.first, it.last + 1)).toFloat() }
    val total = w.sum()
    var acc = 0f
    for (i in r.indices) {
        acc += w[i]
        if (f * total < acc) return i
    }
    return r.size - 1
}

// Всплытие субтитров: быстро растут с небольшим перелётом.
fun popScale(ageMs: Long): Float {
    if (ageMs >= 200L) return 1f
    val x = (ageMs.coerceAtLeast(0L) / 200f) - 1f
    val c1 = 1.70158f
    val c3 = c1 + 1f
    val e = 1f + c3 * x * x * x + c1 * x * x
    return 0.8f + 0.2f * e
}

// Увеличение кадра: режим 1 плавно приближает на 6% за клип, режим 2 добавляет короткие толчки на каждой новой фразе.
fun zoomAt(mode: Int, tMs: Long, punchesMs: List<Long>, durMs: Long): Float {
    var z = 1f
    if (mode == 1) {
        z += 0.06f * (tMs.toFloat() / durMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
    } else if (mode == 2) {
        z += 0.015f * (tMs.toFloat() / durMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
        var punch = 0f
        for (pm in punchesMs) {
            val a = tMs - pm
            if (a in 0..260) punch = maxOf(punch, 0.06f * (1f - a / 260f))
        }
        z += punch
    }
    return z
}

// ---------- эффекты Media3 ----------

class ZoomFx(private val mode: Int, private val punchesMs: List<Long>, private val durMs: Long) : MatrixTransformation {
    private var base = -1L

    override fun getMatrix(presentationTimeUs: Long): Matrix {
        if (base < 0) base = presentationTimeUs
        val z = zoomAt(mode, (presentationTimeUs - base) / 1000L, punchesMs, durMs)
        val m = Matrix()
        m.setScale(z, z)
        return m
    }
}

// Надпись поверх клипа с быстрым всплытием.
class StickerOverlay(text: String, private val pos: Int, k: Float) : BitmapOverlay() {
    private val bmp: Bitmap = renderTitleBitmap(text, k)
    private var base = -1L

    override fun getBitmap(presentationTimeUs: Long): Bitmap = bmp

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        if (base < 0) base = presentationTimeUs
        val sc = popScale((presentationTimeUs - base) / 1000L)
        val oy = when (pos) {
            0 -> 1f
            2 -> -1f
            else -> 0f
        }
        val by = when (pos) {
            0 -> 0.55f
            2 -> -0.55f
            else -> 0.1f
        }
        return OverlaySettings.Builder()
            .setOverlayFrameAnchor(0f, oy)
            .setBackgroundFrameAnchor(0f, by)
            .setScale(sc, sc)
            .build()
    }
}

// Тонкая полоска наверху, которая растёт за время клипа.
class BarOverlay(private val durMs: Long, outW: Int, k: Float, color: Int) : BitmapOverlay() {
    private val bmp: Bitmap = Bitmap.createBitmap(outW, maxOf(4, (8 * k).toInt()), Bitmap.Config.ARGB_8888).also { it.eraseColor(color) }
    private var base = -1L

    override fun getBitmap(presentationTimeUs: Long): Bitmap = bmp

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        if (base < 0) base = presentationTimeUs
        val f = (((presentationTimeUs - base) / 1000f) / durMs.coerceAtLeast(1L)).coerceIn(0.004f, 1f)
        return OverlaySettings.Builder()
            .setOverlayFrameAnchor(-1f, 1f)
            .setBackgroundFrameAnchor(-1f, 1f)
            .setScale(f, 1f)
            .build()
    }
}

// Субтитры с подсветкой звучащего слова и всплытием новой фразы.
class KaraokeSubOverlay(
    private val subs: List<Triple<Long, Long, String>>,
    private val clipStartMs: Long,
    private val style: Int,
    private val scale: Float,
    private val karaoke: Boolean,
    private val pop: Boolean,
    private val anchorY: Float = -0.38f
) : BitmapOverlay() {
    private val blank: Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    private val cache = HashMap<Int, Bitmap>()
    private var curSub = -2
    private var base = -1L
    private val plain: OverlaySettings = OverlaySettings.Builder()
        .setOverlayFrameAnchor(0f, 1f)
        .setBackgroundFrameAnchor(0f, anchorY)
        .build()

    private fun timeMs(presentationTimeUs: Long): Long {
        if (base < 0) base = presentationTimeUs
        return clipStartMs + (presentationTimeUs - base) / 1000L
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val t = timeMs(presentationTimeUs)
        val i = subs.indexOfFirst { t >= it.first && t < it.second }
        if (i < 0) return blank
        val s = subs[i]
        val w = if (karaoke) activeWord(s.third, ((t - s.first).toFloat() / (s.second - s.first).coerceAtLeast(1L) + 0.03f).coerceIn(0f, 0.999f)) else -1
        // Хранится только картинка текущей фразы, чтобы не занимать память.
        if (i != curSub) {
            cache.clear()
            curSub = i
        }
        return cache.getOrPut(w) { renderSub(s.third, style, scale, w) }
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        if (!pop) return plain
        val t = timeMs(presentationTimeUs)
        val i = subs.indexOfFirst { t >= it.first && t < it.second }
        if (i < 0) return plain
        val sc = popScale(t - subs[i].first)
        if (sc >= 0.999f) return plain
        return OverlaySettings.Builder()
            .setOverlayFrameAnchor(0f, 1f)
            .setBackgroundFrameAnchor(0f, anchorY)
            .setScale(sc, sc)
            .build()
    }
}

// Собирает весь список эффектов клипа: раскладка, зум, субтитры, заголовок, надпись части, полоска.
fun buildEffects(p: Project, r: Pair<Long, Long>, hookTitle: String, part: String?): MutableList<Effect> {
    val cu = p.rangeInfo[r.first]?.custom
    val fitLayout = if (p.cropFill) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT
    // Безопасный режим: если клип с эффектами не получился, делаем его по-простому.
    if (p.safe.contains(r.first) || p.safeMode) {
        val e0 = mutableListOf<Effect>(Presentation.createForWidthAndHeight(p.outW(), p.outH(), fitLayout))
        val sb = if (p.burnSubs && p.segs.isNotEmpty()) buildSubs(p.segs, r.first, r.second) else emptyList()
        val o = mutableListOf<TextureOverlay>()
        if (sb.isNotEmpty()) o.add(SubOverlay(sb, r.first, p.style, p.scale()))
        if (part != null) o.add(partOverlay(part, p.scale()))
        if (o.isNotEmpty()) e0.add(OverlayEffect(ImmutableList.copyOf(o)))
        return e0
    }
    var plan = p.plans[r.first]
    // Залипалка внизу: кадр сжимается до верхней части, а снизу идёт анимация.
    val share = satShare(p, cu)
    var anchorY = -0.38f
    if (share > 0f) {
        val style = p.fxSatStyle
        val anim = if (style >= 4) 1 + ((r.first / 1000L) % 4L).toInt() else style + 1
        plan = ClipPlan(plan?.cam, plan?.keys, plan?.blur ?: !p.cropFill, share, anim)
        anchorY = -1f + 2f * share + 0.30f
    } else if (p.style == 3) {
        anchorY = when (p.csPos) {
            1 -> -0.05f
            2 -> 0.45f
            else -> -0.38f
        }
    }
    val effs = mutableListOf<Effect>()
    if (plan != null) {
        effs.add(LayoutEffect(p.outW(), p.outH(), plan))
    } else if (p.fxBlur && !p.cropFill) {
        effs.add(LayoutEffect(p.outW(), p.outH(), ClipPlan(null, null, true)))
    } else {
        effs.add(Presentation.createForWidthAndHeight(p.outW(), p.outH(), fitLayout))
    }
    val subsOn = when (cu?.subs ?: 0) {
        1 -> true
        2 -> false
        else -> p.burnSubs
    }
    val subs = if (subsOn && p.segs.isNotEmpty()) buildSubs(p.segs, r.first, r.second) else emptyList()
    val zoom = when (cu?.zoom ?: 0) {
        1 -> 0
        2 -> 1
        3 -> 2
        else -> p.fxZoom
    }
    if (zoom != 0) effs.add(ZoomFx(zoom, subs.map { it.first - r.first }, r.second - r.first))
    val ov = mutableListOf<TextureOverlay>()
    val karaoke = when (cu?.karaoke ?: 0) {
        1 -> true
        2 -> false
        else -> p.fxKaraoke
    }
    if (subs.isNotEmpty()) {
        if (karaoke || p.fxPop || share > 0f || p.style == 3) ov.add(KaraokeSubOverlay(subs, r.first, p.style, p.scale(), karaoke, p.fxPop, anchorY))
        else ov.add(SubOverlay(subs, r.first, p.style, p.scale()))
    }
    val own = cu?.title?.trim() ?: ""
    val title = if (own.isNotEmpty()) own else hookTitle
    if (title.isNotBlank()) ov.add(TitleOverlay(title, p.scale()))
    if (part != null) ov.add(partOverlay(part, p.scale()))
    val stk = cu?.sticker?.trim() ?: ""
    if (stk.isNotEmpty()) ov.add(StickerOverlay(stk, cu?.stickerPos ?: 1, p.scale()))
    val bar = when (cu?.bar ?: 0) {
        1 -> true
        2 -> false
        else -> p.fxBar
    }
    if (bar) ov.add(BarOverlay(r.second - r.first, p.outW(), p.scale(), 0xFFFF5C8A.toInt()))
    if (ov.isNotEmpty()) effs.add(OverlayEffect(ImmutableList.copyOf(ov)))
    return effs
}
