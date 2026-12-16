package app.kliper

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.resume

class MangaState {
    var title by mutableStateOf("")
    var manual by mutableStateOf("")
    var script by mutableStateOf("")
    val images = mutableStateListOf<Uri>()
    var voiceId by mutableStateOf("irina")
    var voicePath by mutableStateOf("")
    var voiceMs by mutableLongStateOf(0L)
    var voiceSegs by mutableStateOf<List<Seg>>(emptyList())
    var voiceRate by mutableIntStateOf(1)
    var voicePreset by mutableIntStateOf(0)
    var geminiVoice by mutableIntStateOf(0)
    var hook by mutableStateOf("")
    var caption by mutableStateOf("")
    var tags by mutableStateOf("")
    var musicHint by mutableIntStateOf(-1)
    var info by mutableStateOf("")
    var musicMode by mutableIntStateOf(1)
    var mood by mutableIntStateOf(3)
    var musicUri by mutableStateOf<Uri?>(null)
    var musicName by mutableStateOf("")
    var fill by mutableStateOf(false)
    var fast by mutableStateOf(true)
    var subLag by mutableIntStateOf(1)
    var working by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var player: android.media.MediaPlayer? = null
    var status by mutableStateOf("")
}

// ---------- озвучка встроенным синтезатором речи телефона (работает офлайн, если установлен русский голос)
suspend fun synthVoice(ctx: Context, text: String, rate: Float): File? = suspendCancellableCoroutine { cont ->
    val file = File(ctx.cacheDir, "voice.wav")
    file.delete()
    var tts: TextToSpeech? = null
    tts = TextToSpeech(ctx.applicationContext) { status ->
        val t = tts
        if (status != TextToSpeech.SUCCESS || t == null) {
            if (cont.isActive) cont.resume(null)
        } else {
            val lang = t.setLanguage(Locale("ru", "RU"))
            if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
                t.shutdown()
                if (cont.isActive) cont.resume(null)
            } else {
                t.setSpeechRate(rate)
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        t.shutdown()
                        if (cont.isActive) cont.resume(file)
                    }

                    override fun onError(utteranceId: String?) {
                        t.shutdown()
                        if (cont.isActive) cont.resume(null)
                    }
                })
                val r = t.synthesizeToFile(text, Bundle(), file, "kliper")
                if (r != TextToSpeech.SUCCESS) {
                    t.shutdown()
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }
    cont.invokeOnCancellation { tts?.shutdown() }
}

const val MOOD_AI = 99
val MOOD_NAMES = listOf(
    "Спокойная", "Грустная", "Тревожная", "Опенинг", "Эпичная", "Лоу-фай", "Романтика",
    "Мрачная", "Весёлая", "Экшен", "Синтвейв", "Пианино", "Таинственная"
)

private class MStyle(
    val bpm: Double, val chords: List<IntArray>, val bars: Int, val pad: Double, val trem: Boolean,
    val lead: Int, val leadGain: Double, val bass: Int, val bassGain: Double, val drums: Int, val drumGain: Double
)

