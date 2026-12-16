package app.kliper

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.opengl.GLES20
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.Presentation
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

// «Эдиты»: короткий вертикальный монтаж из фильма или аниме под музыку.
// Нарезка идёт по ритму, а вспышки, тряска, глитч и цвет рисует один шейдер, который знает, когда бьёт бит.

class EditStyle(
    val name: String,
    val short: String,
    val about: String,
    val pattern: IntArray,   // сколько ударов занимает каждый следующий кусок
    val speed: Float,        // скорость исходного видео, меньше 1 замедляет
    val shuffle: Boolean,    // куски из разных мест вперемешку или по порядку фильма
    val flash: Float,        // белая вспышка на бите
    val shake: Float,        // тряска кадра
    val rgb: Float,          // разнос цветов
    val glitch: Float,       // сдвиг полос
    val zoom: Float,         // толчок масштаба
    val sat: Float,          // насыщенность
    val con: Float,          // контраст
    val tint: FloatArray,    // множитель цвета (тёплый или холодный оттенок)
    val vig: Float,          // виньетка
    val decay: Float,        // как быстро затухает удар
    val mix: Boolean = false // каждый кусок в случайном стиле из быстрых
)

val EDIT_STYLES = listOf(
    EditStyle(
        "Бит и вспышки", "Бит", "Резкие склейки на каждый бит, белые вспышки и толчки масштаба. Подходит для фонка и EDM.",
        intArrayOf(2, 2, 2, 1, 1), 1f, true, 0.55f, 0f, 0.35f, 0f, 0.10f, 1.25f, 1.10f, floatArrayOf(1f, 1f, 1f), 0.25f, 9f
    ),
    EditStyle(
        "Глитч и тряска", "Глитч", "Тряска кадра, сдвиг цветов и полос на каждом бите, быстрые склейки. В духе AMV.",
        intArrayOf(1, 1, 2), 1f, true, 0.12f, 0.03f, 1f, 1f, 0.06f, 1.30f, 1.15f, floatArrayOf(0.98f, 0.97f, 1.05f), 0.30f, 7f
    ),
    EditStyle(
        "Кино: цвет и замедление", "Кино", "Медленные кадры по порядку фильма, тёплый приглушённый цвет, виньетка и мягкий толчок на бите.",
        intArrayOf(4, 4, 2), 0.7f, false, 0f, 0f, 0.15f, 0f, 0.03f, 0.88f, 1.20f, floatArrayOf(1.05f, 1f, 0.93f), 0.45f, 4f
    ),
    EditStyle(
        "Фонк", "Фонк", "Тёмный контрастный кадр с красным оттенком, тряска и толчки на каждый бит. Для фонка и дрифт-эдитов.",
        intArrayOf(1, 1, 1, 2), 1f, true, 0.2f, 0.02f, 0.7f, 0.25f, 0.12f, 1.15f, 1.30f, floatArrayOf(1.08f, 0.93f, 0.93f), 0.50f, 8f
    ),
    EditStyle(
        "Неон", "Неон", "Яркие пурпурные и голубые тона, разнос цветов и мягкие толчки. Для синтвейва и ретровейва.",
        intArrayOf(2, 2, 4), 1f, true, 0.1f, 0f, 0.8f, 0f, 0.05f, 1.55f, 1.10f, floatArrayOf(1.06f, 0.90f, 1.12f), 0.20f, 6f
    ),
    EditStyle(
        "Грусть", "Грусть", "Медленные кадры, холодный приглушённый цвет и виньетка, без резких эффектов. Для грустных эдитов.",
        intArrayOf(4, 4, 2, 4), 0.6f, false, 0f, 0f, 0.1f, 0f, 0.02f, 0.70f, 1.05f, floatArrayOf(0.92f, 0.98f, 1.08f), 0.50f, 3f
    ),
    EditStyle(
        "Хаос", "Хаос", "Самые быстрые склейки на каждый бит, сильные вспышки, тряска и глитч. Для злых и быстрых эдитов.",
        intArrayOf(1), 1f, true, 0.35f, 0.04f, 1f, 0.6f, 0.14f, 1.40f, 1.20f, floatArrayOf(1f, 1f, 1f), 0.30f, 12f
    ),
    EditStyle(
        "Чёрно-белый", "Ч/Б", "Чёрно-белое изображение с жёстким контрастом, белые вспышки и толчки. В духе манги.",
        intArrayOf(2, 2, 1, 1), 1f, true, 0.4f, 0.01f, 0.15f, 0f, 0.10f, 0f, 1.40f, floatArrayOf(1f, 1f, 1f), 0.40f, 9f
    ),
    EditStyle(
        "Тёплый", "Тёплый", "Тёплый ностальгический цвет, лёгкое замедление и плавные кадры по порядку фильма. Для добрых и уютных эдитов.",
        intArrayOf(4, 2, 2), 0.8f, false, 0f, 0f, 0.05f, 0f, 0.03f, 1.10f, 1.05f, floatArrayOf(1.08f, 1f, 0.86f), 0.40f, 4f
    ),
    EditStyle(
        "Микс", "Микс", "Каждый кусок в своём стиле: случайная смесь быстрых стилей. Каждый запуск получается новым.",
        intArrayOf(1, 1, 2, 2, 4), 1f, true, 0f, 0f, 0f, 0f, 0f, 1f, 1f, floatArrayOf(1f, 1f, 1f), 0f, 6f, true
    )
)

