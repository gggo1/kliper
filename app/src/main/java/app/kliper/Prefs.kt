package app.kliper

import android.app.ActivityManager
import android.content.Context

fun loadPrefs(ctx: Context, p: Project) {
    val sp = ctx.getSharedPreferences("kliper", 0)
    p.clipSec = sp.getInt("clipSec", 45)
    p.mainOnly = sp.getBoolean("mainOnly", true)
    p.layout = sp.getInt("layout", 0)
    p.fxKaraoke = sp.getBoolean("fxKaraoke", false)
    p.fxPop = sp.getBoolean("fxPop", false)
    p.fxZoom = sp.getInt("fxZoom", 0)
    p.fxBar = sp.getBoolean("fxBar", false)
    p.fxTitle = sp.getBoolean("fxTitle", false)
    p.fxBlur = sp.getBoolean("fxBlur", false)
    p.fxSat = sp.getBoolean("fxSat", false)
    p.subLagMs = sp.getInt("subLagMs", 90)
    p.safeMode = sp.getBoolean("safeMode", false)
    p.csFill = sp.getInt("csFill", 0xFFFFFFFF.toInt())
    p.csStroke = sp.getInt("csStroke", 0xFF000000.toInt())
    p.csBgOn = sp.getBoolean("csBgOn", false)
    p.csBgColor = sp.getInt("csBgColor", 0xFFFF5C8A.toInt())
    p.csSize = sp.getFloat("csSize", 1f)
    p.csPos = sp.getInt("csPos", 0)
    p.acCount = sp.getInt("acCount", 1)
    p.acMin = sp.getInt("acMin", 1)
    syncCustomSub(p)
    p.fxSatStyle = sp.getInt("fxSatStyle", 0)
    p.fxSatSize = sp.getInt("fxSatSize", 1)
    p.showHelp = !sp.getBoolean("seenHelp", false)
    p.cropFill = sp.getBoolean("cropFill", false)
    p.smart = sp.getBoolean("smart", true)
    p.burnSubs = sp.getBoolean("burnSubs", true)
    p.partLabel = sp.getBoolean("partLabel", true)
    p.style = sp.getInt("style", 0)
    p.asrMode = sp.getInt("asrMode", 2)
    p.montageSec = sp.getInt("montageSec", 45)
    p.montageMode = sp.getInt("montageMode", 0)
    p.packAudio = sp.getBoolean("packAudio", true)
    if (p.montageMode == 1 && p.montageSec < 60) p.montageSec = 90
    if (p.montageMode == 0 && p.montageSec > 60) p.montageSec = 45
    val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val mi = ActivityManager.MemoryInfo()
    am.getMemoryInfo(mi)
    val lowRam = am.isLowRamDevice || mi.totalMem < 4L * 1024 * 1024 * 1024
    p.quality = sp.getInt("quality", if (lowRam) 0 else 1)
    Theme.mode = sp.getInt("theme", 0)
    Theme.palette = sp.getInt("palette", 0).coerceIn(0, PALETTES.size - 1)
    Theme.glass = sp.getBoolean("glass", true)
    p.autoCorrect = sp.getBoolean("autoCorrect", true)
    p.autoUnderstand = sp.getBoolean("autoUnderstand", true)
    p.kind = sp.getInt("kind", 0)
    loadMyStyles(ctx, p)
    loadIdeas(ctx, p)
}

