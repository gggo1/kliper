package app.kliper

import android.Manifest
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.app.Activity
import android.content.ContextWrapper
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// Тема: тёмная или светлая, плюс палитра цвета. Цвета читаются при отрисовке, поэтому меняются сразу.
object Theme {
    var mode by mutableIntStateOf(0)
    var system by mutableStateOf(true)
    var palette by mutableIntStateOf(0)
    var glass by mutableStateOf(true)
    val dark: Boolean get() = when (mode) { 0 -> true; 1 -> false; else -> system }
}

// Порядок цветов: фон, поверхность 1, поверхность 2, линия, текст, приглушённый текст, акцент, акцент 2, текст на акценте, ошибка, второй цвет градиента.
class Palette(val name: String, val dark: LongArray, val light: LongArray)

val PALETTES = listOf(
    Palette("Аура",
        longArrayOf(0xFF0C0A14, 0xFF15121F, 0xFF1E1A2C, 0xFF2D2840, 0xFFEDE9F7, 0xFF9189A8, 0xFF9B7BFF, 0xFFC4B2FF, 0xFF120A2B, 0xFFF2677A, 0xFFFF5C9E),
        longArrayOf(0xFFF7F5FC, 0xFFFFFFFF, 0xFFEFEBFA, 0xFFDDD6EE, 0xFF16121F, 0xFF645C7A, 0xFF6D45E0, 0xFF6D45E0, 0xFFFFFFFF, 0xFFD0344B, 0xFFD6336C)),
    Palette("Мята",
        longArrayOf(0xFF0E1013, 0xFF16191E, 0xFF1F232A, 0xFF2A2F38, 0xFFE6E9EF, 0xFF8A92A3, 0xFF2DD4BF, 0xFF6FD3C4, 0xFF04201C, 0xFFF2677A, 0xFF38BDF8),
        longArrayOf(0xFFF5F6F8, 0xFFFFFFFF, 0xFFEDEFF3, 0xFFDCE0E6, 0xFF12151C, 0xFF5B6475, 0xFF0C8F83, 0xFF0C8F83, 0xFFFFFFFF, 0xFFD0344B, 0xFF0A7EA8)),
    Palette("Закат",
        longArrayOf(0xFF120D0B, 0xFF1C1512, 0xFF271D18, 0xFF3A2C25, 0xFFF4ECE6, 0xFFA8958A, 0xFFFF8A3D, 0xFFFFB27A, 0xFF2A1203, 0xFFF2677A, 0xFFFF4D6D),
        longArrayOf(0xFFFBF6F2, 0xFFFFFFFF, 0xFFF5EBE3, 0xFFE6D8CC, 0xFF1D1511, 0xFF76645A, 0xFFD9560B, 0xFFD9560B, 0xFFFFFFFF, 0xFFD0344B, 0xFFD42A4F)),
    Palette("Лайм",
        longArrayOf(0xFF0B0D09, 0xFF13160F, 0xFF1B2015, 0xFF2A3220, 0xFFEEF2E6, 0xFF909A82, 0xFFC6F432, 0xFFDCFA7A, 0xFF141C00, 0xFFF2677A, 0xFF5EEAD4),
        longArrayOf(0xFFF6F8F1, 0xFFFFFFFF, 0xFFEEF2E4, 0xFFDCE3CC, 0xFF141A0C, 0xFF5E6B4C, 0xFF5D8A00, 0xFF5D8A00, 0xFFFFFFFF, 0xFFD0344B, 0xFF0F9D8A))
)

private fun pal(i: Int): Color {
    val p = PALETTES[Theme.palette.coerceIn(0, PALETTES.size - 1)]
    return Color(if (Theme.dark) p.dark[i] else p.light[i])
}

val Bg: Color get() = pal(0)
val S1: Color get() = pal(1)
val S2: Color get() = pal(2)
val Line: Color get() = pal(3)
val Tx: Color get() = pal(4)
val Mu: Color get() = pal(5)
val Ac: Color get() = pal(6)
val Ac2: Color get() = pal(7)
val OnAc: Color get() = pal(8)
val Err: Color get() = pal(9)
// Второй цвет акцента: градиент на кнопках, значках и подчёркиваниях.
val AcEnd: Color get() = pal(10)
val AccentBrush: Brush get() = Brush.horizontalGradient(listOf(Ac, AcEnd))
val SubPink = Color(0xFFFF5C8A)
val SubPinkText = Color(0xFF2A0716)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLog.init(applicationContext)
        logLastExit(applicationContext)
        cleanupPartials(applicationContext)
        cleanupUpdates(applicationContext)
        cleanupTopicWork(applicationContext)
        CaptionStore.init(applicationContext)
        Lang.init(applicationContext)
        if (Build.VERSION.SDK_INT >= 33) {
            val req = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
            req.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            Theme.system = androidx.compose.foundation.isSystemInDarkTheme()
            MaterialTheme(
                colorScheme = if (Theme.dark) darkColorScheme(primary = Ac, onPrimary = OnAc, background = Bg, surface = S1, onSurface = Tx, onBackground = Tx)
                else lightColorScheme(primary = Ac, background = Bg, surface = S1, onSurface = Tx, onBackground = Tx, onPrimary = OnAc)
            ) { App() }
        }
    }
}

