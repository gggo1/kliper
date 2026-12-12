package app.kliper

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

// Резервная копия: все настройки приложения в одном файле JSON.
// Не попадают: отметки обработанных кусков автопилота и служебные флаги (показ справки, время проверки обновления).
private val SKIP_KEYS = setOf("done", "seenHelp", "wizardDone", "updLast")
private val KEY_NAMES = setOf("groq", "gemini", "pexels", "pixabay")
private val PREF_FILES = listOf("kliper", "kliper_auto")

fun exportSettings(ctx: Context, withKeys: Boolean): String {
    val root = JSONObject()
    root.put("format", "kliper-settings")
    root.put("version", 1)
    root.put("app", updateVersion(ctx))
    val prefs = JSONObject()
    for (name in PREF_FILES) {
        val o = JSONObject()
        for ((k, v) in ctx.getSharedPreferences(name, 0).all) {
            if (k in SKIP_KEYS) continue
            if (!withKeys && name == "kliper" && k in KEY_NAMES) continue
            val e = JSONObject()
            when (v) {
                is Boolean -> e.put("t", "b").put("v", v)
                is Int -> e.put("t", "i").put("v", v)
                is Long -> e.put("t", "l").put("v", v)
                is Float -> e.put("t", "f").put("v", v.toDouble())
                is String -> e.put("t", "s").put("v", v)
                is Set<*> -> e.put("t", "ss").put("v", JSONArray(v.map { it.toString() }))
                else -> continue
            }
            o.put(k, e)
        }
        prefs.put(name, o)
    }
    root.put("prefs", prefs)
    return root.toString(2)
}

// Возвращает число загруженных значений. Бросает исключение, если файл не от Клипера.
fun importSettings(ctx: Context, text: String): Int {
    val root = JSONObject(text)
    if (root.optString("format") != "kliper-settings") throw Exception("Это не файл настроек Клипера.")
    val prefs = root.getJSONObject("prefs")
    var count = 0
    for (name in PREF_FILES) {
        val o = prefs.optJSONObject(name) ?: continue
        val ed = ctx.getSharedPreferences(name, 0).edit()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k in SKIP_KEYS) continue
            val e = o.optJSONObject(k) ?: continue
            when (e.optString("t")) {
                "b" -> ed.putBoolean(k, e.getBoolean("v"))
                "i" -> ed.putInt(k, e.getInt("v"))
                "l" -> ed.putLong(k, e.getLong("v"))
                "f" -> ed.putFloat(k, e.getDouble("v").toFloat())
                "s" -> ed.putString(k, e.getString("v"))
                "ss" -> {
                    val a = e.getJSONArray("v")
                    val set = HashSet<String>()
                    for (i in 0 until a.length()) set.add(a.getString(i))
                    ed.putStringSet(k, set)
                }
                else -> continue
            }
            count++
        }
        ed.commit()
    }
    return count
}

// Подхватывает загруженное без перезапуска там, где это возможно.
fun applySettingsAfterImport(ctx: Context, p: Project) {
    loadPrefs(ctx, p)
    p.groqKey = getKey(ctx)
    p.geminiKey = getGeminiKey(ctx)
    p.pexelsKey = getPexelsKey(ctx)
    p.pixabayKey = getPixabayKey(ctx)
    p.dict = loadDict(ctx)
}

@Composable
fun BackupCard(p: Project) {
    val ctx = LocalContext.current
    var withKeys by remember { mutableStateOf(true) }
    var msg by remember { mutableStateOf("") }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) {
            msg = try {
                val text = exportSettings(ctx, withKeys)
                val os = ctx.contentResolver.openOutputStream(uri) ?: throw Exception("не удалось открыть файл")
                os.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                "Настройки сохранены в файл."
            } catch (e: Exception) {
                AppLog.err("резервная копия", e)
                "Не удалось сохранить: " + friendlyError(e)
            }
        }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            msg = try {
                val ins = ctx.contentResolver.openInputStream(uri) ?: throw Exception("не удалось открыть файл")
                val bytes = ins.use { it.readBytes() }
                if (bytes.size > 2000000) throw Exception("файл слишком большой")
                val n = importSettings(ctx, String(bytes, Charsets.UTF_8))
                applySettingsAfterImport(ctx, p)
                "Загружено значений: $n. Чтобы всё применилось, закрой приложение и открой снова."
            } catch (e: Exception) {
                AppLog.err("резервная копия", e)
                "Не удалось загрузить: " + friendlyError(e)
            }
        }
    }
    CardBox {
        Label("РЕЗЕРВНАЯ КОПИЯ НАСТРОЕК")
        Text("Все настройки, свои стили субтитров и избранные идеи в одном файле. Удобно при переустановке и при переходе на другую сборку.", color = Mu, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        ToggleRow("Вместе с ключами", withKeys, "В файле будут лежать твои ключи. Не отправляй его другим людям.") { withKeys = it }
        Spacer(Modifier.height(8.dp))
        Secondary("Сохранить настройки в файл") { save.launch("kliper-settings.json") }
        Spacer(Modifier.height(8.dp))
        Secondary("Загрузить настройки из файла") { load.launch(arrayOf("application/json", "text/plain", "*/*")) }
        if (msg.isNotEmpty()) Text(msg, color = Mu, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
    }
}