private fun mstyle(i: Int): MStyle = when (i) {
    0 -> MStyle(72.0, listOf(intArrayOf(48, 52, 55, 59), intArrayOf(45, 48, 52, 55), intArrayOf(41, 45, 48, 52), intArrayOf(43, 47, 50, 52)), 2, 0.4, false, 0, 0.33, 0, 0.22, 0, 0.0)
    1 -> MStyle(62.0, listOf(intArrayOf(45, 48, 52), intArrayOf(41, 45, 48), intArrayOf(48, 52, 55), intArrayOf(43, 47, 50)), 2, 0.4, false, 0, 0.30, 0, 0.22, 0, 0.0)
    2 -> MStyle(96.0, listOf(intArrayOf(50, 53, 57), intArrayOf(46, 50, 53), intArrayOf(43, 46, 50), intArrayOf(45, 49, 52)), 2, 0.45, true, 0, 0.20, 0, 0.22, 1, 0.28)
    3 -> MStyle(164.0, listOf(intArrayOf(57, 60, 64), intArrayOf(53, 57, 60), intArrayOf(48, 52, 55), intArrayOf(55, 59, 62)), 1, 0.22, false, 1, 0.16, 1, 0.30, 2, 0.55)
    4 -> MStyle(84.0, listOf(intArrayOf(50, 53, 57), intArrayOf(46, 50, 53), intArrayOf(53, 57, 60), intArrayOf(48, 52, 55)), 2, 0.5, false, 2, 0.10, 0, 0.28, 3, 0.5)
    5 -> MStyle(78.0, listOf(intArrayOf(50, 53, 57, 60), intArrayOf(43, 47, 50, 53), intArrayOf(48, 52, 55, 59), intArrayOf(45, 48, 52, 55)), 1, 0.12, false, 6, 0.30, 2, 0.26, 4, 0.40)
    6 -> MStyle(68.0, listOf(intArrayOf(48, 52, 55), intArrayOf(45, 48, 52), intArrayOf(41, 45, 48), intArrayOf(43, 47, 50)), 2, 0.45, false, 0, 0.30, 0, 0.20, 0, 0.0)
    7 -> MStyle(55.0, listOf(intArrayOf(50, 53, 57), intArrayOf(51, 54, 58), intArrayOf(49, 53, 56), intArrayOf(50, 53, 56)), 2, 0.5, true, 3, 0.15, 0, 0.30, 1, 0.25)
    8 -> MStyle(128.0, listOf(intArrayOf(48, 52, 55), intArrayOf(41, 45, 48), intArrayOf(43, 47, 50), intArrayOf(48, 52, 55)), 1, 0.15, false, 5, 0.22, 2, 0.30, 6, 0.35)
    9 -> MStyle(152.0, listOf(intArrayOf(52, 55, 59), intArrayOf(48, 52, 55), intArrayOf(50, 54, 57), intArrayOf(52, 55, 59)), 1, 0.20, false, 1, 0.15, 1, 0.34, 7, 0.55)
    10 -> MStyle(108.0, listOf(intArrayOf(57, 60, 64), intArrayOf(53, 57, 60), intArrayOf(48, 52, 55), intArrayOf(55, 59, 62)), 2, 0.30, false, 1, 0.14, 1, 0.30, 5, 0.45)
    11 -> MStyle(66.0, listOf(intArrayOf(45, 48, 52, 55), intArrayOf(41, 45, 48, 52), intArrayOf(48, 52, 55, 59), intArrayOf(43, 47, 50, 52)), 2, 0.12, false, 4, 0.35, 0, 0.18, 0, 0.0)
    else -> MStyle(70.0, listOf(intArrayOf(45, 48, 52), intArrayOf(43, 47, 50), intArrayOf(41, 45, 48), intArrayOf(40, 44, 47)), 2, 0.30, false, 3, 0.25, 0, 0.20, 0, 0.0)
}

