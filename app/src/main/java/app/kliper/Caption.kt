package app.kliper

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// Описание и хэштеги клипа. Хранятся на телефоне рядом с именем готового файла.
class Caption(val desc: String, val tags: List<String>) {
    fun text(): String = desc + "\n\n" + tags.joinToString(" ")
}

object CaptionStore {
    private var file: File? = null
    private val map = HashMap<String, Caption>()

    @Synchronized
    fun init(ctx: Context) {
        if (file != null) return
        val f = File(ctx.filesDir, "captions.json")
        file = f
        try {
            if (f.exists()) {
                val o = JSONObject(f.readText())
                for (k in o.keys()) {
                    val c = o.getJSONObject(k)
                    val arr = c.optJSONArray("tags")
                    val tags = ArrayList<String>()
                    if (arr != null) for (i in 0 until arr.length()) tags.add(arr.getString(i))
                    map[k] = Caption(c.optString("desc", ""), tags)
                }
            }
        } catch (e: Exception) {
        }
    }

    @Synchronized
    fun put(name: String, c: Caption) {
        map[name] = c
        try {
            val o = JSONObject()
            for ((k, v) in map) {
                val tags = JSONArray()
                for (t in v.tags) tags.put(t)
                o.put(k, JSONObject().put("desc", v.desc).put("tags", tags))
            }
            file?.writeText(o.toString())
        } catch (e: Exception) {
        }
    }

    @Synchronized
    fun get(name: String): Caption? = map[name]
}
