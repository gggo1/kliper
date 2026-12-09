package app.kliper

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.TextureOverlay

// Число слогов: речь течёт по слогам, а не по буквам, поэтому время делим по ним.
fun syll(s: String): Int = s.count { it.lowercaseChar() in "аеёиоуыэюяaeiouy" }.coerceAtLeast(1)

// Режем длинные фразы на короткие подписи и раздаём им время пропорционально слогам.
// pad = false: брать время фраз как есть (для озвучки, где оно известно точно).
fun buildSubs(segs: List<Seg>, fromMs: Long, toMs: Long, pad: Boolean = true, maxChars: Int = 34): List<Triple<Long, Long, String>> {
    val out = mutableListOf<Triple<Long, Long, String>>()
    val sorted = segs.sortedBy { it.startMs }
    for ((idx, s) in sorted.withIndex()) {
        val nextStart = sorted.getOrNull(idx + 1)?.startMs ?: Long.MAX_VALUE
        val endAdj = if (pad) maxOf(s.endMs, minOf(s.endMs + 350L, nextStart)) else s.endMs
        val startAdj = if (pad) maxOf(0L, s.startMs - 100L) else s.startMs
        if (endAdj <= fromMs || startAdj >= toMs) continue
        val words = s.text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) continue
        val groups = mutableListOf<String>()
        var cur = ""
        for (w in words) {
            if (cur.isNotEmpty() && cur.length + 1 + w.length > maxChars) {
                groups.add(cur)
                cur = w
            } else {
                cur = if (cur.isEmpty()) w else "$cur $w"
            }
        }
        if (cur.isNotEmpty()) groups.add(cur)
        val total = groups.sumOf { syll(it) }.coerceAtLeast(1)
        val dur = endAdj - startAdj
        var t = startAdj
        for (g in groups) {
            val part = dur * syll(g) / total
            out.add(Triple(t, t + part, g))
            t += part
        }
    }
    return out
}

private fun paint(color: Int, size: Float): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = color
    textSize = size
    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
}

// Свой стиль субтитров (стиль 3): цвета и размер задаёт пользователь.
object CustomSub {
    var fill = Color.WHITE
    var stroke = Color.BLACK
    var bgOn = false
    var bgColor = 0xFFFF5C8A.toInt()
    var size = 1f
}

private fun strokeOf(base: TextPaint, width: Float, strokeColor: Int = Color.BLACK): TextPaint = TextPaint(base).apply {
    style = Paint.Style.STROKE
    strokeWidth = width
    strokeJoin = Paint.Join.ROUND
    color = strokeColor
}

private fun layoutOf(text: CharSequence, p: TextPaint, w: Int, maxLines: Int = 6): StaticLayout =
    StaticLayout.Builder.obtain(text, 0, text.length, p, w)
        .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(maxLines).build()

// Эффекты в последовательности могут получать время от начала всего ролика, а не куска.
// Поэтому каждый объект запоминает время своего первого кадра и считает от него.
class SubOverlay(
    private val subs: List<Triple<Long, Long, String>>,
    private val clipStartMs: Long,
    private val style: Int,
    private val scale: Float = 1f
) : BitmapOverlay() {
    private val blank: Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    private val cache = HashMap<Int, Bitmap>()
    private var base = -1L
    private val settings: OverlaySettings = OverlaySettings.Builder()
        .setOverlayFrameAnchor(0f, 1f)
        .setBackgroundFrameAnchor(0f, -0.38f)
        .build()

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        if (base < 0) base = presentationTimeUs
        val t = clipStartMs + (presentationTimeUs - base) / 1000
        val i = subs.indexOfFirst { t >= it.first && t < it.second }
        if (i < 0) return blank
        return cache.getOrPut(i) { renderSub(subs[i].third, style, scale) }
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings

}