// ---------- фоновая музыка, написанная кодом (без интернета и моделей)
fun genMusic(ctx: Context, style: Int, sec: Int): File {
    val ms = mstyle(style)
    val sr = 44100
    val n = sr * sec
    val beat = 60.0 / ms.bpm
    val sixteenth = beat / 4
    val barSec = beat * 4
    val chordLen = barSec * ms.bars
    val pi2 = 2 * Math.PI
    fun hz(m: Int): Double = 440.0 * Math.pow(2.0, (m - 69) / 12.0)
    val d = ms.drums
    val kickSet = when (d) {
        1 -> intArrayOf(0, 3)
        2 -> intArrayOf(0, 6, 8, 10)
        3 -> intArrayOf(0, 8)
        4 -> intArrayOf(0, 10)
        5 -> intArrayOf(0, 4, 8, 12)
        6 -> intArrayOf(0, 8)
        7 -> intArrayOf(0, 3, 6, 8, 10, 14)
        else -> intArrayOf()
    }
    val snareSet = if (d == 2 || d == 3 || d == 4 || d == 5 || d == 6 || d == 7) intArrayOf(4, 12) else intArrayOf()
    val kickDecay = if (d == 3) 7.0 else 14.0
    val snareDecay = when (d) { 3 -> 18.0; 4 -> 20.0; else -> 26.0 }
    val evs4 = intArrayOf(0, 6, 10)
    val evs6 = intArrayOf(0, 6)
    val sig = DoubleArray(n)
    var peak = 0.0
    var seed = 12345
    var prevNoise = 0.0
    for (i in 0 until n) {
        val t = i.toDouble() / sr
        val bar = (t / barSec).toInt()
        val chord = ms.chords[(bar / ms.bars) % ms.chords.size]
        val ct = t % chordLen
        val env = minOf(1.0, ct / 0.6) * minOf(1.0, (chordLen - ct) / 0.6)
        var pad = 0.0
        for (m in chord) {
            val f = hz(m + 12)
            pad += Math.sin(pi2 * f * t) + 0.5 * Math.sin(pi2 * f * 1.004 * t)
        }
        pad = pad / (chord.size * 1.5) * env * ms.pad
        if (ms.trem) pad *= 0.75 + 0.25 * Math.sin(pi2 * 5.0 * t)
        val s16 = (t / sixteenth).toInt()
        val lt = t - s16 * sixteenth
        val step = s16 % 16
        seed = seed * 1664525 + 1013904223
        val noise = ((seed ushr 8) and 0xFFFFFF) / 8388608.0 - 1.0
        var v = pad
        when (ms.lead) {
            0 -> {
                val half = beat / 2
                val s8 = (t / half).toInt()
                val l8 = t - s8 * half
                val fr = hz(chord[s8 % chord.size] + 24)
                v += ms.leadGain * Math.exp(-l8 * 6.0) * (Math.sin(pi2 * fr * t) + 0.3 * Math.sin(pi2 * fr * 2 * t))
            }
            1 -> {
                val note = chord[(s16 * 3) % chord.size] + 24 + (if (step % 8 >= 4) 12 else 0)
                val fr = hz(note)
                val saw = (t * fr) % 1.0 * 2 - 1
                v += ms.leadGain * Math.exp(-lt * 14.0) * (0.6 * saw + 0.4 * Math.sin(pi2 * fr * t))
            }
            2 -> {
                val fr = hz(chord[chord.size - 1] + 24)
                val saw = (t * fr) % 1.0 * 2 - 1
                v += ms.leadGain * minOf(1.0, ct / 1.2) * env * saw
            }
            3 -> {
                val evStep = s16 - s16 % 8
                val tau = t - evStep * sixteenth
                val bn = chord[(evStep / 8) % chord.size] + 36 + (if ((evStep / 8) % 2 == 1) 7 else 0)
                val fr = hz(bn)
                v += ms.leadGain * Math.exp(-tau * 1.8) * (Math.sin(pi2 * fr * t) + 0.5 * Math.sin(pi2 * fr * 2.76 * t)) * minOf(1.0, tau * 200)
            }
            4 -> {
                var lastEv = -1
                var ei = -1
                for (k in evs4.indices) if (evs4[k] <= step) {
                    lastEv = evs4[k]
                    ei = k
                }
                val tau: Double
                val idx: Int
                if (lastEv < 0) {
                    tau = (step + 16 - evs4[2]) * sixteenth + lt
                    idx = bar * 3 - 1
                } else {
                    tau = (step - lastEv) * sixteenth + lt
                    idx = bar * 3 + ei
                }
                val ci = ((idx % chord.size) + chord.size) % chord.size
                val fr = hz(chord[ci] + 24 + (if (idx % 5 == 0) 12 else 0))
                v += ms.leadGain * Math.exp(-tau * 2.5) * minOf(1.0, tau * 80) *
                    (Math.sin(pi2 * fr * t) + 0.4 * Math.sin(pi2 * fr * 2 * t) + 0.2 * Math.sin(pi2 * fr * 3 * t))
            }
            5 -> {
                val half = beat / 2
                val s8 = (t / half).toInt()
                val l8 = t - s8 * half
                val fr = hz(chord[(s8 * 2) % chord.size] + 24 + (if (s8 % 4 == 3) 12 else 0))
                val sq = if (Math.sin(pi2 * fr * t) >= 0) 1.0 else -1.0
                v += ms.leadGain * Math.exp(-l8 * 10.0) * sq
            }
            else -> {
                var lastEv = -1
                for (e in evs6) if (e <= step) lastEv = e
                val tau = if (lastEv < 0) (step + 16 - evs6[1]) * sixteenth + lt else (step - lastEv) * sixteenth + lt
                var sum = 0.0
                for (m in chord) {
                    val f = hz(m + 12)
                    sum += Math.sin(pi2 * f * t) + 0.25 * Math.sin(pi2 * f * 3 * t)
                }
                v += ms.leadGain * Math.exp(-tau * 4.0) * sum / chord.size
            }
        }
        val bassLevel = when (ms.bass) {
            1 -> if (step % 2 == 0) 1.0 else 0.6
            2 -> Math.exp(-(t % (beat / 2)) * 7.0)
            3 -> 0.0
            else -> env
        }
        v += ms.bassGain * bassLevel * Math.sin(pi2 * hz(chord[0] - 12) * t)
        if (d != 0) {
            var drum = 0.0
            for (k in 0..1) {
                if (kickSet.contains((step - k + 16) % 16)) {
                    val tau = lt + k * sixteenth
                    drum += Math.sin(pi2 * (45 * tau + 90 * (1 - Math.exp(-30 * tau)) / 30)) * Math.exp(-tau * kickDecay)
                }
            }
            for (k in 0..2) {
                if (snareSet.contains((step - k + 16) % 16)) {
                    val tau = lt + k * sixteenth
                    drum += 0.5 * (0.5 * noise * Math.exp(-tau * snareDecay) + 0.3 * Math.sin(pi2 * 190 * tau) * Math.exp(-tau * 32))
                }
            }
            val hatOn = when (d) { 2, 4, 7 -> step % 2 == 0; 5, 6 -> step % 4 == 2; else -> false }
            if (hatOn) drum += 0.18 * (noise - prevNoise) * Math.exp(-lt * 70.0)
            v += drum * ms.drumGain
        }
        if (d == 4 && ((seed ushr 10) and 0x3FFF) == 0) v += noise * 0.05
        prevNoise = noise
        sig[i] = v
    }
    if (style == 7 || style == 12) {
        val delay = (0.375 * sr).toInt()
        for (i in delay until n) sig[i] += 0.32 * sig[i - delay]
    }
    for (v in sig) if (Math.abs(v) > peak) peak = Math.abs(v)
    val gain = if (peak > 0) 0.7 / peak else 1.0
    val bb = ByteBuffer.allocate(44 + n * 4).order(ByteOrder.LITTLE_ENDIAN)
    bb.put("RIFF".toByteArray())
    bb.putInt(36 + n * 4)
    bb.put("WAVE".toByteArray())
    bb.put("fmt ".toByteArray())
    bb.putInt(16)
    bb.putShort(1.toShort())
    bb.putShort(2.toShort())
    bb.putInt(sr)
    bb.putInt(sr * 4)
    bb.putShort(4.toShort())
    bb.putShort(16.toShort())
    bb.put("data".toByteArray())
    bb.putInt(n * 4)
    val fadeN = sr * 2
    for (i in 0 until n) {
        var g = gain
        if (i < fadeN) g *= i.toDouble() / fadeN
        if (i > n - fadeN) g *= (n - i).toDouble() / fadeN
        val sh = (sig[i] * g * 32767).toInt().coerceIn(-32768, 32767).toShort()
        bb.putShort(sh)
        bb.putShort(sh)
    }
    val f = File(ctx.cacheDir, "music.wav")
    f.writeBytes(bb.array())
    return f
}

