package app.kliper

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// Живая озвучка через Gemini TTS: свой бесплатный ключ, русский язык, естественные голоса.

class GeminiVoice(val id: String, val label: String)

val GEMINI_VOICES = listOf(
    GeminiVoice("Kore", "Kore"),
    GeminiVoice("Puck", "Puck"),
    GeminiVoice("Charon", "Charon"),
    GeminiVoice("Fenrir", "Fenrir"),
    GeminiVoice("Leda", "Leda"),
    GeminiVoice("Aoede", "Aoede")
)

private val MODELS = listOf("gemini-2.5-flash-preview-tts", "gemini-2.5-flash-tts")

private fun geminiError(code: Int): String = when (code) {
    400 -> "Gemini не принял запрос или ключ (400). Проверь ключ в Настройках."
    401 -> "Ключ Gemini не подошёл (401)."
    403 -> "Gemini не пустил запрос (403). Включи VPN с выходом не из России или проверь ключ."
    429 -> "Лимит Gemini на сегодня или на минуту (429). Подожди и попробуй снова."
    else -> "Gemini ответил ошибкой $code."
}

// Проверка ключа Gemini и связи.
fun checkGeminiKey(key: String): String {
    if (key.isBlank()) return "Сначала вставь ключ Gemini."
    return try {
        httpBytes("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1", "GET", null, mapOf("x-goog-api-key" to key.trim()))
        "Всё хорошо: ключ Gemini принят и связь есть."
    } catch (e: HttpErr) {
        geminiError(e.code)
    } catch (e: Exception) {
        "Нет связи с Gemini. Проверь интернет и VPN."
    }
}

// Озвучивает весь текст одним запросом. Время фраз потом находится по паузам в записи (scriptSegs).
fun geminiSpeak(ctx: Context, key: String, voice: String, tone: Int, pace: Int, text: String, maxWaitMs: Long = 240000L, onWait: (String) -> Unit = {}): Spoken {
    val toneTxt = listOf("clearly and naturally", "energetic and upbeat, like a TikTok storyteller", "dramatic and intriguing, with expressive pauses")[tone.coerceIn(0, 2)]
    val paceTxt = listOf("slowly", "at a natural pace", "quickly")[pace.coerceIn(0, 2)]
    val prompt = "Read the following in Russian, $toneTxt, speaking $paceTxt: $text"
    val body = JSONObject()
        .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
        .put(
            "generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put(
                    "speechConfig", JSONObject().put(
                        "voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice))
                    )
                )
        ).toString()
    var resp: ByteArray? = null
    var lastErr: Exception? = null
    val stopAt = System.currentTimeMillis() + maxWaitMs
    for (model in MODELS) {
        if (System.currentTimeMillis() >= stopAt) break
        var tries = 0
        while (resp == null && tries < 3 && System.currentTimeMillis() < stopAt) {
            try {
                resp = httpBytes(
                    "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent", "POST", body,
                    mapOf("x-goog-api-key" to key.trim(), "Content-Type" to "application/json"), 90000
                )
            } catch (e: HttpErr) {
                lastErr = Exception(geminiError(e.code))
                if (e.code == 429) {
                    tries++
                    onWait("Gemini просит подождать: лимит запросов, повтор $tries из 3")
                    Thread.sleep(20000L)
                } else {
                    break
                }
            }
        }
        if (resp != null) break
        if (lastErr != null && lastErr.message?.contains("(429)") == true) break
    }
    val data = resp ?: throw (lastErr ?: Exception("Gemini не ответил"))
    val root = JSONObject(String(data, Charsets.UTF_8))
    val parts = root.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
    var b64 = ""
    for (i in 0 until parts.length()) {
        val inl = parts.getJSONObject(i).optJSONObject("inlineData")
        if (inl != null) {
            b64 = inl.getString("data")
            break
        }
    }
    if (b64.isEmpty()) throw Exception("Gemini не вернул звук. Попробуй ещё раз.")
    val pcm = Base64.decode(b64, Base64.DEFAULT)
    val n = pcm.size / 2
    val x = FloatArray(n) { (((pcm[it * 2 + 1].toInt() shl 8) or (pcm[it * 2].toInt() and 0xFF)).toShort()) / 32768f }
    val sr = 24000
    val t = trimSilence(x, sr)
    val f = File(ctx.cacheDir, "voice_gemini.wav")
    writeWavMono16(f, listOf(t), sr)
    return Spoken(f, t.size * 1000L / sr, emptyList())
}
