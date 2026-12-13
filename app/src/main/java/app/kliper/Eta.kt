package app.kliper

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

// Оценка оставшегося времени по скорости работы с начала задачи.
// Показывается, когда готово хотя бы 3% и прошло 6 секунд, и сглаживается, чтобы цифра не прыгала.
class EtaCalc {
    private var t0 = 0L
    private var p0 = 0f
    private var lastP = 0f
    private var smooth = -1f

    fun update(progress: Float, now: Long): String {
        if (progress <= 0f || progress >= 1f) {
            t0 = 0L
            smooth = -1f
            lastP = progress
            return ""
        }
        if (t0 == 0L || progress + 0.001f < lastP) {
            t0 = now
            p0 = progress
            smooth = -1f
        }
        lastP = progress
        val dp = progress - p0
        val dt = (now - t0) / 1000f
        if (dp < 0.03f || dt < 6f) return ""
        val rest = (1f - progress) * dt / dp
        smooth = if (smooth < 0f) rest else smooth * 0.7f + rest * 0.3f
        return "осталось около " + restText(smooth)
    }
}

fun restText(sec: Float): String {
    val s = sec.toInt().coerceAtLeast(1)
    if (s < 45) return "меньше минуты"
    val min = (s + 30) / 60
    if (min < 60) return "$min мин"
    val h = min / 60
    val m = min % 60
    return if (m == 0) "$h ч" else "$h ч $m мин"
}

// Для экранов: пустая строка, пока оценить рано.
@Composable
fun etaText(progress: Float): String {
    val calc = remember { EtaCalc() }
    return calc.update(progress, System.currentTimeMillis())
}