@Composable
fun App() {
    val project = AppState.project
    val appCtx = LocalContext.current
    var wizard by remember { mutableStateOf(false) }
    // Пока что-то делается и Клипер открыт, экран не гаснет: Android не замедляет работу. Автопилот и очередь сюда не входят, они идут часами.
    val view = LocalView.current
    val working = project.busy || project.aiBusy || project.transcribing || project.scanning || AppState.topic.building || AppState.edits.building || AppState.manga.working
    SideEffect { view.keepScreenOn = project.keepScreen && working }
    // Полосы системы в цвет фона. Иначе у жестовой полосы внизу получается белая заплатка.
    val barColor = Bg.toArgb()
    val barsDark = Theme.dark
    SideEffect {
        var c = view.context
        var act: Activity? = null
        while (c is ContextWrapper) {
            if (c is Activity) {
                act = c
                break
            }
            c = c.baseContext
        }
        val w = act?.window
        if (w != null) {
            w.statusBarColor = barColor
            w.navigationBarColor = barColor
            if (Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false
            val ctl = WindowCompat.getInsetsController(w, view)
            ctl.isAppearanceLightStatusBars = !barsDark
            ctl.isAppearanceLightNavigationBars = !barsDark
        }
    }
    LaunchedEffect(Unit) {
        project.keepScreen = keepScreenEnabled(appCtx)
        loadPrefs(appCtx, project)
        if (project.groqKey.isEmpty()) project.groqKey = getKey(appCtx)
        if (project.geminiKey.isEmpty()) project.geminiKey = getGeminiKey(appCtx)
        if (project.pexelsKey.isEmpty()) project.pexelsKey = getPexelsKey(appCtx)
        if (project.pixabayKey.isEmpty()) project.pixabayKey = getPixabayKey(appCtx)
        if (project.dict.isEmpty()) project.dict = loadDict(appCtx)
        if (!project.showHelp && project.groqKey.isBlank() && !appCtx.getSharedPreferences("kliper", 0).getBoolean("wizardDone", false)) wizard = true
        try {
            restoreLastVideo(appCtx, project)
        } catch (e: Exception) {
            AppLog.err("запуск", e)
        }
    }
    LaunchedEffect(project.clipSec, project.cropFill, project.smart, project.burnSubs, project.partLabel, project.style, project.asrMode, project.montageSec, project.montageMode, project.packAudio, project.quality, Theme.mode, Theme.palette, Theme.glass, project.autoCorrect, project.autoUnderstand, project.kind, project.mainOnly, project.layout, project.fxKaraoke, project.fxPop, project.fxZoom, project.fxBar, project.fxTitle, project.fxBlur, project.fxSat, project.fxSatStyle, project.fxSatSize, project.subLagMs, project.safeMode, project.csFill, project.csStroke, project.csBgOn, project.csBgColor, project.csSize, project.csPos, project.acCount, project.acMin) {
        savePrefs(appCtx, project)
    }
    val ver = remember {
        try {
            appCtx.packageManager.getPackageInfo(appCtx.packageName, 0).versionName ?: ""
        } catch (e: Exception) {
            ""
        }
    }
    LaunchedEffect(Unit) { autoCheckUpdate(appCtx, ver) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val names = listOf("Видео", "Текст", "Стиль", "Клипы", "Манга", "Эдиты", "Архив")
    Column(
        Modifier.fillMaxSize().background(Bg).drawBehind {
            drawRect(
                Brush.radialGradient(
                    listOf(Ac.copy(alpha = if (Theme.dark) 0.11f else 0.07f), Color.Transparent),
                    center = Offset(size.width * 0.85f, 0f),
                    radius = size.width * 0.95f
                )
            )
            drawRect(
                Brush.radialGradient(
                    listOf(AcEnd.copy(alpha = if (Theme.dark) 0.08f else 0.05f), Color.Transparent),
                    center = Offset(0f, size.height * 0.92f),
                    radius = size.width * 0.9f
                )
            )
        }.systemBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(20.dp, 8.dp, 8.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BrandMark(Modifier.size(32.dp))
            Spacer(Modifier.width(8.dp))
            Text("Клипер", color = Tx, fontSize = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp)
            Spacer(Modifier.width(8.dp))
            Text("v$ver $CHANNEL", color = Mu, fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { project.showSettings = true }) {
                Icon(Icons.Filled.Settings, contentDescription = "Настройки", tint = Mu)
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        UpdateBanner()
        TasksBar(project)
        AnimatedContent(
            targetState = tab,
            modifier = Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 20.dp),
            transitionSpec = { (fadeIn(animationSpec = tween(220)) + slideInVertically(animationSpec = tween(220), initialOffsetY = { it / 40 })) togetherWith fadeOut(animationSpec = tween(120)) },
            label = "screens"
        ) { t ->
            when (t) {
                0 -> VideoScreen(project) { tab = 1 }
                1 -> TextScreen(project)
                2 -> StyleScreen(project) { tab = 3 }
                3 -> ClipsScreen(project)
                4 -> MangaScreen(project)
                5 -> EditsScreen(project)
                else -> LibraryScreen()
            }
        }
        if (Theme.glass) {
            // Стеклянная плавающая панель: отступы по бокам и снизу, скруглённая кромка.
            val navShape = RoundedCornerShape(28.dp)
            Box(
                Modifier.widthIn(max = 640.dp).fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .clip(navShape)
                    .glassPanel(navShape, strong = true)
                    .padding(horizontal = 6.dp)
            ) {
                KliperNavBar(tab, names, Modifier, Color.Transparent) { tab = it }
            }
        } else {
            Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
            KliperNavBar(tab, names, Modifier, Bg) { tab = it }
        }
    }
    if (project.showSettings) SettingsDialog(project) { project.showSettings = false }
    if (project.showEditor) EditorDialog(project) { project.showEditor = false }
    if (project.showHelp) HelpDialog {
        project.showHelp = false
        appCtx.getSharedPreferences("kliper", 0).edit().putBoolean("seenHelp", true).apply()
        if (project.groqKey.isBlank() && !appCtx.getSharedPreferences("kliper", 0).getBoolean("wizardDone", false)) wizard = true
    }
    if (wizard) KeyWizard(project) {
        wizard = false
        appCtx.getSharedPreferences("kliper", 0).edit().putBoolean("wizardDone", true).apply()
    }
}

@Composable
fun KliperNavBar(tab: Int, names: List<String>, modifier: Modifier, container: Color, onTab: (Int) -> Unit) {
    NavigationBar(modifier = modifier, containerColor = container, tonalElevation = 0.dp) {
        names.forEachIndexed { i, n ->
            NavigationBarItem(
                selected = tab == i,
                onClick = { onTab(i) },
                // Свой индикатор: он уже самой кнопки, поэтому у крайних кнопок не вылезает за край панели.
                icon = {
                    Box(
                        Modifier.size(width = 44.dp, height = 28.dp)
                            .background(if (tab == i) Ac.copy(alpha = 0.18f) else Color.Transparent, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) { NavIcon(i) }
                },
                label = { Text(n, fontSize = 11.sp, maxLines = 1, softWrap = false) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Ac,
                    selectedTextColor = Ac,
                    unselectedIconColor = Mu,
                    unselectedTextColor = Mu,
                    indicatorColor = Color.Transparent
                )
            )
        }
    }
}

// ---------- иконки, нарисованные линиями
@Composable
fun NavIcon(kind: Int) {
    val c = LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        val u = size.width / 24f
        val w = 1.9f * u
        val st = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (kind) {
            0 -> {
                drawRoundRect(c, Offset(3f * u, 5f * u), Size(18f * u, 14f * u), CornerRadius(3f * u), style = st)
                val tri = Path().apply {
                    moveTo(10f * u, 9.5f * u)
                    lineTo(15f * u, 12f * u)
                    lineTo(10f * u, 14.5f * u)
                    close()
                }
                drawPath(tri, c)
            }
            1 -> {
                drawLine(c, Offset(4f * u, 7f * u), Offset(20f * u, 7f * u), w, StrokeCap.Round)
                drawLine(c, Offset(4f * u, 12f * u), Offset(14f * u, 12f * u), w, StrokeCap.Round)
                drawLine(c, Offset(4f * u, 17f * u), Offset(18f * u, 17f * u), w, StrokeCap.Round)
            }
            2 -> {
                val a = Path().apply {
                    moveTo(5f * u, 19f * u)
                    lineTo(12f * u, 4f * u)
                    lineTo(19f * u, 19f * u)
                }
                drawPath(a, c, style = st)
                drawLine(c, Offset(8f * u, 14f * u), Offset(16f * u, 14f * u), w, StrokeCap.Round)
            }
            3 -> {
                drawCircle(c, 2.6f * u, Offset(6f * u, 7f * u), style = st)
                drawCircle(c, 2.6f * u, Offset(6f * u, 17f * u), style = st)
                drawLine(c, Offset(8.2f * u, 8.4f * u), Offset(20f * u, 17f * u), w, StrokeCap.Round)
                drawLine(c, Offset(8.2f * u, 15.6f * u), Offset(20f * u, 7f * u), w, StrokeCap.Round)
            }
            5 -> {
                val bolt = Path().apply {
                    moveTo(13f * u, 3f * u)
                    lineTo(6f * u, 13f * u)
                    lineTo(11f * u, 13f * u)
                    lineTo(10f * u, 21f * u)
                    lineTo(18f * u, 10f * u)
                    lineTo(13f * u, 10f * u)
                    close()
                }
                drawPath(bolt, c, style = st)
            }
            6 -> {
                drawLine(c, Offset(6f * u, 4f * u), Offset(18f * u, 4f * u), w, StrokeCap.Round)
                drawRoundRect(c, Offset(4f * u, 8f * u), Size(16f * u, 12f * u), CornerRadius(2.5f * u), style = st)
                val tri = Path().apply {
                    moveTo(10.5f * u, 11.5f * u)
                    lineTo(14.5f * u, 14f * u)
                    lineTo(10.5f * u, 16.5f * u)
                    close()
                }
                drawPath(tri, c)
            }
            else -> {
                drawRoundRect(c, Offset(5f * u, 3f * u), Size(14f * u, 18f * u), CornerRadius(2f * u), style = st)
                drawLine(c, Offset(9f * u, 3f * u), Offset(9f * u, 21f * u), w, StrokeCap.Round)
                drawLine(c, Offset(12f * u, 8f * u), Offset(16f * u, 8f * u), w, StrokeCap.Round)
                drawLine(c, Offset(12f * u, 12f * u), Offset(16f * u, 12f * u), w, StrokeCap.Round)
            }
        }
    }
}

@Composable
fun PlayBadge() {
    Box(Modifier.size(26.dp).background(Color(0x99000000), CircleShape), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(17.dp))
    }
}

@Composable
fun CheckDot(on: Boolean) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier.size(20.dp).background(if (on) Ac else Color.Transparent, shape).border(1.5.dp, if (on) Ac else Line, shape),
        contentAlignment = Alignment.Center
    ) {
        if (on) Icon(Icons.Filled.Check, null, tint = OnAc, modifier = Modifier.size(14.dp))
    }
}