// Запасной вариант для системного голоса: время фраз считаем по слогам и привязываем к настоящим паузам в записи.
private fun scriptSegs(script: String, voiceMs: Long, wav: Wav? = null): List<Seg> {
    val parts = script.split(Regex("(?<=[.!?…])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.isEmpty()) return emptyList()
    var from = 0L
    var to = voiceMs
    val gaps = ArrayList<Pair<Long, Long>>()
    if (wav != null && wav.data.isNotEmpty()) {
        val ch = wav.channels.coerceAtLeast(1)
        val win = maxOf(1, wav.rate / 100)
        val nWin = wav.data.size / ch / win
        if (nWin > 20) {
            val rms = FloatArray(nWin)
            var peak = 0f
            for (i in 0 until nWin) {
                var sum = 0.0
                val base = i * win * ch
                for (k in 0 until win * ch) {
                    val v = wav.data[base + k].toDouble()
                    sum += v * v
                }
                val r = Math.sqrt(sum / (win * ch)).toFloat()
                rms[i] = r
                if (r > peak) peak = r
            }
            val thr = maxOf(0.003f, peak * 0.05f)
            var first = 0
            while (first < nWin && rms[first] < thr) first++
            var last = nWin - 1
            while (last > first && rms[last] < thr) last--
            if (last > first) {
                from = first * 10L
                to = (last + 1) * 10L
                var i = first
                while (i <= last) {
                    if (rms[i] < thr) {
                        var j = i
                        while (j <= last && rms[j] < thr) j++
                        if (j - i >= 12) gaps.add(Pair(i * 10L, j * 10L))
                        i = j
                    } else {
                        i++
                    }
                }
            }
        }
    }
    fun wt(s: String): Double = syll(s) + s.count { it == ',' || it == ';' || it == ':' || it == '—' } * 1.0
    val n = parts.size
    val nb = n - 1
    val span = (to - from).coerceAtLeast(1L)
    val starts = LongArray(n)
    val ends = LongArray(n)
    val est = LongArray(maxOf(nb, 0))
    if (gaps.isEmpty()) {
        // Записи нет или в ней нет пауз: делим время по слогам, после предложения закладываем паузу.
        val pauseW = 2.0
        val total = parts.sumOf { wt(it) } + pauseW * nb
        var acc = 0.0
        for (i in 0 until n) {
            val we = acc + wt(parts[i])
            starts[i] = from + (span * acc / total).toLong()
            ends[i] = from + (span * we / total).toLong()
            acc = we + pauseW
        }
    } else {
        // Делим «чистую» речь без пауз по слогам, а потом возвращаем паузы на место.
        var voiced = span.toDouble()
        for (g in gaps) voiced -= (g.second - g.first).toDouble()
        val total = parts.sumOf { wt(it) }
        var cum = 0.0
        for (i in 0 until n) {
            cum += wt(parts[i])
            if (i < nb) {
                var remaining = voiced * cum / total
                var cursor = from
                var wall = -1L
                for (g in gaps) {
                    val before = (g.first - cursor).toDouble()
                    if (remaining <= before) {
                        wall = cursor + remaining.toLong()
                        break
                    }
                    remaining -= before
                    cursor = g.second
                }
                if (wall < 0L) wall = cursor + remaining.toLong()
                est[i] = wall
                ends[i] = wall
                starts[i + 1] = wall
            }
        }
        starts[0] = from
        ends[n - 1] = to
        // Границы предложений ставим на самые заметные паузы рядом с оценкой (динамическое программирование).
        val m = gaps.size
        if (nb > 0) {
            val neg = -1e9
            val dp = Array(nb + 1) { DoubleArray(m + 1) { neg } }
            val prevS = Array(nb + 1) { IntArray(m + 1) { -1 } }
            val pick = Array(nb + 1) { IntArray(m + 1) { -1 } }
            dp[0][0] = 0.0
            for (i in 0 until nb) {
                for (s in 0..m) {
                    val cur = dp[i][s]
                    if (cur < neg / 2) continue
                    if (cur > dp[i + 1][s]) {
                        dp[i + 1][s] = cur
                        prevS[i + 1][s] = s
                        pick[i + 1][s] = -1
                    }
                    for (g in s until m) {
                        val c = (gaps[g].first + gaps[g].second) / 2
                        val len = gaps[g].second - gaps[g].first
                        val sc = cur + len / 100.0 - Math.abs(c - est[i]) / 600.0 - 2.0
                        if (sc > dp[i + 1][g + 1]) {
                            dp[i + 1][g + 1] = sc
                            prevS[i + 1][g + 1] = s
                            pick[i + 1][g + 1] = g
                        }
                    }
                }
            }
            var bestS = 0
            for (s in 1..m) if (dp[nb][s] > dp[nb][bestS]) bestS = s
            var s = bestS
            for (i in nb downTo 1) {
                val g = pick[i][s]
                if (g >= 0) {
                    ends[i - 1] = gaps[g].first
                    starts[i] = gaps[g].second
                }
                s = prevS[i][s]
            }
        }
    }
    val out = ArrayList<Seg>()
    var prevEnd = from
    for (i in 0 until n) {
        val st = maxOf(starts[i], prevEnd)
        val en = maxOf(ends[i], st + 300L)
        out.add(Seg(st, en, parts[i]))
        prevEnd = en
    }
    return out
}

// Картинки, голос и музыка собираются в один ролик: кадры рисуем сами, звук микшируем и кодируем в AAC.
suspend fun mangaBuild(ctx: Context, p: Project, st: MangaState) {
    val voice = File(st.voicePath)
    if (st.images.isEmpty()) throw Exception("не выбраны картинки")
    if (st.voiceMs <= 0L || !voice.exists()) throw Exception("сначала озвучь текст")
    val started = System.currentTimeMillis()
    val total = st.voiceMs + 700L
    fun say(msg: String, prog: Float) {
        p.aiStatus = msg
        st.status = msg
        p.trProgress = prog
    }
    val outW = if (st.fast) 720 else 1080
    val outH = if (st.fast) 1280 else 1920
    say("Готовлю картинки…", 0f)
    val maxSlides = minOf(40, maxOf(1, (total / 1500L).toInt()))
    val slides = withContext(Dispatchers.Default) { st.images.toList().take(maxSlides).mapNotNull { loadSlide(ctx, it, outW, outH) } }
    if (slides.isEmpty()) throw Exception("не удалось открыть картинки")
    var style = st.mood
    if (st.musicMode == 1 && style == MOOD_AI) {
        say("ИИ подбирает музыку…", 0.05f)
        style = if (st.musicHint >= 0) {
            st.musicHint
        } else {
            try {
                withContext(Dispatchers.IO) { pickMusicStyle(p.groqKey, st.title, st.info + "\n" + st.script) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                3
            }
        }
    }
    say("Собираю звук…", 0.08f)
    val aac = withContext(Dispatchers.Default) {
        val wav = readWav(voice) ?: throw Exception("не удалось прочитать озвучку")
        val music: FloatArray? = when (st.musicMode) {
            1 -> readWav(genMusic(ctx, style, (total / 1000 + 2).toInt()))?.data
            2 -> st.musicUri?.let { decodeStereo44(ctx, it, total + 1000L) }
            else -> null
        }
        encodeAac(mixAudio(wav, music, total))
    }
    val segs = if (st.voiceSegs.isNotEmpty()) st.voiceSegs else scriptSegs(st.script, st.voiceMs, readWav(voice))
    val out = File(ctx.cacheDir, "manga.mp4")
    say("Рисую видео: 0%", 0.1f)
    val drift = withContext(Dispatchers.Default) {
        renderManga(p, st, slides, segs, total, aac, out) { f -> say("Рисую видео: ${(f * 100).toInt()}%", 0.1f + 0.85f * f) }
    }
    say("Сохраняю…", 0.97f)
    saveToGallery(ctx, out, "manga_${System.currentTimeMillis() / 1000}.mp4")
    out.delete()
    val note = if (Math.abs(drift) > 1) " Кодер телефона сбросил кадры ($drift), время выровнено по звуку." else ""
    val styleName = if (st.musicMode == 1) ", музыка: ${MOOD_NAMES.getOrElse(style) { "" }.lowercase()}" else ""
    say("Ролик готов за ${(System.currentTimeMillis() - started) / 1000} с$styleName.$note Он в галерее, папка Movies/Klipper.", 1f)
    p.status = st.status
}

private fun loadImg(ctx: Context, uri: Uri, maxSide: Int): ImageBitmap? {
    return try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1
        while (o.outWidth / s > maxSide * 2 || o.outHeight / s > maxSide * 2) s *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = s }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) }?.asImageBitmap()
    } catch (e: Exception) {
        null
    }
}