// ---------- шейдер ----------

class EditFxEffect(val look: EditStyle, val beatsUs: LongArray) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = EditFxProgram(this, useHdr)
}

private const val EFX_VERT = "#version 100\n" +
    "attribute vec4 aFramePosition;\n" +
    "varying vec2 vOut;\n" +
    "void main() {\n" +
    "  gl_Position = aFramePosition;\n" +
    "  vOut = aFramePosition.xy * 0.5 + 0.5;\n" +
    "}\n"

private const val EFX_FRAG = """#version 100
precision highp float;
uniform sampler2D uTexSampler;
uniform float uTime;
uniform float uPulse;
uniform float uFlash;
uniform float uShake;
uniform float uRgb;
uniform float uGlitch;
uniform float uZoom;
uniform float uSat;
uniform float uCon;
uniform vec3 uTint;
uniform float uVig;
varying vec2 vOut;

float hash(float n) {
  return fract(sin(n * 127.1) * 43758.5453);
}

void main() {
  vec2 uv = vOut;
  float z = 1.0 - uZoom * uPulse;
  uv = (uv - 0.5) * z + 0.5;
  float step30 = floor(uTime * 30.0);
  vec2 jitter = vec2(hash(step30) - 0.5, hash(step30 + 7.0) - 0.5);
  uv = uv + jitter * uShake * uPulse;
  float g = uGlitch * uPulse;
  float band = floor(uv.y * 24.0);
  float tick = floor(uTime * 20.0);
  float r = hash(band + tick * 13.0);
  if (g > 0.01 && r > 0.8) {
    uv.x = uv.x + (hash(band * 3.1 + tick) - 0.5) * 0.3 * g;
  }
  uv = clamp(uv, 0.0, 1.0);
  float ca = uRgb * (0.4 + uPulse) * 0.012;
  vec3 col;
  col.r = texture2D(uTexSampler, clamp(uv + vec2(ca, 0.0), 0.0, 1.0)).r;
  col.g = texture2D(uTexSampler, uv).g;
  col.b = texture2D(uTexSampler, clamp(uv - vec2(ca, 0.0), 0.0, 1.0)).b;
  float l = dot(col, vec3(0.299, 0.587, 0.114));
  col = mix(vec3(l), col, uSat);
  col = (col - 0.5) * uCon + 0.5;
  col = col * uTint;
  float d = distance(vOut, vec2(0.5));
  col = col * (1.0 - uVig * smoothstep(0.35, 0.85, d));
  col = mix(col, vec3(1.0), uFlash * uPulse);
  gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}
"""

private class EditFxProgram(val fx: EditFxEffect, useHdr: Boolean) : BaseGlShaderProgram(useHdr, 1) {
    private val prog: GlProgram = try {
        GlProgram(EFX_VERT, EFX_FRAG)
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException(e)
    }
    private var base = -1L

