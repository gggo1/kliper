package app.kliper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import android.media.FaceDetector
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// Раскладка клипа: вебка стримера отдельно сверху, игра снизу; или кадр, который следует за говорящим лицом.
// Лица ищет встроенный в Android FaceDetector, без загрузки моделей.

// Какую часть высоты клипа занимает вебка.
const val CAM_SHARE = 0.36f

class ClipPlan(
    // Область вебки в исходном кадре: x0, y0, x1, y1 (все от 0 до 1, y считается снизу вверх). null: режим «фокус на лице».
    val cam: FloatArray?,
    // Для режима «фокус на лице»: время от начала клипа в микросекундах и центр лица по горизонтали (0..1).
    val keys: List<Pair<Long, Float>>?,
    // Размытый фон вместо чёрных полос: видео вписывается целиком, а за ним увеличенная размытая копия.
    val blur: Boolean = false,
    // Залипалка: доля высоты клипа внизу под анимацию (0 нет) и номер анимации 1..4.
    val bottom: Float = 0f,
    val anim: Int = 0
)

class LayoutEffect(val outW: Int, val outH: Int, val plan: ClipPlan) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = LayoutProgram(this, useHdr)
}

private const val VERT = "#version 100\n" +
    "attribute vec4 aFramePosition;\n" +
    "varying vec2 vOut;\n" +
    "void main() {\n" +
    "  gl_Position = aFramePosition;\n" +
    "  vOut = aFramePosition.xy * 0.5 + 0.5;\n" +
    "}\n"