@Composable
fun ImgThumb(uri: Uri) {
    val ctx = LocalContext.current
    var bmp by remember(uri) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(uri) { bmp = withContext(Dispatchers.IO) { loadImg(ctx, uri, 160) } }
    Box(Modifier.size(54.dp, 80.dp).clip(RoundedCornerShape(8.dp)).background(S2)) {
        val b = bmp
        if (b != null) Image(b, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
fun StepCard(n: Int, title: String, content: @Composable ColumnScope.() -> Unit) {
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(24.dp).background(Ac, CircleShape), contentAlignment = Alignment.Center) {
                Text("$n", color = OnAc, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
            }
            Spacer(Modifier.width(10.dp))
            Text(title, color = Tx, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
fun MangaScreen(p: Project) {
    val ctx = LocalContext.current
    val st = AppState.manga
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        for (u in uris) {
            try {
                ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
            }
        }
        if (uris.isNotEmpty()) {
            st.images.clear()
            st.images.addAll(uris)
        }
    }
    val pickMusic = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
            }
            st.musicUri = uri
            st.musicName = fileDisplayName(ctx, uri, "файл")
            st.musicMode = 2
        }
    }
    val busy = st.working || p.aiBusy || AppState.topic.building
    val hasKey = p.groqKey.isNotBlank()
    val voiceReady = remember(st.voiceId, st.working) { st.voiceId == "phone" || st.voiceId == "gemini" || Piper.ready(ctx, st.voiceId) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Title("Манга-видео", "Ролик из скриншотов: текст, озвучка и музыка.")
        StepCard(1, "О чём ролик") {
            Text("Название манги или манхвы. ИИ найдёт справку в базе AniList и напишет текст без спойлеров. Нужны интернет и ключ Groq.", color = Mu, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = st.title, onValueChange = { st.title = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text("Если в базе не найдётся, вставь описание вручную:", color = Mu, fontSize = 13.sp)
            OutlinedTextField(value = st.manual, onValueChange = { st.manual = it }, minLines = 2, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            if (hasKey) {
                Primary(if (st.working) "Идёт работа…" else "Найти и написать текст") {
                    if (!busy && st.title.isNotBlank()) {
                        st.working = true
                        st.status = "Ищу мангу в базе…"
                        AppState.io.launch {
                            try {
                                val info = anilistInfo(st.title)
                                val src = info ?: st.manual
                                st.status = if (info == null && st.manual.isBlank()) "В базе не нашёл, ИИ пишет по памяти: проверь текст." else "ИИ пишет текст…"
                                val plan = mangaScript(p.groqKey, st.title, src)
                                st.script = plan.text
                                st.hook = plan.hook
                                st.caption = plan.caption
                                st.tags = plan.tags
                                st.musicHint = plan.music
                                st.info = src
                                st.voiceMs = 0L
                                st.status = "Текст готов. Поправь его и нажми «Озвучить»."
                            } catch (e: Exception) {
                                st.status = if (e is kotlinx.coroutines.CancellationException) "Остановлено." else "Ошибка: " + friendlyError(e)
                            } finally {
                                st.working = false
                            }
                        }
                    }
                }
            } else {
                Text("Добавь ключ Groq в настройках (значок сверху) или напиши текст сам ниже.", color = Mu, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        StepCard(2, "Текст озвучки") {
            OutlinedTextField(
                value = st.script,
                onValueChange = {
                    st.script = it
                    st.voiceMs = 0L
                },
                minLines = 5,
                modifier = Modifier.fillMaxWidth()
            )
            Text("Слов: ${st.script.split(Regex("\\s+")).count { it.isNotBlank() }}", color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(10.dp))
            Text("Заголовок на видео", color = Tx, fontSize = 14.sp)
            OutlinedTextField(value = st.hook, onValueChange = { st.hook = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (st.caption.isNotBlank() || st.tags.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text("Описание для TikTok", color = Tx, fontSize = 14.sp)
                RawText((st.caption + "\n" + st.tags).trim(), color = Mu, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Secondary("Копировать описание") {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("tiktok", (st.caption + "\n" + st.tags).trim()))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        StepCard(3, "Картинки") {
            Text("Скриншоты идут по порядку выбора.", color = Mu, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            if (st.images.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (u in st.images.take(30)) ImgThumb(u)
                }
                Spacer(Modifier.height(6.dp))
                Text("Выбрано: ${st.images.size}", color = Ac2, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
            }
            Secondary(if (st.images.isEmpty()) "Выбрать скриншоты" else "Выбрать заново") { pickImages.launch(arrayOf("image/*")) }
        }
        Spacer(Modifier.height(12.dp))
        StepCard(4, "Голос") {
            Text("Нейросетевые голоса работают без интернета. Каждый скачивается один раз.", color = Mu, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            ChipRow {
                for ((id, name) in Piper.voices) Chip(name, st.voiceId == id) { if (!busy) st.voiceId = id }
                Chip("Системный", st.voiceId == "phone") { if (!busy) st.voiceId = "phone" }
                Chip("Живой (Gemini)", st.voiceId == "gemini") { if (!busy) st.voiceId = "gemini" }
            }
            if (st.voiceId == "gemini") {
                Spacer(Modifier.height(8.dp))
                ChipRow {
                    for ((gi, gv) in GEMINI_VOICES.withIndex()) Chip(gv.label, st.geminiVoice == gi) { if (!busy) st.geminiVoice = gi }
                }
                Text(
                    if (p.geminiKey.isBlank()) "Нужен бесплатный ключ Gemini: Настройки, поле «Ключ Gemini». Нужен интернет, в некоторых странах VPN."
                    else "Голоса Gemini звучат как живые. Нужен интернет.",
                    color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)
                )
            }
            if (!voiceReady) {
                Spacer(Modifier.height(6.dp))
                Text("Голос ещё не скачан: около 67 МБ, лучше по Wi-Fi.", color = Mu, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
            Segmented(listOf("Медленнее", "Обычно", "Быстрее"), st.voiceRate) { st.voiceRate = it }
            Spacer(Modifier.height(8.dp))
            Segmented(listOf("Ровный", "Бодрый", "Драматичный"), st.voicePreset) { st.voicePreset = it }
            Spacer(Modifier.height(10.dp))
            Primary(if (st.working) "Идёт работа…" else if (voiceReady) "Озвучить текст" else "Скачать голос и озвучить") {
                if (!busy && st.script.isNotBlank()) {
                    st.working = true
                    st.status = "Озвучиваю…"
                    st.player?.let {
                        try {
                            it.release()
                        } catch (e: Exception) {
                        }
                    }
                    st.player = null
                    st.playing = false
                    AppState.io.launch {
                        try {
                            val rate = listOf(0.9f, 1.0f, 1.12f)[st.voiceRate]
                            if (st.voiceId == "phone") {
                                val f = synthVoice(ctx, st.script, rate)
                                if (f == null || !f.exists() || f.length() < 1000L) {
                                    st.status = "Не получилось озвучить. Нужен русский голос: Настройки → Язык → Синтез речи."
                                } else {
                                    st.voicePath = f.absolutePath
                                    st.voiceSegs = emptyList()
                                    st.voiceMs = readDuration(ctx, Uri.fromFile(f))
                                    st.status = "Озвучка готова: ${fmt(st.voiceMs)}"
                                }
                            } else if (st.voiceId == "gemini") {
                                if (p.geminiKey.isBlank()) {
                                    st.status = "Вставь ключ Gemini в Настройках: он бесплатный."
                                } else {
                                    st.status = "Озвучиваю через Gemini…"
                                    val r = geminiSpeak(ctx, p.geminiKey, GEMINI_VOICES[st.geminiVoice.coerceIn(0, GEMINI_VOICES.size - 1)].id, st.voicePreset, st.voiceRate, st.script)
                                    st.voicePath = r.file.absolutePath
                                    st.voiceSegs = emptyList()
                                    st.voiceMs = r.ms
                                    st.status = "Озвучка готова: ${fmt(st.voiceMs)}"
                                }
                            } else {
                                if (!Piper.ready(ctx, st.voiceId)) {
                                    st.status = "Скачиваю голос…"
                                    Piper.download(ctx, st.voiceId) { pct -> st.status = "Скачиваю голос: $pct%" }
                                }
                                st.status = "Озвучиваю…"
                                val r = piperSpeak(ctx, st.voiceId, st.script, rate, st.voicePreset) { pct -> st.status = "Озвучиваю: $pct%" }
                                st.voicePath = r.file.absolutePath
                                st.voiceSegs = r.segs
                                st.voiceMs = r.ms
                                st.status = "Озвучка готова: ${fmt(st.voiceMs)}"
                            }
                        } catch (e: Exception) {
                            AppLog.err("озвучка", e)
                            st.status = if (e is kotlinx.coroutines.CancellationException) "Остановлено." else "Ошибка озвучки: " + friendlyError(e)
                        } finally {
                            st.working = false
                        }
                    }
                }
            }
            if (st.voiceMs > 0L) {
                Spacer(Modifier.height(8.dp))
                Chip(if (st.playing) "Стоп" else "Прослушать", st.playing) {
                    val old = st.player
                    st.player = null
                    if (old != null) {
                        try {
                            old.release()
                        } catch (e: Exception) {
                        }
                    }
                    if (st.playing) {
                        st.playing = false
                    } else {
                        val mp = android.media.MediaPlayer.create(ctx, Uri.fromFile(File(st.voicePath)))
                        if (mp != null) {
                            st.player = mp
                            st.playing = true
                            mp.setOnCompletionListener {
                                it.release()
                                if (st.player === it) st.player = null
                                st.playing = false
                            }
                            mp.start()
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        StepCard(5, "Музыка") {
            Text("Приложение само пишет простую фоновую музыку. Для лучшего звука сделай трек в Suno и выбери файл.", color = Mu, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Segmented(listOf("Без музыки", "Генерация", "Файл"), listOf(0, 1, 2).indexOf(st.musicMode)) { st.musicMode = it }
            if (st.musicMode == 1) {
                Spacer(Modifier.height(8.dp))
                ChipRow {
                    MOOD_NAMES.forEachIndexed { i, name -> Chip(name, st.mood == i) { st.mood = i } }
                    if (hasKey) Chip("ИИ подберёт", st.mood == MOOD_AI) { st.mood = MOOD_AI }
                }
                Spacer(Modifier.height(6.dp))
                Text("Опенинг: энергичная, как заставка аниме. «ИИ подберёт»: выбор по тексту ролика.", color = Mu, fontSize = 12.sp)
            }
            if (st.musicMode == 2) {
                Spacer(Modifier.height(8.dp))
                if (st.musicName.isNotEmpty()) Text("Файл: ${st.musicName}", color = Ac2, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Secondary("Выбрать музыку") { pickMusic.launch(arrayOf("audio/*")) }
            }
        }
        Spacer(Modifier.height(12.dp))
        StepCard(6, "Сборка") {
            Text("Субтитры берутся из текста озвучки, стиль выбирается на экране «Стиль».", color = Mu, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Text("Кадр", color = Tx, fontSize = 15.sp)
            Spacer(Modifier.height(6.dp))
            Segmented(listOf("Страница целиком", "Заполнить"), if (st.fill) 1 else 0) { st.fill = it == 1 }
            Spacer(Modifier.height(10.dp))
            Text("Качество", color = Tx, fontSize = 15.sp)
            Spacer(Modifier.height(6.dp))
            Segmented(listOf("720p, быстро", "1080p"), if (st.fast) 0 else 1) { st.fast = it == 0 }
            Spacer(Modifier.height(10.dp))
            Text("Субтитры относительно голоса: " + (if (p.subLagMs > 0) "+" else "") + p.subLagMs + " мс", color = Tx, fontSize = 15.sp)
            Spacer(Modifier.height(6.dp))
            ChipRow {
                Chip("−20 мс", false) { p.subLagMs = (p.subLagMs - 20).coerceAtLeast(-150) }
                Chip("+20 мс", false) { p.subLagMs = (p.subLagMs + 20).coerceAtMost(500) }
                Chip("Сброс", false) { p.subLagMs = 90 }
            }
            Text("Субтитры спешат: нажми «+20 мс». Опаздывают: «−20 мс». Значение запоминается.", color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(12.dp))
            Primary(if (busy) "Идёт работа…" else "Собрать видео") {
                if (!busy && st.images.isNotEmpty() && st.voiceMs > 0L) {
                    p.aiBusy = true
                    p.aiStatus = "Начинаю…"
                    startWork(ctx, "manga")
                }
            }
            if (p.aiBusy) {
                Spacer(Modifier.height(8.dp))
                Chip("Отменить", false) { p.trJob?.cancel() }
            }
            if (st.images.isEmpty() || st.voiceMs <= 0L) {
                Spacer(Modifier.height(6.dp))
                Text("Нужны картинки и озвучка.", color = Mu, fontSize = 13.sp)
            }
        }
        if (st.status.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(st.status, color = if (st.status.startsWith("Ошибка") || st.status.startsWith("Не получилось")) Err else Ac2, fontSize = 14.sp)
        }
        Spacer(Modifier.height(20.dp))
    }
}
