package app.kliper

// Готовые шаблоны: одним нажатием включают нужный набор стиля и эффектов.
class Preset(val name: String, val action: (Project) -> Unit)

val PRESETS = listOf(
    Preset("Стрим-хайп") { p ->
        p.kind = 2
        p.style = 1
        p.fxKaraoke = true
        p.fxPop = true
        p.fxZoom = 2
        p.fxBar = true
        p.fxTitle = true
        p.fxBlur = false
        p.fxSat = false
        p.layout = 0
    },
    Preset("Аниме") { p ->
        p.kind = 1
        p.style = 2
        p.fxKaraoke = true
        p.fxPop = true
        p.fxZoom = 1
        p.fxBar = false
        p.fxTitle = true
        p.fxBlur = true
        p.fxSat = false
        p.layout = 1
    },
    Preset("Подкаст") { p ->
        p.kind = 3
        p.style = 0
        p.fxKaraoke = true
        p.fxPop = false
        p.fxZoom = 0
        p.fxBar = true
        p.fxTitle = true
        p.fxBlur = false
        p.fxSat = false
        p.layout = 3
    },
    Preset("Залипалка") { p ->
        p.style = 1
        p.fxKaraoke = true
        p.fxPop = true
        p.fxZoom = 2
        p.fxBar = true
        p.fxTitle = true
        p.fxSat = true
        p.fxSatStyle = 4
        p.fxSatSize = 1
    },
    Preset("Минимализм") { p ->
        p.style = 0
        p.fxKaraoke = false
        p.fxPop = false
        p.fxZoom = 0
        p.fxBar = false
        p.fxTitle = false
        p.fxBlur = false
        p.fxSat = false
        p.layout = 1
    }
)

fun applyPreset(p: Project, i: Int) {
    if (i in PRESETS.indices) PRESETS[i].action(p)
}

// Шаблон «горит», если текущие настройки совпадают с тем, что он выставляет.
fun presetMatches(p: Project, i: Int): Boolean {
    if (i !in PRESETS.indices) return false
    val t = Project()
    cloneSettings(p, t)
    PRESETS[i].action(t)
    return t.kind == p.kind && t.style == p.style && t.layout == p.layout &&
        t.fxKaraoke == p.fxKaraoke && t.fxPop == p.fxPop && t.fxZoom == p.fxZoom &&
        t.fxBar == p.fxBar && t.fxTitle == p.fxTitle && t.fxBlur == p.fxBlur &&
        t.fxSat == p.fxSat && t.fxSatStyle == p.fxSatStyle && t.fxSatSize == p.fxSatSize
}

// Цвета для своего стиля субтитров.
class NamedColor(val name: String, val color: Int)

val TEXT_COLORS = listOf(
    NamedColor("Белый", 0xFFFFFFFF.toInt()), NamedColor("Жёлтый", 0xFFFFE04D.toInt()), NamedColor("Розовый", 0xFFFF7BAA.toInt()),
    NamedColor("Голубой", 0xFF6FE3FF.toInt()), NamedColor("Зелёный", 0xFF7DFF8A.toInt()), NamedColor("Красный", 0xFFFF5252.toInt())
)
val STROKE_COLORS = listOf(NamedColor("Чёрный", 0xFF000000.toInt()), NamedColor("Белый", 0xFFFFFFFF.toInt()), NamedColor("Синий", 0xFF0B1F5C.toInt()))
val PLATE_COLORS = listOf(
    NamedColor("Розовая", 0xFFFF5C8A.toInt()), NamedColor("Чёрная", 0xFF111111.toInt()),
    NamedColor("Жёлтая", 0xFFFFD93D.toInt()), NamedColor("Синяя", 0xFF2B5CFF.toInt())
)

fun syncCustomSub(p: Project) {
    CustomSub.fill = p.csFill
    CustomSub.stroke = p.csStroke
    CustomSub.bgOn = p.csBgOn
    CustomSub.bgColor = p.csBgColor
    CustomSub.size = p.csSize
}