private const val FRAG = """#version 100
precision highp float;
uniform sampler2D uTexSampler;
uniform vec4 uCam;
uniform vec4 uGame;
uniform float uSplit;
uniform float uLine;
uniform float uBlur;
uniform vec2 uFit;
uniform vec2 uCover;
uniform float uBottom;
uniform float uAnim;
uniform float uTime;
uniform float uAspect;
varying vec2 vOut;

vec3 pal(float t) { return 0.5 + 0.5 * cos(6.28318 * (t + vec3(0.0, 0.33, 0.67))); }
float hsh(float n) { return fract(sin(n * 127.1) * 43758.5453); }
float tri(float x) { return abs(fract(x) * 2.0 - 1.0); }

vec3 animTunnel(vec2 p, float t) {
  float r = length(p) + 0.001;
  float a = atan(p.y, p.x);
  float d = 0.5 / r;
  float ring = abs(sin(d * 6.0 - t * 3.0));
  float spiral = sin(a * 4.0 + d * 3.0 - t * 2.0);
  vec3 col = pal(d * 0.12 + t * 0.1) * (smoothstep(0.15, 0.9, ring) * (0.6 + 0.4 * spiral));
  col += 0.15 * pal(d * 0.12 + 0.5);
  return col * smoothstep(0.02, 0.35, r);
}

vec3 animBalls(vec2 p, float t, float asp) {
  vec3 col = vec3(0.02, 0.02, 0.06) + 0.04 * pal(p.x * 0.3 + t * 0.05);
  for (int i = 0; i < 6; i++) {
    float fi = float(i);
    float sp = 0.35 + 0.17 * fi;
    for (int k = 0; k < 5; k++) {
      float fk = float(k);
      float tt = t - fk * 0.045;
      vec2 c = vec2((tri(tt * sp * 0.9 + fi * 0.37) * 2.0 - 1.0) * (asp - 0.15), (tri(tt * sp * 1.3 + fi * 0.71) * 2.0 - 1.0) * 0.8);
      float rad = 0.14 - fk * 0.02;
      float m = 1.0 - smoothstep(rad * 0.6, rad, length(p - c));
      float w = (k == 0) ? 1.0 : 0.5;
      col += 1.3 * pal(fi * 0.17 + t * 0.1) * m * (1.0 - fk * 0.18) * w;
    }
  }
  return col;
}

vec3 animBlocks(vec2 uv, float t, float asp) {
  float cols = 9.0;
  float cx = floor(uv.x * cols);
  float fx = fract(uv.x * cols);
  vec3 col = vec3(0.03, 0.02, 0.07);
  float hq = asp / cols;
  float speed = 0.25 + 0.5 * hsh(cx);
  for (int k = 0; k < 3; k++) {
    float fk = float(k);
    float off = hsh(cx * 7.0 + fk * 3.1);
    float y = 1.15 - fract(t * speed + off + fk / 3.0) * 1.4;
    float inx = 1.0 - smoothstep(0.40, 0.46, abs(fx - 0.5));
    float iny = 1.0 - smoothstep(hq * 0.38, hq * 0.46, abs(uv.y - y));
    float m = inx * iny;
    vec3 c = pal(hsh(cx * 13.0 + fk * 5.0));
    float top = smoothstep(0.0, 1.0, (uv.y - y) / hq + 0.5) * 0.35;
    col = mix(col, c * (0.75 + top), m);
  }
  return col;
}

vec3 animKaleido(vec2 p, float t) {
  float r = length(p);
  float a = atan(p.y, p.x);
  float seg = 6.28318 / 8.0;
  a = abs(mod(a + t * 0.2, seg) - seg * 0.5);
  vec2 q = vec2(cos(a), sin(a)) * r;
  float v = sin(q.x * 8.0 + t * 2.0) + sin(q.y * 9.0 - t * 1.7) + sin((q.x + q.y) * 6.0 + t) + sin(length(q) * 10.0 - t * 3.0);
  return pal(v * 0.12 + t * 0.05) * (0.5 + 0.5 * sin(v * 1.5));
}

vec3 animColor(vec2 uv, float t, float style, float asp) {
  vec2 p = vec2((uv.x - 0.5) * 2.0 * asp, (uv.y - 0.5) * 2.0);
  if (style < 1.5) return animTunnel(p, t);
  if (style < 2.5) return animBalls(p, t, asp);
  if (style < 3.5) return animBlocks(uv, t, asp);
  return animKaleido(p, t);
}

void main() {
  vec2 o = vOut;
  if (uBottom > 0.0) {
    if (vOut.y < uBottom) {
      vec3 ac = animColor(vec2(vOut.x, vOut.y / uBottom), uTime, uAnim, uAspect);
      gl_FragColor = vec4(clamp(ac, 0.0, 1.0), 1.0);
      return;
    }
    o = vec2(vOut.x, (vOut.y - uBottom) / (1.0 - uBottom));
  }
  vec4 c;
  if (uBlur > 0.5) {
    if (abs(o.x - 0.5) <= uFit.x * 0.5 && abs(o.y - 0.5) <= uFit.y * 0.5) {
      c = texture2D(uTexSampler, (o - 0.5) / uFit + 0.5);
    } else {
      vec2 uv = (o - 0.5) * uCover + 0.5;
      vec4 s = vec4(0.0);
      for (int i = -2; i <= 2; i++) {
        for (int j = -2; j <= 2; j++) {
          s += texture2D(uTexSampler, clamp(uv + vec2(float(i), float(j)) * 0.012 * uCover, 0.0, 1.0));
        }
      }
      c = vec4((s / 25.0).rgb * 0.6, 1.0);
    }
  } else {
    vec2 uv;
    if (o.y >= uSplit) {
      float t = (o.y - uSplit) / max(1.0 - uSplit, 0.0001);
      uv = vec2(mix(uCam.x, uCam.z, o.x), mix(uCam.y, uCam.w, t));
    } else {
      float t = o.y / max(uSplit, 0.0001);
      uv = vec2(mix(uGame.x, uGame.z, o.x), mix(uGame.y, uGame.w, t));
    }
    c = texture2D(uTexSampler, uv);
    if (uLine > 0.0 && abs(o.y - uSplit) < uLine) c = vec4(0.0, 0.0, 0.0, 1.0);
  }
  gl_FragColor = c;
}
"""

private fun faceCx(keys: List<Pair<Long, Float>>, t: Long): Float {
    if (t <= keys.first().first) return keys.first().second
    if (t >= keys.last().first) return keys.last().second
    var lo = 0
    var hi = keys.size - 1
    while (hi - lo > 1) {
        val mid = (lo + hi) / 2
        if (keys[mid].first <= t) lo = mid else hi = mid
    }
    val a = keys[lo]
    val b = keys[hi]
    val f = (t - a.first).toFloat() / (b.first - a.first).coerceAtLeast(1L)
    return a.second + (b.second - a.second) * f
}