fun savePrefs(ctx: Context, p: Project) {
    syncCustomSub(p)
    ctx.getSharedPreferences("kliper", 0).edit()
        .putInt("clipSec", p.clipSec)
        .putBoolean("cropFill", p.cropFill)
        .putBoolean("smart", p.smart)
        .putBoolean("burnSubs", p.burnSubs)
        .putBoolean("partLabel", p.partLabel)
        .putInt("style", p.style)
        .putInt("asrMode", p.asrMode)
        .putInt("montageSec", p.montageSec)
        .putInt("montageMode", p.montageMode)
        .putBoolean("packAudio", p.packAudio)
        .putInt("quality", p.quality)
        .putInt("theme", Theme.mode)
        .putInt("palette", Theme.palette)
        .putBoolean("glass", Theme.glass)
        .putBoolean("autoCorrect", p.autoCorrect)
        .putBoolean("autoUnderstand", p.autoUnderstand)
        .putInt("kind", p.kind)
        .putBoolean("mainOnly", p.mainOnly)
        .putInt("layout", p.layout)
        .putBoolean("fxKaraoke", p.fxKaraoke)
        .putBoolean("fxPop", p.fxPop)
        .putInt("fxZoom", p.fxZoom)
        .putBoolean("fxBar", p.fxBar)
        .putBoolean("fxTitle", p.fxTitle)
        .putBoolean("fxBlur", p.fxBlur)
        .putBoolean("fxSat", p.fxSat)
        .putInt("subLagMs", p.subLagMs)
        .putBoolean("safeMode", p.safeMode)
        .putInt("csFill", p.csFill)
        .putInt("csStroke", p.csStroke)
        .putBoolean("csBgOn", p.csBgOn)
        .putInt("csBgColor", p.csBgColor)
        .putFloat("csSize", p.csSize)
        .putInt("csPos", p.csPos)
        .putInt("acCount", p.acCount)
        .putInt("acMin", p.acMin)
        .putInt("fxSatStyle", p.fxSatStyle)
        .putInt("fxSatSize", p.fxSatSize)
        .apply()
}

// ---------- свои стили субтитров
class MyStyle(val name: String, val fill: Int, val stroke: Int, val bgOn: Boolean, val bg: Int, val size: Float, val pos: Int)

fun MyStyle.matches(p: Project): Boolean =
    fill == p.csFill && stroke == p.csStroke && bgOn == p.csBgOn && (!bgOn || bg == p.csBgColor) &&
        Math.abs(size - p.csSize) < 0.01f && pos == p.csPos

fun MyStyle.applyTo(p: Project) {
    p.csFill = fill
    p.csStroke = stroke
    p.csBgOn = bgOn
    p.csBgColor = bg
    p.csSize = size
    p.csPos = pos
}

fun loadMyStyles(ctx: Context, p: Project) {
    p.myStyles.clear()
    val raw = ctx.getSharedPreferences("kliper", 0).getString("myStyles", "") ?: ""
    if (raw.isEmpty()) return
    try {
        val arr = org.json.JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            p.myStyles.add(
                MyStyle(
                    o.optString("n", "Стиль"), o.optInt("f", 0xFFFFFFFF.toInt()), o.optInt("s", 0xFF000000.toInt()),
                    o.optBoolean("o", false), o.optInt("b", 0xFFFF5C8A.toInt()), o.optDouble("z", 1.0).toFloat(), o.optInt("p", 0)
                )
            )
        }
    } catch (e: Exception) {
    }
}

fun saveMyStyles(ctx: Context, p: Project) {
    val arr = org.json.JSONArray()
    for (m in p.myStyles) {
        arr.put(
            org.json.JSONObject().put("n", m.name).put("f", m.fill).put("s", m.stroke).put("o", m.bgOn)
                .put("b", m.bg).put("z", m.size.toDouble()).put("p", m.pos)
        )
    }
    ctx.getSharedPreferences("kliper", 0).edit().putString("myStyles", arr.toString()).apply()
}

// ---------- избранные идеи из окна «Идеи от ИИ»
class SavedIdea(val q: String, val a: String)

fun loadIdeas(ctx: Context, p: Project) {
    p.ideaSaved.clear()
    val raw = ctx.getSharedPreferences("kliper", 0).getString("ideasSaved", "") ?: ""
    if (raw.isEmpty()) return
    try {
        val arr = org.json.JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            p.ideaSaved.add(SavedIdea(o.optString("q", ""), o.optString("a", "")))
        }
    } catch (e: Exception) {
    }
}

fun saveIdeas(ctx: Context, p: Project) {
    val arr = org.json.JSONArray()
    for (m in p.ideaSaved) arr.put(org.json.JSONObject().put("q", m.q).put("a", m.a))
    ctx.getSharedPreferences("kliper", 0).edit().putString("ideasSaved", arr.toString()).apply()
}