@Composable
fun TopBadge() {
    Text(
        "ТОП", color = Ac, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.border(1.dp, Ac, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp)
    )
}

@Composable
fun Title(t: String, s: String) {
    Column(Modifier.padding(top = 18.dp, bottom = 16.dp)) {
        Box(Modifier.width(28.dp).height(3.dp).background(AccentBrush, RoundedCornerShape(2.dp)))
        Spacer(Modifier.height(10.dp))
        Text(t, color = Tx, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(s, color = Mu, fontSize = 13.sp)
    }
}

@Composable
fun Label(t: String) {
    Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(3.dp).height(11.dp).background(Brush.verticalGradient(listOf(Ac, AcEnd)), RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(7.dp))
        Text(t.uppercase(), color = Mu, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
    }
}

@Composable
fun Primary(label: String, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.98f else 1f, animationSpec = tween(90), label = "press")
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.fillMaxWidth().heightIn(min = 50.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(if (pressed) 2.dp else 10.dp, shape, ambientColor = Ac.copy(alpha = 0.35f), spotColor = Ac.copy(alpha = 0.55f))
            .background(AccentBrush, shape, alpha = if (pressed) 0.85f else 1f)
            .gloss(shape)
            .clickable(interactionSource = src, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = OnAc, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp))
    }
}

@Composable
fun Secondary(label: String, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.fillMaxWidth().heightIn(min = 46.dp)
            .then(
                if (pressed) Modifier.background(S2, shape).border(1.dp, Ac.copy(alpha = 0.6f), shape)
                else if (Theme.glass) Modifier.glassPanel(shape)
                else Modifier.border(1.dp, Line, shape)
            )
            .clickable(interactionSource = src, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Tx, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp))
    }
}

@Composable
fun CardBox(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.fillMaxWidth()
            .animateContentSize()
            .glassPanel(shape)
            .padding(16.dp),
        content = content
    )
}

@Composable
fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.heightIn(min = 36.dp)
            .then(
                if (selected) Modifier.background(Ac.copy(alpha = 0.16f), shape).border(1.dp, Ac, shape)
                else if (Theme.glass) Modifier.glassPanel(shape)
                else Modifier.background(S1, shape).border(1.dp, Line, shape)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, color = if (selected) Ac else Tx, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false) }
}

// «Стекло»: полупрозрачная панель с яркой кромкой и бликом по верхнему краю. Настоящего размытия и преломления нет:
// под панелями только фон с мягкими свечениями, поэтому полупрозрачность и свет на кромке выглядят как матовое стекло.
// Если стекло выключено, получается обычная плотная карточка.
fun Modifier.glassPanel(shape: Shape, strong: Boolean = false): Modifier {
    if (!Theme.glass) {
        return this
            .background(Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(S1, S2, 0.45f), S1)), shape)
            .border(1.dp, Brush.verticalGradient(listOf(Line, Line.copy(alpha = 0.5f))), shape)
    }
    val dark = Theme.dark
    val up = (if (dark) 0.10f else 0.78f) + (if (strong) 0.05f else 0f)
    val down = if (dark) 0.03f else 0.50f
    val fill = Brush.verticalGradient(listOf(Color.White.copy(alpha = up), Color.White.copy(alpha = down)))
    val rim = Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = if (dark) 0.42f else 0.95f),
            if (dark) Color.White.copy(alpha = 0.07f) else Line.copy(alpha = 0.9f),
            AcEnd.copy(alpha = 0.30f)
        )
    )
    val shine = Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = if (dark) 0.55f else 0.9f), Color.Transparent))
    return this
        .background(fill, shape)
        .border(1.dp, rim, shape)
        .drawWithContent {
            drawContent()
            drawLine(shine, Offset(size.width * 0.10f, 1.2f), Offset(size.width * 0.90f, 1.2f), strokeWidth = 1.2f)
        }
}

// Глянцевый блик на верхней части кнопки, когда включено стекло.
fun Modifier.gloss(shape: Shape): Modifier {
    if (!Theme.glass) return this
    return this.clip(shape).drawWithContent {
        drawContent()
        drawRect(
            brush = Brush.verticalGradient(
                listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.05f), Color.Transparent),
                startY = 0f,
                endY = size.height * 0.6f
            ),
            size = Size(size.width, size.height * 0.6f)
        )
    }
}

// Плитка выбора палитры: кружок с градиентом палитры и название.
@Composable
fun PaletteChip(name: String, c1: Color, c2: Color, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.heightIn(min = 36.dp)
            .then(
                if (selected) Modifier.background(Ac.copy(alpha = 0.16f), shape).border(1.dp, Ac, shape)
                else if (Theme.glass) Modifier.glassPanel(shape)
                else Modifier.background(S1, shape).border(1.dp, Line, shape)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(14.dp).background(Brush.linearGradient(listOf(c1, c2)), CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(name, color = if (selected) Ac else Tx, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}

// Знак Клипера: разрезанная кнопка воспроизведения. Тот же рисунок, что в значке приложения.
@Composable
fun BrandMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.width / 48f
        fun px(x: Float) = (x - 36f) * s
        fun py(y: Float) = (y - 30f) * s
        val a = Path().apply {
            moveTo(px(40f), py(34f))
            lineTo(px(54.5f), py(41.3f))
            lineTo(px(60.6f), py(63.7f))
            lineTo(px(40f), py(74f))
            close()
        }
        val b = Path().apply {
            moveTo(px(57.5f), py(40.4f))
            lineTo(px(80f), py(54f))
            lineTo(px(63.7f), py(64.2f))
            close()
        }
        val round = Stroke(width = 3f * s, join = StrokeJoin.Round)
        drawPath(a, Tx)
        drawPath(a, Tx, style = round)
        val brush = Brush.linearGradient(listOf(Ac, AcEnd), start = Offset(px(57f), py(40f)), end = Offset(px(80f), py(64f)))
        drawPath(b, brush)
        drawPath(b, brush, style = round)
    }
}

// Ряд кнопок, который сам переносится на следующую строку, если не помещается.
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChipRow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

// Переключатель из равных сегментов: для выбора одного из нескольких вариантов.
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val outer = RoundedCornerShape(14.dp)
    val inner = RoundedCornerShape(11.dp)
    Row(
        Modifier.fillMaxWidth().then(if (Theme.glass) Modifier.glassPanel(outer) else Modifier.background(S1, outer).border(1.dp, Line, outer)).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEachIndexed { i, o ->
            val on = i == selected
            Box(
                Modifier.weight(1f).heightIn(min = 36.dp)
                    .background(if (on) Ac.copy(alpha = 0.16f) else Color.Transparent, inner)
                    .border(1.dp, if (on) Ac.copy(alpha = 0.5f) else Color.Transparent, inner)
                    .clickable { onSelect(i) },
                contentAlignment = Alignment.Center
            ) {
                Text(o, color = if (on) Ac else Mu, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
    }
}

@Composable
fun ToggleRow(label: String, checked: Boolean, hint: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, color = Tx, fontSize = 15.sp)
            if (hint != null) Text(hint, color = Mu, fontSize = 12.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = OnAc, checkedTrackColor = Ac,
                uncheckedThumbColor = Mu, uncheckedTrackColor = S2, uncheckedBorderColor = Line
            )
        )
    }
}