private class LayoutProgram(val fx: LayoutEffect, useHdr: Boolean) : BaseGlShaderProgram(useHdr, 1) {
    private val prog: GlProgram = try {
        GlProgram(VERT, FRAG)
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException(e)
    }
    private var inW = 1
    private var inH = 1

    init {
        prog.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        prog.setFloatsUniform("uCam", fx.plan.cam ?: floatArrayOf(0f, 0f, 1f, 1f))
        prog.setFloatsUniform("uGame", floatArrayOf(0f, 0f, 1f, 1f))
        prog.setFloatUniform("uSplit", 1f)
        prog.setFloatUniform("uLine", 0f)
        prog.setFloatUniform("uBlur", if (fx.plan.blur) 1f else 0f)
        prog.setFloatsUniform("uFit", floatArrayOf(1f, 1f))
        prog.setFloatsUniform("uCover", floatArrayOf(1f, 1f))
        prog.setFloatUniform("uBottom", fx.plan.bottom)
        prog.setFloatUniform("uAnim", fx.plan.anim.toFloat())
        prog.setFloatUniform("uTime", 0f)
        prog.setFloatUniform("uAspect", if (fx.plan.bottom > 0f) fx.outW.toFloat() / (fx.outH * fx.plan.bottom) else 1f)
    }

    // Высота той части клипа, где показывается само видео (без залипалки).
    private val effH: Float = fx.outH * (1f - fx.plan.bottom)

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        inW = inputWidth
        inH = inputHeight
        if (fx.plan.blur) {
            // Видео вписано целиком, фон берётся из увеличенной копии по центру.
            val outAsp = fx.outW.toFloat() / effH
            val srcAsp = inputWidth.toFloat() / inputHeight
            if (srcAsp > outAsp) {
                prog.setFloatsUniform("uFit", floatArrayOf(1f, outAsp / srcAsp))
                prog.setFloatsUniform("uCover", floatArrayOf(outAsp / srcAsp, 1f))
            } else {
                prog.setFloatsUniform("uFit", floatArrayOf(srcAsp / outAsp, 1f))
                prog.setFloatsUniform("uCover", floatArrayOf(1f, srcAsp / outAsp))
            }
        }
        if (fx.plan.cam != null) {
            // Игра снизу: по центру кадра, с пропорциями нижнего блока.
            val split = 1f - CAM_SHARE
            val tgt = fx.outW.toFloat() / (effH * split)
            val src = inputWidth.toFloat() / inputHeight
            var cw = 1f
            var ch = 1f
            if (src > tgt) cw = tgt / src else ch = src / tgt
            val x0 = (1f - cw) / 2f
            val y0 = (1f - ch) / 2f
            prog.setFloatUniform("uSplit", split)
            prog.setFloatUniform("uLine", 0.0015f)
            prog.setFloatsUniform("uGame", floatArrayOf(x0, y0, x0 + cw, y0 + ch))
        }
        return Size(fx.outW, fx.outH)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            if (fx.plan.cam == null && !fx.plan.blur) {
                // Кадр нужного формата, который следует за говорящим.
                val tgt = fx.outW.toFloat() / effH
                val src = inW.toFloat() / inH
                var cw = 1f
                var ch = 1f
                if (src > tgt) cw = tgt / src else ch = src / tgt
                val keys = fx.plan.keys
                val cx = if (keys.isNullOrEmpty()) 0.5f else faceCx(keys, presentationTimeUs)
                val x0 = (cx - cw / 2f).coerceIn(0f, 1f - cw)
                val y0 = (1f - ch) * 0.6f
                prog.setFloatsUniform("uGame", floatArrayOf(x0, y0, x0 + cw, y0 + ch))
            }
            prog.setFloatUniform("uTime", presentationTimeUs / 1000000f)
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

// ---------- поиск лиц и вебки ----------

// cx, cy: центр лица (0..1, y сверху); w: ширина лица относительно ширины кадра.
class FaceBox(val cx: Float, val cy: Float, val w: Float)

class LayoutScan(val camBox: FaceBox?, val head: Boolean, val aspect: Float)

private class Sampler(ctx: Context, uri: Uri) {
    private val mmr = MediaMetadataRetriever()
    var dw = 960
    var dh = 540

