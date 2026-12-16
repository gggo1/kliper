package app.kliper

import android.content.Context
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit

// Язык интерфейса: 0 по системе, 1 русский, 2 английский.
// Надписи в коде русские. При английском языке они переводятся при показе по словарю EN_DICT.
object Lang {
    var en by mutableStateOf(false)
    var mode by mutableIntStateOf(0)

    fun init(ctx: Context) {
        mode = ctx.getSharedPreferences("kliper", 0).getInt("lang", 0)
        en = when (mode) {
            1 -> false
            2 -> true
            else -> java.util.Locale.getDefault().language != "ru"
        }
        synchronized(cache) { cache.clear() }
    }

    fun set(ctx: Context, v: Int) {
        ctx.getSharedPreferences("kliper", 0).edit().putInt("lang", v).apply()
        init(ctx)
    }
}

private val cache = HashMap<String, String>()

private fun hasCyr(s: String): Boolean {
    for (c in s) if ((c in 'А'..'я') || c == 'ё' || c == 'Ё') return true
    return false
}

private class Tpl(val re: Regex, val en: String, val litLen: Int)

private val TPLS: List<Tpl> by lazy {
    val out = ArrayList<Tpl>()
    val ph = Regex("\\{\\d+\\}")
    for ((k, v) in EN_DICT) {
        if (!ph.containsMatchIn(k)) continue
        val parts = k.split(ph)
        val sb = StringBuilder("^")
        for ((i, part) in parts.withIndex()) {
            sb.append(Regex.escape(part))
            if (i < parts.size - 1) sb.append("(.*?)")
        }
        sb.append('$')
        out.add(Tpl(Regex(sb.toString(), RegexOption.DOT_MATCHES_ALL), v, parts.sumOf { it.length }))
    }
    out.sortByDescending { it.litLen }
    out
}

// Куски фраз для сообщений, склеенных из нескольких частей.
private val FRAGS: List<String> by lazy {
    EN_DICT.keys.filter { it.length >= 6 && !it.contains('{') }.sortedByDescending { it.length }
}

private val PH_USE = Regex("\\{(\\d+)\\}")

private fun translate(s: String, depth: Int): String {
    val d = EN_DICT[s]
    if (d != null) return d
    if (depth < 2) {
        for (t in TPLS) {
            val m = t.re.matchEntire(s) ?: continue
            return PH_USE.replace(t.en) { x ->
                val gi = x.groupValues[1].toInt() + 1
                val g = if (gi < m.groupValues.size) m.groupValues[gi] else ""
                translate(g, depth + 1)
            }
        }
    }
    var r = s
    for (k in FRAGS) {
        if (r.contains(k)) r = r.replace(k, EN_DICT[k] ?: k)
    }
    // Единицы измерения рядом с числами.
    r = r.replace(" мс", " ms")
    r = UNIT_SEC.replace(r, " s")
    r = UNIT_MIN.replace(r, " min")
    r = UNIT_H.replace(r, " h")
    r = UNIT_KB.replace(r, " KB")
    r = UNIT_MB.replace(r, " MB")
    r = UNIT_GB.replace(r, " GB")
    return r
}

private val UNIT_SEC = Regex("(?<=\\d) с(?=\\s|$|[.,)])")
private val UNIT_MIN = Regex("(?<=\\d) мин(?=\\s|$|[.,)])")
private val UNIT_H = Regex("(?<=\\d) ч(?=\\s|$|[.,)])")
private val UNIT_KB = Regex("(?<=\\d) КБ(?=\\s|$|[.,)])")
private val UNIT_MB = Regex("(?<=\\d) МБ(?=\\s|$|[.,)])")
private val UNIT_GB = Regex("(?<=\\d) ГБ(?=\\s|$|[.,)])")

// Перевод надписи на выбранный язык. На русском возвращает текст как есть.
fun tr(s: String): String {
    if (!Lang.en || s.isEmpty() || !hasCyr(s)) return s
    synchronized(cache) {
        val c = cache[s]
        if (c != null) return c
    }
    val r = translate(s, 0)
    synchronized(cache) {
        if (cache.size > 3000) cache.clear()
        cache[s] = r
    }
    return r
}

// Text, который переводит надпись. Файлы приложения используют его вместо Text из material3.
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    style: TextStyle = LocalTextStyle.current
) {
    androidx.compose.material3.Text(
        text = tr(text), modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight,
        fontFamily = fontFamily, letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign,
        lineHeight = lineHeight, overflow = overflow, softWrap = softWrap, maxLines = maxLines, style = style
    )
}

// Text без перевода: для текста пользователя и ИИ (фразы, описания, имена файлов).
@Composable
fun RawText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    style: TextStyle = LocalTextStyle.current
) {
    androidx.compose.material3.Text(
        text = text, modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight,
        fontFamily = fontFamily, letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign,
        lineHeight = lineHeight, overflow = overflow, softWrap = softWrap, maxLines = maxLines, style = style
    )
}