    init {
        prog.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        prog.setFloatUniform("uFlash", fx.look.flash)
        prog.setFloatUniform("uShake", fx.look.shake)
        prog.setFloatUniform("uRgb", fx.look.rgb)
        prog.setFloatUniform("uGlitch", fx.look.glitch)
        prog.setFloatUniform("uZoom", fx.look.zoom)
        prog.setFloatUniform("uSat", fx.look.sat)
        prog.setFloatUniform("uCon", fx.look.con)
        prog.setFloatsUniform("uTint", fx.look.tint)
        prog.setFloatUniform("uVig", fx.look.vig)
        prog.setFloatUniform("uTime", 0f)
        prog.setFloatUniform("uPulse", 0f)
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size = Size(inputWidth, inputHeight)

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            if (base < 0L) base = presentationTimeUs
            val t = presentationTimeUs - base
            prog.setFloatUniform("uTime", t / 1000000f)
            prog.setFloatUniform("uPulse", pulseAt(fx.beatsUs, t, fx.look.decay))
            prog.use()
            prog.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            prog.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    override fun release() {
        super.release()
        try {
            prog.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }
}

// ---------- состояние и сборка ----------

class EditsState {
    var style by mutableIntStateOf(0)
    var length by mutableIntStateOf(1)
    var frame by mutableIntStateOf(0)
    var musicUri by mutableStateOf<Uri?>(null)
    var musicName by mutableStateOf("")
    var seed by mutableLongStateOf(1L)
    var building by mutableStateOf(false)
    var progress by mutableFloatStateOf(0f)
    var status by mutableStateOf("")
    var done by mutableStateOf(false)
    var job: kotlinx.coroutines.Job? = null
    var loaded = false

    fun load(ctx: Context) {
        val sp = ctx.getSharedPreferences("kliper", 0)
        style = sp.getInt("edStyle", 0).coerceIn(0, EDIT_STYLES.size - 1)
        length = sp.getInt("edLen", 1).coerceIn(0, 2)
        frame = sp.getInt("edFrame", 0).coerceIn(0, 1)
        if (musicUri == null) {
            val s = sp.getString("edMusic", null)
            if (s != null) {
                val u = Uri.parse(s)
                // Музыка возвращается, только если доступ к файлу сохранился.
                if (ctx.contentResolver.persistedUriPermissions.any { it.uri == u && it.isReadPermission }) {
                    musicUri = u
                    musicName = sp.getString("edMusicName", "") ?: ""
                }
            }
        }
        loaded = true
    }

    fun save(ctx: Context) {
        ctx.getSharedPreferences("kliper", 0).edit()
            .putInt("edStyle", style)
            .putInt("edLen", length)
            .putInt("edFrame", frame)
            .putString("edMusic", musicUri?.toString())
            .putString("edMusicName", musicName)
            .apply()
    }
}

// Тот же кусок без замедления: длина в готовом эдите остаётся прежней.
private fun plainPiece(pc: EditPiece, srcDur: Long): EditPiece {
    val outMs = pc.outDurUs / 1000L
    var s = pc.srcStartMs
    if (s + outMs > srcDur - 150L) s = maxOf(0L, srcDur - 150L - outMs)
    return EditPiece(s, s + outMs, 1f, pc.outDurUs, LongArray(0))
}

private fun editItem(src: Uri, p: Project, pc: EditPiece, look: EditStyle, blur: Boolean, withFx: Boolean): EditedMediaItem {
    val effs = mutableListOf<Effect>()
    if (blur) {
        effs.add(LayoutEffect(p.outW(), p.outH(), ClipPlan(null, null, true)))
    } else {
        effs.add(Presentation.createForWidthAndHeight(p.outW(), p.outH(), Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
    }
    if (withFx) effs.add(EditFxEffect(look, pc.beatsUs))
    // Свой звук фильма не нужен: вместо него потом ляжет музыка.
    val audio = mutableListOf<AudioProcessor>()
    val mixer = ChannelMixingAudioProcessor()
    mixer.putChannelMixingMatrix(ChannelMixingMatrix(1, 1, floatArrayOf(0f)))
    mixer.putChannelMixingMatrix(ChannelMixingMatrix(2, 2, floatArrayOf(0f, 0f, 0f, 0f)))
    audio.add(mixer)
    if (Math.abs(pc.speed - 1f) > 0.01f) {
        val sp = pc.speed
        val provider = object : SpeedProvider {
            override fun getSpeed(timeUs: Long): Float = sp
            override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
        }
        val pair = Effects.createExperimentalSpeedChangingEffect(provider)
        audio.add(pair.first)
        effs.add(pair.second)
    }
    return EditedMediaItem.Builder(
        MediaItem.Builder().setUri(src)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(pc.srcStartMs).setEndPositionMs(pc.srcEndMs).build()
            ).build()
    ).setEffects(Effects(audio, effs)).build()
}

suspend fun buildEdit(ctx: Context, p: Project, st: EditsState) {
    st.building = true
    st.done = false
    st.progress = 0f
    val made = ArrayList<File>()
    try {
        val src = p.uri ?: throw Exception("не выбрано видео")
        val music = st.musicUri ?: throw Exception("не выбрана музыка")
        val srcDur = p.durMs
        if (srcDur < 30000L) throw Exception("видео короче 30 секунд, нужен фильм или серия")
        val look = EDIT_STYLES[st.style.coerceIn(0, EDIT_STYLES.size - 1)]
        val lenSec = intArrayOf(15, 20, 30)[st.length.coerceIn(0, 2)]
        st.status = "Слушаю музыку…"
        val stereo = withContext(Dispatchers.Default) { decodeStereo44(ctx, music, 180000L) }
        val frames = stereo.size / 2
        if (frames < 44100 * 6) throw Exception("музыка короче 6 секунд")
        val info = withContext(Dispatchers.Default) {
            val mono = FloatArray(frames) { (stereo[it * 2] + stereo[it * 2 + 1]) * 0.5f }
            detectBeats(mono, 44100)
        }
        currentCoroutineContext().ensureActive()
        val musicSec = frames / 44100.0
        var winSec = minOf(lenSec.toDouble(), musicSec - 0.5)
        var startFrame = 0
        var note = ""
        val beatsSec: DoubleArray
        if (info != null && info.beatFrames.size >= 8) {
            val w = bestWindowStart(info.onset, (winSec / BEAT_FRAME_SEC).toInt())
            val b0 = info.beatFrames.firstOrNull { it >= w } ?: info.beatFrames[0]
            startFrame = b0
            winSec = minOf(winSec, musicSec - b0 * BEAT_FRAME_SEC - 0.3)
            beatsSec = info.beatFrames.filter { it >= b0 }.map { (it - b0) * BEAT_FRAME_SEC }.toDoubleArray()
            st.status = "Нашёл ритм: ${info.bpm.roundToInt()} уд/мин. Режу видео…"
        } else {
            note = " Ритм в этой музыке не нашёл, резал ровно по полсекунды."
            beatsSec = DoubleArray((winSec / 0.5).toInt() + 2) { it * 0.5 }
            st.status = "Режу видео…"
        }
        if (winSec < 3.0) throw Exception("от выбранного места остаётся слишком мало музыки")
        val pieces = planPieces(beatsSec, winSec, look.pattern, look.speed, look.shuffle, srcDur, p.cuts, st.seed)
        AppLog.info("эдит", "стиль " + look.name + ", кусков " + pieces.size + ", музыка с " + (startFrame / 100) + " с, длина " + winSec.roundToInt() + " с, " + memLine(ctx))
        st.progress = 0.04f

        // Музыка нужного отрезка, в конце плавно затихает.
        val n = (winSec * 44100).toInt()
        val s0 = (startFrame * BEAT_FRAME_SEC * 44100).toInt()
        val fadeN = 44100 * 4 / 5
        val pcm = ShortArray(n * 2)
        for (i in 0 until n) {
            var g = 0.92f
            if (i > n - fadeN) g *= (n - i).toFloat() / fadeN
            val k = (s0 + i) * 2
            if (k + 1 < stereo.size) {
                pcm[i * 2] = (stereo[k] * g * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                pcm[i * 2 + 1] = (stereo[k + 1] * g * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            }
        }
        val aac = withContext(Dispatchers.Default) { encodeAac(pcm) }
        st.progress = 0.08f

        // Для «Микса» у каждого куска свой быстрый стиль, выбранный случайно (одинаково при том же запуске).
        val mixPool = EDIT_STYLES.filter { !it.mix && it.speed >= 1f }
        var safe = true
        var fxNote = ""
        val blur = st.frame == 1
        for ((i, pc) in pieces.withIndex()) {
            currentCoroutineContext().ensureActive()
            val f = File(ctx.cacheDir, "edit_piece_$i.mp4")
            made.add(f)
            st.status = "Монтирую кусок ${i + 1} из ${pieces.size}…"
            try {
                val use = if (safe) pc else plainPiece(pc, srcDur)
                val lk = if (look.mix && mixPool.isNotEmpty()) mixPool[java.util.Random(st.seed * 31L + i).nextInt(mixPool.size)] else look
                withContext(Dispatchers.Main) { runTransformer(ctx, editItem(src, p, use, lk, blur, safe), f) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!safe) throw e
                // Эффекты или замедление не получились на этом телефоне: повторяем кусок без них и дальше идём так же.
                AppLog.err("эдит", e)
                safe = false
                fxNote = " Эффекты не вышли на этом телефоне, сделал без них."
                withContext(Dispatchers.Main) { runTransformer(ctx, editItem(src, p, plainPiece(pc, srcDur), look, blur, false), f) }
            }
            st.progress = 0.08f + 0.84f * (i + 1) / pieces.size
        }

        st.status = "Склеиваю с музыкой…"
        val out = File(ctx.cacheDir, "edit_final.mp4")
        withContext(Dispatchers.IO) { muxFiles(made, out, aac, pieces.map { it.outDurUs }, true) }
        val ok = saveToGallery(ctx, out, "edit_${System.currentTimeMillis() / 1000}.mp4")
        st.progress = 1f
        st.done = ok
        st.status = if (ok) "Готово: эдит в галерее, папка Movies/Klipper, и во вкладке «Архив»." + note + fxNote else "Не удалось сохранить в галерею."
    } catch (e: Exception) {
        st.status = if (e is CancellationException) "Остановлено." else "Ошибка: " + friendlyError(e)
        throw e
    } finally {
        for (f in made) f.delete()
        File(ctx.cacheDir, "edit_final.mp4").delete()
        st.building = false
    }
}

// ---------- экран ----------

@Composable
fun EditsScreen(p: Project) {
    val ctx = LocalContext.current
    val st = AppState.edits
    val pickMusic = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
            }
            st.musicUri = uri
            st.musicName = fileDisplayName(ctx, uri, "файл")
        }
    }
    val busy = st.building
    val look = EDIT_STYLES[st.style.coerceIn(0, EDIT_STYLES.size - 1)]
    LaunchedEffect(Unit) {
        if (!st.loaded) st.load(ctx)
    }
    LaunchedEffect(st.style, st.length, st.frame, st.musicUri) {
        if (st.loaded) st.save(ctx)
    }

    // Прослушивание выбранной музыки до того, как делать эдит.
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var pos by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var playMsg by remember { mutableStateOf("") }
    DisposableEffect(Unit) {
        onDispose {
            try {
                player?.release()
            } catch (e: Exception) {
            }
            player = null
        }
    }
    LaunchedEffect(st.musicUri, busy) {
        // Новая музыка или начало работы: прежнее прослушивание сбрасываем.
        try {
            player?.release()
        } catch (e: Exception) {
        }
        player = null
        playing = false
        pos = 0
        total = 0
        playMsg = ""
    }
    LaunchedEffect(playing) {
        while (playing) {
            val pl = player
            if (pl != null && !dragging) {
                try {
                    pos = pl.currentPosition
                } catch (e: Exception) {
                }
            }
            delay(250L)
        }
    }
    fun togglePlay() {
        val u = st.musicUri ?: return
        val cur = player
        if (cur != null) {
            try {
                if (playing) {
                    cur.pause()
                    playing = false
                } else {
                    cur.start()
                    playing = true
                }
            } catch (e: Exception) {
                playMsg = "Не удалось проиграть этот файл."
            }
            return
        }
        try {
            val mp = MediaPlayer()
            mp.setDataSource(ctx, u)
            mp.setOnPreparedListener {
                total = it.duration
                it.start()
                playing = true
            }
            mp.setOnCompletionListener {
                playing = false
                pos = 0
                it.seekTo(0)
            }
            mp.setOnErrorListener { _, _, _ ->
                playing = false
                player = null
                playMsg = "Не удалось проиграть этот файл."
                true
            }
            mp.prepareAsync()
            player = mp
        } catch (e: Exception) {
            playMsg = "Не удалось проиграть этот файл."
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        Title("Эдиты", "Короткий монтаж из аниме или фильма под музыку: резка по ритму, вспышки, тряска, глитч, цвет.")
        StepCard(1, "Видео") {
            if (p.uri != null) {
                Text("Берём видео с первой вкладки: ${p.name}, ${fmt(p.durMs)}.", color = Mu, fontSize = 13.sp)
                if (p.durMs in 1L..29999L) {
                    Spacer(Modifier.height(4.dp))
                    Text("Видео короче 30 секунд: для эдита нужен фильм или серия.", color = Mu, fontSize = 13.sp)
                }
            } else {
                Text("Сначала выбери фильм или серию на вкладке «Видео». Нужно видео не короче 30 секунд.", color = Mu, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        StepCard(2, "Музыка") {
            Text("Свой трек из памяти телефона. Ритм ищется сам, лучше всего подходят треки с чётким битом.", color = Mu, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Secondary(if (st.musicUri == null) "Выбрать музыку" else "Другая музыка") {
                if (!busy) pickMusic.launch(arrayOf("audio/*"))
            }
            if (st.musicUri != null) {
                Spacer(Modifier.height(6.dp))
                Text("Музыка: ${st.musicName}", color = Mu, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                Secondary(if (playing) "Пауза" else "Слушать") { togglePlay() }
                if (total > 0) {
                    Slider(
                        value = pos.toFloat().coerceIn(0f, total.toFloat()),
                        onValueChange = {
                            dragging = true
                            pos = it.toInt()
                        },
                        onValueChangeFinished = {
                            try {
                                player?.seekTo(pos)
                            } catch (e: Exception) {
                            }
                            dragging = false
                        },
                        valueRange = 0f..maxOf(1f, total.toFloat())
                    )
                    Text("${fmt(pos.toLong())} / ${fmt(total.toLong())}", color = Mu, fontSize = 12.sp)
                }
                if (playMsg.isNotEmpty()) Text(playMsg, color = Mu, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Text("Эдит возьмёт самый сильный отрезок трека сам.", color = Mu, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        StepCard(3, "Стиль") {
            ChipRow {
                EDIT_STYLES.forEachIndexed { i, s ->
                    Chip(s.short, st.style == i) { if (!busy) st.style = i }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(look.about, color = Mu, fontSize = 13.sp)
            Spacer(Modifier.height(10.dp))
            Label("Длина")
            Segmented(listOf("15 с", "20 с", "30 с"), st.length) { if (!busy) st.length = it }
            Spacer(Modifier.height(10.dp))
            Label("Кадр")
            Segmented(listOf("Заполнить", "С размытием"), st.frame) { if (!busy) st.frame = it }
        }
        Spacer(Modifier.height(12.dp))
        StepCard(4, "Сделать") {
            Primary(if (busy) "Идёт работа…" else if (st.done) "Сделать ещё вариант" else "Сделать эдит") {
                if (!busy) {
                    if (p.uri == null || p.durMs < 30000L) {
                        st.status = "Нужен фильм или серия не короче 30 секунд: выбери видео на вкладке «Видео»."
                    } else if (st.musicUri == null) {
                        st.status = "Выбери музыку."
                    } else {
                        st.seed = st.seed + 1L
                        st.building = true
                        st.status = "Начинаю…"
                        startWork(ctx, "edits")
                    }
                }
            }
            if (busy) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { st.progress },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(9.dp)),
                    color = Ac, trackColor = S2
                )
                val eta = etaText(st.progress)
                if (eta.isNotEmpty()) Text(eta, color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(8.dp))
                Secondary("Остановить") { st.job?.cancel() }
            }
            if (st.status.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(st.status, color = Mu, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