@Composable
fun Reveal(i: Int, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(minOf(i, 10) * 45L)
        shown = true
    }
    AnimatedVisibility(
        visible = shown,
        enter = fadeIn(animationSpec = tween(300)) + slideInVertically(animationSpec = tween(300), initialOffsetY = { it / 3 })
    ) { content() }
}

@Composable
fun ScanStatus(p: Project) {
    val anim by animateFloatAsState(p.scanProgress, animationSpec = tween(300), label = "scan")
    val eta = etaText(if (p.scanning) p.scanProgress else 0f)
    if (p.scanning) {
        Text("Анализ сцен: ${(p.scanProgress * 100).toInt()}%", color = Mu, fontSize = 12.sp)
        if (eta.isNotEmpty()) Text(eta, color = Mu, fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { anim },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(9.dp)),
            color = Ac, trackColor = S2
        )
    } else if (p.uri != null && p.durMs > 0L) {
        Text("Найдено смен сцен: ${p.cuts.size}", color = Mu, fontSize = 12.sp)
    }
}

@Composable
fun Preview(uri: Uri) {
    val ctx = LocalContext.current
    val player = remember(uri) {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    AndroidView(
        factory = { c -> PlayerView(c).apply { this.player = player } },
        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp))
    )
}

// ---------- настройки
@Composable
fun SettingsDialog(p: Project, onClose: () -> Unit) {
    val ctx = LocalContext.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Bg).systemBarsPadding()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Настройки", color = Tx, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("Готово", color = Ac, fontWeight = FontWeight.Bold, modifier = Modifier.clickable(onClick = onClose).padding(8.dp))
                }
                Spacer(Modifier.height(16.dp))
                CardBox {
                    Label("ИИ И РАСПОЗНАВАНИЕ РЕЧИ")
                    Text("Ключ Groq", color = Tx, fontSize = 15.sp)
                    Text("Бесплатный. На console.groq.com создай ключ в разделе API Keys, карта не нужна.", color = Mu, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = p.groqKey,
                        onValueChange = {
                            p.groqKey = it
                            setKey(ctx, it)
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    KeyActions(GROQ_KEYS_URL) {
                        p.groqKey = it
                        setKey(ctx, it)
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("Ключ Gemini (по желанию)", color = Tx, fontSize = 15.sp)
                    Text("Нужен для живой озвучки манги. Бесплатный: на aistudio.google.com/apikey, карта не нужна. В некоторых странах нужен VPN.", color = Mu, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = p.geminiKey,
                        onValueChange = {
                            p.geminiKey = it
                            setGeminiKey(ctx, it)
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    KeyActions(GEMINI_KEYS_URL) {
                        p.geminiKey = it
                        setGeminiKey(ctx, it)
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("Ключ Pixabay (для видео по теме)", color = Tx, fontSize = 15.sp)
                    Text("Бесплатный: зарегистрируйся на pixabay.com, ключ показан на странице pixabay.com/api/docs. Карта не нужна.", color = Mu, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = p.pixabayKey,
                        onValueChange = {
                            p.pixabayKey = it
                            setPixabayKey(ctx, it)
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    KeyActions(PIXABAY_KEYS_URL) {
                        p.pixabayKey = it
                        setPixabayKey(ctx, it)
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("Ключ Pexels (по желанию)", color = Tx, fontSize = 15.sp)
                    Text("Pexels сейчас не выдаёт новые ключи. Нужен, только если ключ уже есть.", color = Mu, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = p.pexelsKey,
                        onValueChange = {
                            p.pexelsKey = it
                            setPexelsKey(ctx, it)
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    KeyActions("") {
                        p.pexelsKey = it
                        setPexelsKey(ctx, it)
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("Режим распознавания", color = Tx, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    Segmented(listOf("Две модели", "Точный", "Быстрый"), listOf(2, 0, 1).indexOf(p.asrMode)) { p.asrMode = listOf(2, 0, 1)[it] }
                    Text("Две модели: вторая добирает фразы, которые пропустила первая.", color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                    Spacer(Modifier.height(10.dp))
                    ToggleRow("Исправлять текст ИИ", p.autoCorrect, "После распознавания ИИ правит ошибки. Выключи, если портит фразы.") { p.autoCorrect = it }
                    ToggleRow("Анализ сюжета", p.autoUnderstand, "ИИ читает серию целиком, чтобы лучше понимать героев и контекст.") { p.autoUnderstand = it }
                    ToggleRow("Сжимать звук при отправке", p.packAudio, "Звук уходит в Groq раз в десять меньше, это быстрее на мобильной сети и с VPN. Выключи, если субтитры сдвинулись по времени.") { p.packAudio = it }
                    Spacer(Modifier.height(14.dp))
                    Text("Что за материал", color = Tx, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    Segmented(listOf("Авто", "Аниме", "Стрим", "Видео"), p.kind) { p.kind = it }
                    Text("ИИ подстроит оценку клипов, монтаж и правку текста. Авто: ИИ поймёт сам по репликам.", color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                    Spacer(Modifier.height(14.dp))
                    Text("Раскладка клипа", color = Tx, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    Segmented(listOf("Авто", "Обычная", "Вебка", "Лицо"), p.layout) { p.layout = it }
                    Text(
                        "Вебка: вебка стримера отдельно сверху, игра снизу. Лицо: кадр следует за говорящим. Авто: приложение решает по видео. Если вебку или лицо найти не удалось, клип будет обычным.",
                        color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)
                    )
                    Spacer(Modifier.height(14.dp))
                    Text("Имена героев, ники и названия", color = Tx, fontSize = 15.sp)
                    Text("Через запятую. ИИ будет писать их правильно.", color = Mu, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = p.dict,
                        onValueChange = {
                            p.dict = it
                            saveHint(ctx, it)
                        },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(12.dp))
                BackupCard(p)
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("ОФОРМЛЕНИЕ")
                    Text("Тема", color = Tx, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    Segmented(listOf("Тёмная", "Светлая", "Как в системе"), Theme.mode) { Theme.mode = it }
                    Spacer(Modifier.height(12.dp))
                    Text("Цвет", color = Tx, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    ChipRow {
                        PALETTES.forEachIndexed { i, pl ->
                            PaletteChip(pl.name, Color(pl.dark[6]), Color(pl.dark[10]), Theme.palette == i) { Theme.palette = i }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    ToggleRow("Стекло", Theme.glass, "Полупрозрачные панели с бликами, глянцевые кнопки и плавающая нижняя панель. Настоящего размытия нет.") { Theme.glass = it }
                }
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("ВИДЕО")
                    Text("Качество клипов и монтажа", color = Tx, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    Segmented(listOf("720p, быстрее", "1080p"), p.quality) { p.quality = it }
                }
                Spacer(Modifier.height(16.dp))
                CardBox {
                    Label("ЯЗЫК")
                    Segmented(listOf("Авто", "Русский", "English"), Lang.mode) { Lang.set(ctx, it) }
                }
                Spacer(Modifier.height(16.dp))
                CardBox {
                    Label("БЕЗОПАСНЫЙ РЕЖИМ")
                    Text("Выключает раскладки, эффекты, залипалку и скорость кусков. Остаётся обычная нарезка с субтитрами. Включи, если клипы выходят с ошибкой или приложение вылетает.", color = Mu, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    Segmented(listOf("Выкл", "Вкл"), if (p.safeMode) 1 else 0) { p.safeMode = it == 1 }
                }
                Spacer(Modifier.height(16.dp))
                CardBox {
                    Label("ЭФФЕКТЫ ДЛЯ ТИКТОКА")
                    Text("Всё, что удерживает внимание. Для каждого клипа можно настроить отдельно: открой клип и нажми «Настроить клип».", color = Mu, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    Primary("Включить всё для ТикТока") {
                        p.fxKaraoke = true
                        p.fxPop = true
                        p.fxZoom = 2
                        p.fxBar = true
                        p.fxTitle = true
                        p.fxBlur = true
                    }
                    Spacer(Modifier.height(8.dp))
                    Secondary("Выключить все эффекты") {
                        p.fxKaraoke = false
                        p.fxPop = false
                        p.fxZoom = 0
                        p.fxBar = false
                        p.fxTitle = false
                        p.fxBlur = false
                        p.fxSat = false
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Подсветка слов в субтитрах", color = Tx, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    Segmented(listOf("Выкл", "Вкл"), if (p.fxKaraoke) 1 else 0) { p.fxKaraoke = it == 1 }
                    Spacer(Modifier.height(10.dp))
                    Text("Всплытие субтитров", color = Tx, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    Segmented(listOf("Выкл", "Вкл"), if (p.fxPop) 1 else 0) { p.fxPop = it == 1 }
                    Spacer(Modifier.height(10.dp))
                    Text("Зум", color = Tx, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    Segmented(listOf("Нет", "Плавный", "Акценты"), p.fxZoom) { p.fxZoom = it }
                    Spacer(Modifier.height(10.dp))
                    Text("Полоска прогресса сверху", color = Tx, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    Segmented(listOf("Выкл", "Вкл"), if (p.fxBar) 1 else 0) { p.fxBar = it == 1 }
                    Spacer(Modifier.height(10.dp))
                    Text("Заголовок-крючок в начале от ИИ", color = Tx, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    Segmented(listOf("Выкл", "Вкл"), if (p.fxTitle) 1 else 0) { p.fxTitle = it == 1 }
                    Spacer(Modifier.height(10.dp))
                    Text("Размытый фон вместо чёрных полос", color = Tx, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    Segmented(listOf("Выкл", "Вкл"), if (p.fxBlur) 1 else 0) { p.fxBlur = it == 1 }
                    Text("Размытый фон работает, когда видео вписывается целиком (не режим «заполнить»).", color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                }
                Spacer(Modifier.height(16.dp))
                CardBox {
                    Label("ЗАЛИПАЛКА ВНИЗУ КЛИПА")
                    Text("Пока на экране говорят, внизу идёт гипнотическая анимация. Зрителю сложнее закрыть ролик. Анимации рисует само приложение, чужих видео нет.", color = Mu, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    Segmented(listOf("Выкл", "Вкл"), if (p.fxSat) 1 else 0) { p.fxSat = it == 1 }
                    if (p.fxSat) {
                        Spacer(Modifier.height(12.dp))
                        Text("Какая анимация", color = Tx, fontSize = 15.sp)
                        Spacer(Modifier.height(6.dp))
                        Segmented(listOf("Туннель", "Шарики", "Блоки", "Узор", "Любая"), p.fxSatStyle) { p.fxSatStyle = it }
                        Spacer(Modifier.height(10.dp))
                        Text("Размер", color = Tx, fontSize = 15.sp)
                        Spacer(Modifier.height(6.dp))
                        Segmented(listOf("Узкая", "Средняя", "Большая"), p.fxSatSize) { p.fxSatSize = it }
                        Text("«Любая» меняет анимацию от клипа к клипу. Для отдельного клипа залипалку можно включить или выключить в «Настроить клип».", color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                    }
                }
                Spacer(Modifier.height(16.dp))
                HelpCard(p)
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

// ---------- помощники для текста и клипов
fun coverageText(p: Project): String {
    if (p.segs.isEmpty() || p.durMs <= 0L) return ""
    val sorted = p.segs.sortedBy { it.startMs }
    var covered = 0L
    var prevEnd = 0L
    var gaps = 0
    for (s in sorted) {
        if (s.startMs - prevEnd > 10000L) gaps++
        covered += (s.endMs - s.startMs).coerceAtLeast(0L)
        prevEnd = maxOf(prevEnd, s.endMs)
    }
    if (p.durMs - prevEnd > 10000L) gaps++
    return "Речь найдена в ${(covered * 100 / p.durMs).toInt()}% серии, провалов больше 10 с: $gaps"
}

fun clipText(p: Project, from: Long, to: Long): String =
    p.segs.filter { it.endMs > from && it.startMs < to }.joinToString(" ") { it.text }

fun ruleRate(text: String, sec: Long): Int {
    val words = text.split(Regex("\\s+")).count { it.isNotBlank() }
    val wps = words.toFloat() / sec.coerceAtLeast(1L)
    val emo = text.count { it == '!' || it == '?' }
    return (2f + (wps * 4f).coerceIn(0f, 5f) + minOf(emo, 3)).toInt().coerceIn(1, 10)
}

fun thumbOf(ctx: android.content.Context, uri: Uri, ms: Long): ImageBitmap? {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(ctx, uri)
        r.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 192, 108)?.asImageBitmap()
    } catch (e: Exception) {
        null
    } finally {
        r.release()
    }
}

@Composable
fun Thumb(uri: Uri, ms: Long) {
    val ctx = LocalContext.current
    var bmp by remember(uri, ms) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(uri, ms) { bmp = withContext(Dispatchers.IO) { thumbOf(ctx, uri, ms) } }
    Box(Modifier.size(96.dp, 54.dp).clip(RoundedCornerShape(10.dp)).background(S2)) {
        val b = bmp
        if (b != null) Image(b, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

// ---------- экраны
@Composable
fun VideoScreen(p: Project, next: () -> Unit) {
    val ctx = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
            }
            p.uri = uri
            p.name = fileDisplayName(ctx, uri, "видео")
            saveLastVideo(ctx, uri, p.name)
            p.durMs = readDuration(ctx, uri)
            p.status = ""
            loadTranscript(ctx, p, uri)
            loadSynopsis(ctx, p, uri)
            beginScan(ctx, p, uri)
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Title("Серия в клипы для TikTok", "Выбери видео. Дальше субтитры и нарезка.")
        IdeasCard(p)
        Spacer(Modifier.height(14.dp))
        TopicCard(p)
        Spacer(Modifier.height(14.dp))
        CardBox(Modifier.clickable { pick.launch(arrayOf("video/*")) }) {
            Text(if (p.uri == null) "Выбрать видео" else "Выбрать другое видео", color = Tx, fontWeight = FontWeight.Bold)
            Text(if (p.uri == null) "Серия, фильм или любой ролик" else p.name, color = Mu, fontSize = 13.sp)
        }
        val u = p.uri
        if (u != null) {
            Spacer(Modifier.height(14.dp))
            Preview(u)
            Spacer(Modifier.height(8.dp))
            Text(
                if (p.durMs > 0) "Длительность: ${fmt(p.durMs)}" else "Не удалось прочитать длительность",
                color = Mu, fontSize = 13.sp
            )
            Spacer(Modifier.height(6.dp))
            ScanStatus(p)
        }
        if (p.uri == null) {
            Spacer(Modifier.height(14.dp))
            CardBox {
                Label("КАК ЭТО РАБОТАЕТ")
                Text("1. Выбери серию.\n2. На экране «Текст» распознай речь.\n3. На экране «Стиль» выбери субтитры.\n4. На экране «Клипы» посмотри клипы и сохрани.", color = Mu, fontSize = 14.sp)
            }
        }
        Spacer(Modifier.height(14.dp))
        AutoClipCard(p)
        Spacer(Modifier.height(14.dp))
        QueueCard(p)
        Spacer(Modifier.height(14.dp))
        Primary("Дальше", next)
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun TextScreen(p: Project) {
    val ctx = LocalContext.current
    var editing by remember { mutableStateOf<Seg?>(null) }
    var draft by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        if (!p.modelChecked) {
            p.modelReady = java.io.File(ctx.filesDir, "model.bin").length() > 30_000_000L
            p.modelChecked = true
        }
    }
    val pickModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) importModel(ctx, p, uri)
    }
    val pickSrt = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) importSrt(ctx, p, uri)
    }
    val busy = p.transcribing || p.aiBusy
    val hasKey = p.groqKey.isNotBlank()
    val tr by animateFloatAsState(p.trProgress, animationSpec = tween(300), label = "tr")
    LazyColumn(Modifier.fillMaxSize()) {
        item { Title("Текст и субтитры", "Распознанная речь серии. Нажми на фразу, чтобы исправить.") }
        item { if (p.segs.isNotEmpty()) { TranslateCard(p); Spacer(Modifier.height(14.dp)) } }
        item {
            CardBox {
                when {
                    p.uri == null -> Text("Сначала выбери видео на первом экране.", color = Mu)
                    busy -> {
                        Text(if (p.aiBusy) p.aiStatus else "${p.trStatus} ${(p.trProgress * 100).toInt()}%", color = Mu)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { tr },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(9.dp)),
                            color = Ac, trackColor = S2
                        )
                        val eta = etaText(p.trProgress)
                        if (eta.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(eta, color = Mu, fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("Экран можно выключить, прогресс виден в уведомлении. Но с открытым Клипером работа идёт быстрее.", color = Mu, fontSize = 12.sp)
                        Spacer(Modifier.height(8.dp))
                        Chip("Отменить", false) { p.trJob?.cancel() }
                    }
                    else -> {
                        val msg = if (p.aiStatus.isNotEmpty()) p.aiStatus else p.trStatus
                        if (p.segs.isNotEmpty()) Text("Фраз: ${p.segs.size}", color = Tx, fontWeight = FontWeight.Bold)
                        if (p.segs.isNotEmpty()) Text(coverageText(p), color = Mu, fontSize = 12.sp)
                        if (p.segs.isNotEmpty() || p.hidden.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Text("Субтитры только для основного голоса", color = Tx, fontSize = 14.sp)
                            Spacer(Modifier.height(6.dp))
                            Segmented(listOf("Да", "Нет"), if (p.mainOnly) 0 else 1) {
                                p.mainOnly = it == 0
                                applyMainFilter(ctx, p)
                            }
                            if (p.hidden.isNotEmpty()) {
                                Text("Скрыто фраз чужих голосов: ${p.hidden.size}", color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                            }
                        }
                        if (msg.isNotEmpty()) Text(msg, color = if (msg.startsWith("Ошибка")) Err else Mu, fontSize = 12.sp)
                        Spacer(Modifier.height(10.dp))
                        if (hasKey && p.segs.isEmpty()) {
                            Primary("Распознать через ИИ") {
                                p.aiBusy = true
                                p.aiStatus = "Начинаю…"
                                p.trProgress = 0f
                                startWork(ctx, "cloud")
                            }
                        } else if (hasKey) {
                            Secondary("Исправить текст ИИ") {
                                p.aiBusy = true
                                p.aiStatus = "Начинаю…"
                                p.trProgress = 0f
                                startWork(ctx, "correct")
                            }
                            Spacer(Modifier.height(8.dp))
                            Secondary("Распознать заново") {
                                p.aiBusy = true
                                p.aiStatus = "Начинаю…"
                                p.trProgress = 0f
                                startWork(ctx, "cloud")
                            }
                        } else {
                            Text("Для точного распознавания добавь ключ Groq в настройках (значок сверху).", color = Mu, fontSize = 14.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        item {
            if (p.segs.isNotEmpty() && hasKey) {
                CardBox {
                    Label("Сюжет серии")
                    if (p.synopsis.isNotBlank()) {
                        RawText(p.synopsis, color = Mu, fontSize = 13.sp, maxLines = 8, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(8.dp))
                    } else {
                        Text("ИИ прочитает всю серию и запомнит сюжет и героев. После этого оценка клипов, монтаж и исправление текста получаются точнее.", color = Mu, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                    }
                    if (!busy) {
                        Secondary(if (p.synopsis.isBlank()) "Разобрать сюжет" else "Разобрать заново") {
                            p.aiBusy = true
                            p.aiStatus = "Начинаю…"
                            p.trProgress = 0f
                            startWork(ctx, "understand")
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
        item {
            if (p.uri != null && !busy) {
                CardBox {
                    Label("ДРУГИЕ СПОСОБЫ")
                    Text("Готовые субтитры (.srt), например из Termux, или распознавание на телефоне без интернета (медленно).", color = Mu, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    Secondary("Выбрать файл .srt") { pickSrt.launch(arrayOf("*/*")) }
                    if (p.segs.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        if (!p.modelReady) {
                            if (p.modelStatus.isNotEmpty()) Text(p.modelStatus, color = Ac2, fontSize = 13.sp)
                            Secondary("Выбрать файл модели Whisper") { pickModel.launch(arrayOf("*/*")) }
                        } else {
                            Primary("Распознать на телефоне") {
                                p.transcribing = true
                                p.trProgress = 0f
                                startWork(ctx, "transcribe")
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
        items(p.segs) { s ->
            Row(
                Modifier.fillMaxWidth().clickable {
                    draft = s.text
                    editing = s
                }.padding(vertical = 10.dp)
            ) {
                Text(fmt(s.startMs), color = Mu, fontSize = 13.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(48.dp))
                RawText(s.text, color = if (s.other) Mu else Tx)
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }
    val e = editing
    if (e != null) {
        AlertDialog(
            onDismissRequest = { editing = null },
            confirmButton = {
                TextButton(onClick = {
                    e.text = draft
                    saveTranscript(ctx, p)
                    editing = null
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Отмена") } },
            text = {
                Column {
                    OutlinedTextField(value = draft, onValueChange = { draft = it }, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = {
                        if (e.other) {
                            e.other = false
                        } else {
                            e.other = true
                            if (p.mainOnly) {
                                p.segs.remove(e)
                                p.hidden.add(e)
                            }
                        }
                        saveTranscript(ctx, p)
                        editing = null
                    }) { Text(if (e.other) "Это основной голос" else "Это чужой голос, скрыть") }
                }
            }
        )
    }
}

@Composable
fun StyleScreen(p: Project, next: () -> Unit) {
    val s = p.style
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Title("Стиль субтитров", "Применяется к видео при сохранении.")
        Segmented(listOf("Контур", "Плашка", "Акцент", "Свой"), s) { p.style = it }
        Spacer(Modifier.height(18.dp))
        CardBox {
            val frameUri = p.uri
            val hasFrame = frameUri != null
            Box(
                Modifier.fillMaxWidth().height(if (hasFrame) 190.dp else 90.dp).clip(RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                // Если видео выбрано, пример рисуется на его кадре, чтобы стиль было видно в деле.
                if (frameUri != null) {
                    Frame(frameUri, p.durMs / 3L, Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.2f)))
                }
                val plate = s == 1 || (s == 3 && p.csBgOn)
                val fillColor = when (s) { 1 -> SubPinkText; 2 -> Color(0xFFFFD93D); 3 -> Color(p.csFill); else -> Tx }
                val sizeSp = 20f * (if (s == 3) p.csSize else 1f)
                Box(
                    Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = if (hasFrame) 16.dp else 0.dp),
                    contentAlignment = if (!hasFrame) Alignment.Center else when {
                        s == 3 && p.csPos == 1 -> Alignment.Center
                        s == 3 && p.csPos == 2 -> Alignment.TopCenter
                        else -> Alignment.BottomCenter
                    }
                ) {
                    if (!plate) {
                        // Контур: тот же текст, обведённый цветом контура, под основным.
                        val strokePx = with(androidx.compose.ui.platform.LocalDensity.current) { (sizeSp * 0.2f).sp.toPx() }
                        Text(
                            "Я немного вздремну",
                            color = if (s == 3) Color(p.csStroke) else Color.Black,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = sizeSp.sp,
                            style = androidx.compose.material3.LocalTextStyle.current.copy(drawStyle = Stroke(width = strokePx, join = StrokeJoin.Round))
                        )
                    }
                    Text(
                        "Я немного вздремну",
                        color = fillColor,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = sizeSp.sp,
                        modifier = if (plate) Modifier.background(if (s == 1) SubPink else Color(p.csBgColor), RoundedCornerShape(8.dp)).padding(8.dp, 2.dp) else Modifier
                    )
                }
            }
        }
        if (s == 3) {
            Spacer(Modifier.height(14.dp))
            CardBox {
                Label("СВОЙ СТИЛЬ")
                Text("Цвет текста", color = Tx, fontSize = 15.sp)
                Spacer(Modifier.height(6.dp))
                ChipRow { for (c in TEXT_COLORS) Chip(c.name, p.csFill == c.color) { p.csFill = c.color } }
                Spacer(Modifier.height(10.dp))
                Text("Цвет контура", color = Tx, fontSize = 15.sp)
                Spacer(Modifier.height(6.dp))
                ChipRow { for (c in STROKE_COLORS) Chip(c.name, p.csStroke == c.color) { p.csStroke = c.color } }
                Spacer(Modifier.height(10.dp))
                Text("Плашка под текстом", color = Tx, fontSize = 15.sp)
                Spacer(Modifier.height(6.dp))
                Segmented(listOf("Нет", "Есть"), if (p.csBgOn) 1 else 0) { p.csBgOn = it == 1 }
                if (p.csBgOn) {
                    Spacer(Modifier.height(6.dp))
                    ChipRow { for (c in PLATE_COLORS) Chip(c.name, p.csBgColor == c.color) { p.csBgColor = c.color } }
                }
                Spacer(Modifier.height(10.dp))
                Text("Размер", color = Tx, fontSize = 15.sp)
                Spacer(Modifier.height(6.dp))
                Segmented(listOf("Меньше", "Обычный", "Больше"), when { p.csSize < 0.95f -> 0; p.csSize > 1.05f -> 2; else -> 1 }) { p.csSize = floatArrayOf(0.85f, 1f, 1.2f)[it] }
                Spacer(Modifier.height(10.dp))
                Text("Положение", color = Tx, fontSize = 15.sp)
                Spacer(Modifier.height(6.dp))
                Segmented(listOf("Низ", "Центр", "Верх"), p.csPos) { p.csPos = it }
            }
            Spacer(Modifier.height(14.dp))
            MyStylesCard(p)
        }
        Spacer(Modifier.height(14.dp))
        Primary("Дальше к нарезке", next)
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun ClipsScreen(p: Project) {
    val ctx = LocalContext.current
    val clips = remember(p.durMs, p.clipSec, p.smart, p.cuts, p.segs.size) {
        if (p.durMs <= 0L) emptyList() else planClips(
            p.durMs, p.clipSec * 1000L,
            if (p.smart) p.cuts else emptyList(),
            if (p.smart) p.segs.map { it.endMs } else emptyList()
        )
    }
    LaunchedEffect(clips) {
        p.trims.clear()
        p.custom.clear()
    }
    val eff = clips.map { effRange(p, it) }
    val on = remember(clips) { mutableStateListOf<Boolean>().apply { repeat(clips.size) { add(true) } } }
    val prog by animateFloatAsState(p.progress, animationSpec = tween(300), label = "export")
    var preview by remember { mutableIntStateOf(-1) }
    val hasText = p.segs.isNotEmpty()
    val texts = remember(clips, p.segs.size) { clips.map { clipText(p, it.first, it.second) } }
    val ruleScores = remember(texts) { texts.mapIndexed { i, t -> ruleRate(t, (clips[i].second - clips[i].first) / 1000) } }
    val scores = clips.mapIndexed { i, c -> p.rates[c.first]?.score ?: ruleScores[i] }
    val top = if (hasText) scores.withIndex().sortedByDescending { it.value }.take(3).map { it.index }.toSet() else emptySet()
    if (preview in clips.indices) {
        val pi = preview
        ClipPreview(p, clips[pi], pi, clips.size, on.getOrElse(pi) { true }, { on[pi] = !on[pi] }, { preview = -1 })
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Title(
            "Нарезка",
            if (clips.isEmpty()) "Сначала выбери видео на первом экране." else "${clips.size} клипов, примерно по ${p.clipSec} секунд."
        )
        if (clips.isNotEmpty()) {
            CardBox {
                Label("ПАРАМЕТРЫ")
                Text("Длина клипа", color = Tx, fontSize = 15.sp)
                Spacer(Modifier.height(6.dp))
                Segmented(listOf("30 с", "45 с", "60 с"), listOf(30, 45, 60).indexOf(p.clipSec)) { if (!p.busy) p.clipSec = listOf(30, 45, 60)[it] }
                Spacer(Modifier.height(12.dp))
                Text("Кадр", color = Tx, fontSize = 15.sp)
                Spacer(Modifier.height(6.dp))
                Segmented(listOf("С полями", "Заполнить"), if (p.cropFill) 1 else 0) { if (!p.busy) p.cropFill = it == 1 }
                Spacer(Modifier.height(8.dp))
                ToggleRow("Резать по сценам и фразам", p.smart) { if (!p.busy) p.smart = it }
                if (p.smart) ScanStatus(p)
                if (hasText) ToggleRow("Субтитры на видео", p.burnSubs) { if (!p.busy) p.burnSubs = it }
                ToggleRow("Номер части", p.partLabel) { if (!p.busy) p.partLabel = it }
            }
            if (hasText) {
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("ЧТО ЗАЛИТЬ В TIKTOK")
                    Text(
                        "Лучшие: " + top.sorted().joinToString(", ") { "клип ${it + 1}" } + (if (p.rates.isEmpty()) " (оценка по правилам)" else ""),
                        color = Ac2, fontSize = 14.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    when {
                        p.aiBusy -> Text(p.aiStatus, color = Mu, fontSize = 13.sp)
                        p.groqKey.isNotBlank() -> Primary("ИИ: оценить клипы") {
                            p.rateTargets = clips
                            p.aiBusy = true
                            p.aiStatus = "Начинаю…"
                            startWork(ctx, "rate")
                        }
                        else -> Text("Добавь ключ Groq в настройках: ИИ оценит клипы и придумает заголовки.", color = Mu, fontSize = 13.sp)
                    }
                    if (p.aiStatus.startsWith("Ошибка") && !p.aiBusy) {
                        Spacer(Modifier.height(6.dp))
                        Text(p.aiStatus, color = Err, fontSize = 13.sp)
                    }
                }
            }
            if (hasText && p.groqKey.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                CardBox {
                    Label("ИИ-МОНТАЖ")
                    Segmented(listOf("Лучшие моменты", "Пересказ сюжета"), p.montageMode) {
                        if (!p.busy && !p.aiBusy) {
                            p.montageMode = it
                            p.montageSec = if (it == 1) 90 else 45
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (p.montageMode == 1) "ИИ выберет ключевые реплики по всему эпизоду и склеит связный пересказ, понятный тому, кто не видел серию. Лучше всего для видео до 30 минут."
                        else "ИИ выберет лучшие моменты и соберёт один ролик с субтитрами и заголовком.",
                        color = Mu, fontSize = 13.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    val montageOpts = if (p.montageMode == 1) listOf(60, 90, 120) else listOf(30, 45, 60)
                    Segmented(montageOpts.map { "$it с" }, montageOpts.indexOf(p.montageSec)) { if (!p.busy && !p.aiBusy) p.montageSec = montageOpts[it] }
                    Spacer(Modifier.height(10.dp))
                    Primary(if (p.aiBusy || p.busy) "Идёт работа…" else "Собрать ролик") {
                        if (!p.busy && !p.aiBusy) {
                            p.rateTargets = clips
                            p.aiBusy = true
                            p.aiStatus = "Начинаю…"
                            startWork(ctx, "montage")
                        }
                    }
                    if (p.aiBusy) {
                        Spacer(Modifier.height(6.dp))
                        Text(p.aiStatus, color = Mu, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        Chip("Отменить", false) { p.trJob?.cancel() }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            var sortMode by remember { mutableIntStateOf(0) }
            ChipRow {
                Chip("По порядку", sortMode == 0) { sortMode = 0 }
                Chip("По оценке", sortMode == 1) { sortMode = 1 }
                Chip("По длине", sortMode == 2) { sortMode = 2 }
            }
            Spacer(Modifier.height(6.dp))
            val order = when (sortMode) {
                1 -> clips.indices.sortedByDescending { p.rates[clips[it].first]?.score ?: 0 }
                2 -> clips.indices.sortedByDescending { eff[it].second - eff[it].first }
                else -> clips.indices.toList()
            }
            ChipRow {
                Chip("Выбрать все", on.all { it }) { for (k in on.indices) on[k] = true }
                Chip("Снять все", on.none { it }) { for (k in on.indices) on[k] = false }
                if (hasText) Chip("Только топ", top.isNotEmpty() && on.indices.all { (it in top) == on[it] }) { for (k in on.indices) on[k] = k in top }
            }
            Spacer(Modifier.height(10.dp))
            for (i in order) {
                val c = clips[i]
                val e = eff[i]
                val rate = p.rates[c.first]
                Reveal(i) {
                    Column {
                        CardBox(Modifier.clickable { on[i] = !on[i] }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                p.uri?.let { u ->
                                    Box(Modifier.clickable { preview = i }, contentAlignment = Alignment.Center) {
                                        Thumb(u, e.first)
                                        PlayBadge()
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "Клип ${i + 1} · ${fmt(e.first)}–${fmt(e.second)} · ${(e.second - e.first) / 1000} с",
                                        color = Tx, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                                    )
                                    if (hasText) {
                                        Text(texts[i], color = Mu, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                CheckDot(on[i])
                            }
                            if (hasText) {
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (i in top) {
                                        TopBadge()
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    val why = if (rate == null) "по правилам" else rate.why
                                    Text(
                                        "Оценка ${scores[i]}/10" + (if (why.isNotBlank()) " · $why" else ""),
                                        color = if (i in top) Ac else Mu, fontSize = 13.sp,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (rate != null && rate.title.isNotBlank()) Text("Заголовок: ${rate.title}", color = Ac2, fontSize = 13.sp)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            val waiting = p.smart && p.scanning
            Primary(
                when {
                    p.busy -> "Идёт сохранение…"
                    waiting -> "Анализ сцен…"
                    else -> "Сохранить клипы: ${on.count { it }}"
                }
            ) {
                if (!p.busy && !waiting && on.any { it }) {
                    p.busy = true
                    p.progress = 0f
                    val sel = on.indices.filter { on[it] }
                    p.pending = sel.map { effRange(p, clips[it]) }
                    p.rangeInfo.clear()
                    for (k in sel.indices) {
                        p.rangeInfo[p.pending[k].first] = RangeInfo(p.custom[clips[sel[k]].first], p.rates[clips[sel[k]].first]?.title ?: "")
                    }
                    startWork(ctx, "export")
                }
            }
            Spacer(Modifier.height(8.dp))
            Secondary("Открыть в редакторе") {
                val picked = on.indices.filter { on[it] }
                if (picked.isNotEmpty()) {
                    p.edit.clear()
                    for (k in picked) {
                        val er = effRange(p, clips[k])
                        p.edit.add(newSeg(p, er.first, er.second))
                    }
                }
                if (p.edit.isNotEmpty()) p.showEditor = true else p.status = "Отметь клипы, которые нужно смонтировать."
            }
            if (p.busy || p.progress > 0f) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { prog },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(9.dp)),
                    color = Ac2,
                    trackColor = S1
                )
                val eta = etaText(p.progress)
                if (eta.isNotEmpty()) Text(eta, color = Mu, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            }
            if (p.status.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text(p.status, color = if (p.status.startsWith("Ошибка")) Err else Ac2)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun ClipPreview(
    p: Project, c: Pair<Long, Long>, index: Int, total: Int,
    selected: Boolean, onToggle: () -> Unit, onClose: () -> Unit
) {
    val ctx = LocalContext.current
    val uri = p.uri ?: return
    val r = effRange(p, c)
    val from = r.first
    val to = r.second
    var editor by remember { mutableStateOf(false) }
    var captionOpen by remember { mutableStateOf(false) }
    val player = remember(uri, from, to) {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(
                MediaItem.Builder().setUri(uri)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(from).setEndPositionMs(to).build()
                    ).build()
            )
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    var pos by remember(player) { mutableLongStateOf(0L) }
    LaunchedEffect(player) {
        while (true) {
            pos = player.currentPosition
            delay(80)
        }
    }
    val subs = remember(from, to, p.segs.size) { buildSubs(p.segs, from, to) }
    val t = from + pos
    val cur = if (p.burnSubs) subs.firstOrNull { t >= it.first && t < it.second }?.third else null
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxHeight().aspectRatio(9f / 16f)) {
                AndroidView(
                    factory = { c ->
                        PlayerView(c).apply {
                            this.player = player
                            useController = false
                            resizeMode = if (p.cropFill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.weight(0.12f))
                    if (p.partLabel && total > 1) {
                        Text(
                            "Часть ${index + 1}/$total", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                            style = TextStyle(shadow = Shadow(Color.Black, Offset.Zero, 8f))
                        )
                    }
                    Spacer(Modifier.weight(0.56f))
                    if (cur != null) {
                        Text(
                            cur,
                            color = when (p.style) { 1 -> SubPinkText; 2 -> Color(0xFFFFD93D); else -> Color.White },
                            fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center,
                            style = TextStyle(shadow = if (p.style == 1) Shadow() else Shadow(Color.Black, Offset.Zero, 8f)),
                            modifier = Modifier.padding(horizontal = 24.dp).then(
                                if (p.style == 1) Modifier.background(SubPink, RoundedCornerShape(8.dp)).padding(8.dp, 2.dp) else Modifier
                            )
                        )
                    }
                    Spacer(Modifier.weight(0.32f))
                }
                IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Закрыть", tint = Color.White)
                }
                Column(Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                    if (editor) ClipCustomDialog(p, c) { editor = false }
                    if (captionOpen) CaptionDialog(p, c) { captionOpen = false }
                    Text(
                        "Начало ${fmt(from)} · конец ${fmt(to)} · ${(to - from) / 1000} с",
                        color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        style = TextStyle(shadow = Shadow(Color.Black, Offset.Zero, 8f))
                    )
                    Spacer(Modifier.height(6.dp))
                    ChipRow {
                        Chip("Начало −1 с", false) { trimBy(p, c, -1000L, 0L) }
                        Chip("Начало +1 с", false) { trimBy(p, c, 1000L, 0L) }
                        Chip("Конец −1 с", false) { trimBy(p, c, 0L, -1000L) }
                        Chip("Конец +1 с", false) { trimBy(p, c, 0L, 1000L) }
                        if (p.trims[c.first] != null) Chip("Сбросить", false) { p.trims.remove(c.first) }
                        Chip("Настроить клип", false) { editor = true }
                        Chip("Описание", false) { captionOpen = true }
                    }
                    Spacer(Modifier.height(8.dp))
                    Primary(if (selected) "Убрать из списка" else "Вернуть в список", onToggle)
                }
            }
        }
    }
}