    init {
        mmr.setDataSource(ctx, uri)
        val vw = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val vh = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        val w = if (rot == 90 || rot == 270) vh else vw
        val h = if (rot == 90 || rot == 270) vw else vh
        if (w > 0 && h > 0) {
            dw = 960
            dh = ((960L * h / w).toInt()) and 1.inv()
            if (dh < 64) dh = 540
        }
    }

    fun frame(ms: Long, exact: Boolean): Bitmap? = try {
        mmr.getScaledFrameAtTime(
            ms * 1000L,
            if (exact) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            dw, dh
        )
    } catch (e: Exception) {
        null
    }

    fun close() {
        try {
            mmr.release()
        } catch (e: Exception) {
        }
    }
}

private fun detectFaces(bmp: Bitmap): List<FaceBox> {
    val w = bmp.width and 1.inv()
    val h = bmp.height
    if (w < 64 || h < 64) return emptyList()
    val src = if (w == bmp.width) bmp else Bitmap.createBitmap(bmp, 0, 0, w, h)
    val b565 = src.copy(Bitmap.Config.RGB_565, false) ?: return emptyList()
    val out = ArrayList<FaceBox>()
    try {
        val max = 4
        val det = FaceDetector(w, h, max)
        val arr = arrayOfNulls<FaceDetector.Face>(max)
        val n = det.findFaces(b565, arr)
        val mid = PointF()
        for (i in 0 until n) {
            val f = arr[i] ?: continue
            if (f.confidence() < 0.4f) continue
            f.getMidPoint(mid)
            out.add(FaceBox(mid.x / w, mid.y / h, (f.eyesDistance() * 2.4f) / w))
        }
    } catch (e: Exception) {
    }
    b565.recycle()
    return out
}

private fun median(x: List<Float>): Float {
    val s = x.sorted()
    return s[s.size / 2]
}

// Ищет по всей записи: есть ли небольшая вебка в углу, или в кадре крупное лицо говорящего.
fun scanLayout(ctx: Context, uri: Uri, durMs: Long): LayoutScan {
    val sm = Sampler(ctx, uri)
    try {
        val n = 12
        val per = ArrayList<List<FaceBox>>()
        for (i in 0 until n) {
            val t = (durMs * (0.08 + 0.84 * i / (n - 1))).toLong()
            val bmp = sm.frame(t, false) ?: continue
            per.add(detectFaces(bmp))
            bmp.recycle()
        }
        val aspect = sm.dw.toFloat() / sm.dh
        if (per.size < 4) return LayoutScan(null, false, aspect)
        // Вебка: небольшое лицо в углу, которое стоит на одном месте почти в каждом кадре.
        var best: FaceBox? = null
        var bestMembers = ArrayList<FaceBox>()
        for (fs in per) {
            for (f in fs) {
                val corner = (f.cx <= 0.3f || f.cx >= 0.7f) && (f.cy <= 0.4f || f.cy >= 0.6f)
                if (f.w > 0.2f || !corner) continue
                val members = ArrayList<FaceBox>()
                for (g in per) {
                    val m = g.firstOrNull { Math.abs(it.cx - f.cx) < 0.05f && Math.abs(it.cy - f.cy) < 0.07f && it.w >= f.w * 0.6f && it.w <= f.w * 1.6f }
                    if (m != null) members.add(m)
                }
                if (members.size > bestMembers.size) {
                    bestMembers = members
                    best = f
                }
            }
        }
        if (best != null && bestMembers.size >= per.size * 0.6) {
            val box = FaceBox(median(bestMembers.map { it.cx }), median(bestMembers.map { it.cy }), median(bestMembers.map { it.w }))
            return LayoutScan(box, false, aspect)
        }
        val big = per.count { fs -> fs.any { it.w >= 0.1f } }
        return LayoutScan(null, big >= per.size * 0.5, aspect)
    } finally {
        sm.close()
    }
}

// Область вебки для верхнего блока клипа.
fun camRect(scan: LayoutScan, outW: Int, outH: Int): FloatArray? {
    val b = scan.camBox ?: return null
    val blockAspect = outW.toFloat() / (outH * CAM_SHARE)
    var cw = (b.w * 2.5f).coerceIn(0.14f, 0.5f)
    var ch = cw * scan.aspect / blockAspect
    if (ch > 1f) {
        cw /= ch
        ch = 1f
    }
    val x0 = (b.cx - cw / 2f).coerceIn(0f, 1f - cw)
    val v0 = ((1f - b.cy) - ch / 2f).coerceIn(0f, 1f - ch)
    return floatArrayOf(x0, v0, x0 + cw, v0 + ch)
}

// Следит за говорящим лицом в клипе. Если лиц несколько, выбирает то, у которого двигается рот.
suspend fun speakerTrack(ctx: Context, uri: Uri, fromMs: Long, toMs: Long): List<Pair<Long, Float>>? {
    val sm = Sampler(ctx, uri)
    try {
        val step = 600L
        val times = ArrayList<Long>()
        var t = fromMs
        while (t < toMs) {
            times.add(t)
            t += step
        }
        val raw = arrayOfNulls<Float>(times.size)
        var last = -1f
        for ((i, tm) in times.withIndex()) {
            currentCoroutineContext().ensureActive()
            val b1 = sm.frame(tm, false) ?: continue
            val faces = detectFaces(b1)
            var chosen: Float? = null
            if (faces.size == 1) {
                chosen = faces[0].cx
            } else if (faces.size > 1) {
                val b2 = sm.frame(tm + 150L, true)
                val b1x = if (b2 != null) sm.frame(tm, true) else null
                if (b1x != null && b2 != null && b1x.width == b2.width && b1x.height == b2.height) {
                    var bestScore = 0f
                    var secondScore = 0f
                    var bestCx = faces.maxByOrNull { it.w }!!.cx
                    for (f in faces) {
                        val s = mouthMotion(b1x, b2, f)
                        if (s > bestScore) {
                            secondScore = bestScore
                            bestScore = s
                            bestCx = f.cx
                        } else if (s > secondScore) {
                            secondScore = s
                        }
                    }
                    chosen = if (bestScore >= 2f && bestScore >= secondScore * 1.3f) bestCx else if (last >= 0f) last else bestCx
                } else {
                    chosen = if (last >= 0f) last else faces.maxByOrNull { it.w }!!.cx
                }
                b1x?.recycle()
                b2?.recycle()
            }
            b1.recycle()
            if (chosen != null) {
                raw[i] = chosen
                last = chosen
            }
        }
        val known = raw.count { it != null }
        if (known < times.size * 0.4f || known == 0) return null
        // Дыры заполняем ближайшим известным значением.
        val filled = FloatArray(raw.size)
        var prev = raw.firstOrNull { it != null } ?: 0.5f
        for (i in raw.indices) {
            val v = raw[i]
            if (v != null) prev = v
            filled[i] = prev
        }
        // Медиана по пяти точкам убирает случайные скачки.
        val smooth = FloatArray(filled.size)
        for (i in filled.indices) {
            val lo = maxOf(0, i - 2)
            val hi = minOf(filled.size - 1, i + 2)
            smooth[i] = median(filled.slice(lo..hi))
        }
        val calm = steady(times, smooth)
        return times.indices.map { Pair((times[it] - fromMs) * 1000L, calm[it]) }
    } finally {
        sm.close()
    }
}

// Кадр не дёргается из-за шума детектора лиц: мелкие смещения игнорируются, большие отрабатываются плавно, с ограничением скорости.
private fun steady(times: List<Long>, xs: FloatArray): FloatArray {
    val out = FloatArray(xs.size)
    if (xs.isEmpty()) return out
    var pos = xs[0]
    var moving = false
    out[0] = pos
    for (i in 1 until xs.size) {
        val dt = (times[i] - times[i - 1]).coerceAtLeast(1L) / 1000f
        val d = xs[i] - pos
        if (!moving && Math.abs(d) > 0.07f) moving = true
        if (moving) {
            val maxStep = 0.4f * dt
            pos += d.coerceIn(-maxStep, maxStep)
            if (Math.abs(xs[i] - pos) < 0.02f) moving = false
        }
        out[i] = pos
    }
    // Лёгкое сглаживание, чтобы скорость менялась без рывков.
    val soft = FloatArray(out.size)
    for (i in out.indices) {
        val a = out[maxOf(0, i - 1)]
        val c = out[minOf(out.size - 1, i + 1)]
        soft[i] = (a + 2f * out[i] + c) / 4f
    }
    return soft
}

// Насколько меняется картинка в области рта между двумя кадрами.
private fun mouthMotion(a: Bitmap, b: Bitmap, f: FaceBox): Float {
    val fw = f.w * a.width
    val cx = f.cx * a.width
    val cy = f.cy * a.height
    val x0 = (cx - fw * 0.35f).toInt().coerceIn(0, a.width - 1)
    val x1 = (cx + fw * 0.35f).toInt().coerceIn(x0 + 1, a.width)
    val y0 = (cy + fw * 0.3f).toInt().coerceIn(0, a.height - 1)
    val y1 = (cy + fw * 0.75f).toInt().coerceIn(y0 + 1, a.height)
    val w = x1 - x0
    val h = y1 - y0
    if (w < 4 || h < 4) return 0f
    val pa = IntArray(w * h)
    val pb = IntArray(w * h)
    a.getPixels(pa, 0, w, x0, y0, w, h)
    b.getPixels(pb, 0, w, x0, y0, w, h)
    var sum = 0L
    for (i in pa.indices) {
        val la = ((pa[i] shr 16) and 255) * 3 + ((pa[i] shr 8) and 255) * 6 + (pa[i] and 255)
        val lb = ((pb[i] shr 16) and 255) * 3 + ((pb[i] shr 8) and 255) * 6 + (pb[i] and 255)
        sum += Math.abs(la - lb) / 10
    }
    return sum.toFloat() / pa.size
}

// Готовит раскладку для каждого клипа до экспорта. Кладёт результат в p.plans по началу клипа.
suspend fun prepareLayouts(ctx: Context, p: Project, ranges: List<Pair<Long, Long>>) {
    p.plans.clear()
    val uri = p.uri ?: return
    if (ranges.isEmpty() || p.safeMode) return
    withContext(Dispatchers.Default) {
        val key = uri.toString() + "|" + p.durMs
        var scan = p.scan
        if (scan == null || p.scanKey != key) {
            scan = scanLayout(ctx, uri, p.durMs)
            p.scan = scan
            p.scanKey = key
        }
        for (r in ranges) {
            currentCoroutineContext().ensureActive()
            val own = p.rangeInfo[r.first]?.custom?.layout ?: 0
            val lay = if (own > 0) own else p.layout
            if (lay == 1 || (lay == 0 && p.kind == 1)) continue
            val wantCam = lay == 2 || (lay == 0 && scan.camBox != null && p.kind != 3)
            val wantFace = lay == 3 || (lay == 0 && (scan.head || (scan.camBox != null && p.kind == 3)))
            val effH = (p.outH() * (1f - satShare(p, p.rangeInfo[r.first]?.custom))).toInt()
            val cam = if (wantCam) camRect(scan, p.outW(), effH) else null
            if (cam != null) {
                p.plans[r.first] = ClipPlan(cam, null)
            } else if (wantFace) {
                val keys = speakerTrack(ctx, uri, r.first, r.second)
                if (keys != null) p.plans[r.first] = ClipPlan(null, keys)
            }
        }
    }
}

suspend fun safePrepare(ctx: Context, p: Project, ranges: List<Pair<Long, Long>>) {
    try {
        prepareLayouts(ctx, p, ranges)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        p.plans.clear()
    }
}