// Картинка с одной подписью. Используется и в наложении Media3, и при ручном рендере манга-видео.
fun renderSub(text: String, style: Int, k: Float, active: Int = -1): Bitmap {
    val w = (960 * k).toInt()
    val fillColor = when (style) {
        1 -> 0xFF2A0716.toInt()
        2 -> 0xFFFFD93D.toInt()
        3 -> CustomSub.fill
        else -> Color.WHITE
    }
    val fill = paint(fillColor, 60f * k * (if (style == 3) CustomSub.size else 1f))
    // Подсвеченное слово: у светлых стилей жёлтое, у жёлтого и розового белое.
    val shown: CharSequence = if (active >= 0) {
        val sp = SpannableStringBuilder(text)
        val rs = wordRanges(text)
        if (active < rs.size) {
            val hi = if (style == 0 || (style == 3 && CustomSub.fill == Color.WHITE)) 0xFFFFE04D.toInt() else Color.WHITE
            sp.setSpan(ForegroundColorSpan(hi), rs[active].first, rs[active].last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        sp
    } else {
        text
    }
    val l1 = layoutOf(shown, fill, w)
    val pad = (30 * k).toInt()
    val bmp = Bitmap.createBitmap(w + pad * 2, l1.height + pad * 2, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val plate = style == 1 || (style == 3 && CustomSub.bgOn)
    if (plate) {
        var maxW = 0f
        for (i in 0 until l1.lineCount) maxW = maxOf(maxW, l1.getLineWidth(i))
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (style == 1) 0xFFFF5C8A.toInt() else CustomSub.bgColor }
        val rect = RectF(
            pad + (w - maxW) / 2f - 26f * k, pad - 14f * k,
            pad + (w + maxW) / 2f + 26f * k, pad + l1.height + 14f * k
        )
        c.drawRoundRect(rect, 26f * k, 26f * k, bg)
        c.translate(pad.toFloat(), pad.toFloat())
        l1.draw(c)
    } else {
        val l2 = layoutOf(text, strokeOf(fill, 12f * k, if (style == 3) CustomSub.stroke else Color.BLACK), w)
        c.translate(pad.toFloat(), pad.toFloat())
        l2.draw(c)
        l1.draw(c)
    }
    return bmp
}

fun renderTitleBitmap(text: String, k: Float): Bitmap = outlined(text, 68f * k, (940 * k).toInt(), k, 3)

private fun outlined(text: String, size: Float, widthPx: Int, k: Float, maxLines: Int): Bitmap {
    val fill = paint(Color.WHITE, size)
    val l1 = layoutOf(text, fill, widthPx, maxLines)
    val l2 = layoutOf(text, strokeOf(fill, 13f * k), widthPx, maxLines)
    val pad = (20 * k).toInt()
    val bmp = Bitmap.createBitmap(widthPx + pad * 2, l1.height + pad * 2, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.translate(pad.toFloat(), pad.toFloat())
    l2.draw(c)
    l1.draw(c)
    return bmp
}

// Надпись «Часть 1/12» сверху клипа, над картинкой.
fun partOverlay(text: String, scale: Float = 1f): TextureOverlay {
    val size = 64f * scale
    val w = paint(Color.WHITE, size).measureText(text).toInt() + (40 * scale).toInt()
    val settings = OverlaySettings.Builder()
        .setOverlayFrameAnchor(0f, 1f)
        .setBackgroundFrameAnchor(0f, 0.62f)
        .build()
    return BitmapOverlay.createStaticBitmapOverlay(outlined(text, size, w, scale, 1), settings)
}

// Заголовок-крючок в первые секунды ролика.
class TitleOverlay(text: String, scale: Float = 1f) : BitmapOverlay() {
    private val blank: Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    private val bmp: Bitmap = outlined(text, 68f * scale, (940 * scale).toInt(), scale, 3)
    private var base = -1L
    private val settings: OverlaySettings = OverlaySettings.Builder()
        .setOverlayFrameAnchor(0f, 1f)
        .setBackgroundFrameAnchor(0f, 0.62f)
        .build()

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        if (base < 0) base = presentationTimeUs
        return if (presentationTimeUs - base < 3_500_000L) bmp else blank
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings
}
