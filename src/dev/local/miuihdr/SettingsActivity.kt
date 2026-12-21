@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
package dev.local.miuihdr

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import android.view.WindowInsets as PlatformInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.rememberDynamicColorScheme
import dev.local.miuihdr.theme.Shapes as HdrShapes
import dev.local.miuihdr.theme.Typography as HdrTypography
import kotlinx.coroutines.*
import java.util.Locale
import java.util.concurrent.TimeUnit

@Composable internal fun ComponentActivity.HdrTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val system = if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
    // SukiSU MaterialTheme.kt / ThemeExt.kt: dynamic seed, TonalSpot, 2025 spec,
    // expressive motion and the same Shape.kt / Type.kt definitions.
    val colors = rememberDynamicColorScheme(seedColor = system.primary, isDark = dark,
        style = PaletteStyle.TonalSpot, specVersion = ColorSpec.SpecVersion.SPEC_2025)
    SideEffect { WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark
    } }
    MaterialExpressiveTheme(colorScheme = colors, motionScheme = MotionScheme.expressive(),
        shapes = HdrShapes, typography = HdrTypography, content = content)
}

/** UI framework: Google / AndroidX Jetpack Compose Material 3 Expressive. */
class SettingsActivity : ComponentActivity() {
    private var page by mutableIntStateOf(0)
    private var aboutReturn by mutableIntStateOf(0)
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        page = saved?.getInt("page") ?: intent.getIntExtra("page", 0)
        aboutReturn = saved?.getInt("about_return") ?: 0
        MountJob.restore(applicationContext)
        setContent { HdrTheme { CompositionLocalProvider(LocalModules provides rememberModules()) { ModuleUi() } } }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); if (intent.hasExtra("page")) page = intent.getIntExtra("page", 0) }
    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("page", page); out.putInt("about_return", aboutReturn) }

    @Composable private fun ModuleUi() {
        var full by rememberSaveable { mutableStateOf(false) }
        fun back() { if (full) full = false else page = when (page) { 5 -> aboutReturn; else -> 0 } }
        BackHandler(page != 0 || full) { back() }
        Surface(Modifier.fillMaxSize(), color = if (full) Color.Black else MaterialTheme.colorScheme.surfaceContainer) {
            Box(Modifier.fillMaxSize()) {
                AnimatedContent(targetState = page, transitionSpec = {
                    val from = mainTabs.indexOfFirst { it.page == initialState }
                    val to = mainTabs.indexOfFirst { it.page == targetState }
                    val forward = if (from >= 0 && to >= 0) to > from else targetState > initialState
                    val direction = if (forward) 1 else -1
                    (slideInHorizontally { direction * it / 5 } + fadeIn()) togetherWith
                        (slideOutHorizontally { -direction * it / 5 } + fadeOut())
                }, label = "manager_page") { destination ->
                    when (destination) {
                        1 -> TestPage(full, { full = it })
                        2 -> SettingsPage()
                        3 -> ManagerInstall(onBack = { back() }, onInstall = { uri -> MountJob.start(applicationContext,uri); page = 4 })
                        4 -> ManagerFlash(onBack = { back() })
                        5 -> ManagerAbout(onBack = { back() })
                        6 -> RecorderSettingsPage()
                        else -> ManagerHome(onModuleInstall = { audio -> MountJob.start(applicationContext, null, audio); page = 4 }, onInstall = { page = if(MountJob.busy) 4 else 3 }, onTest = { page = 1 },
                            onSettings = { page = 2 }, onAbout = { aboutReturn = 0; page = 5 }, onLog = { page = 4 })
                    }
                }
                if (!full && mainTabs.any { it.page == page }) FloatingNavigation(page, { page = it }, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
    @Composable private fun PageColumn(title: String, content: @Composable ColumnScope.() -> Unit) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding()
            .padding(horizontal = 16.dp).padding(top = 34.dp, bottom = 112.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(title, fontSize = 36.sp, lineHeight = 44.sp, fontWeight = FontWeight.Normal,
                modifier = Modifier.padding(bottom = 8.dp))
            content()
        }
    }
    @Composable private fun SettingsPage() {
        PageColumn(appText(R.string.ui_settings_2)) {
            val unlocked = LocalModules.current.active(ModuleCatalog.HDR)
            ModuleNotice(ModuleCatalog.HDR)
            LanguageSetting()
            key(unlocked) {
                Column(Modifier.alpha(if (unlocked) 1f else 0.45f),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SectionTitle(appText(R.string.ui_preview))
                    Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
                        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                            EffectSwitch(appText(R.string.ui_glow_border), appText(R.string.ui_show_an_animated_glow_around_the), "glow")
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            EffectSwitch(appText(R.string.ui_hdr_glow), appText(R.string.ui_match_the_border_brightness_to_hdr), "hdr_glow")
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            EffectSwitch(appText(R.string.ui_hdr_badge), appText(R.string.ui_mark_hdr_thumbnails), "badge")
                        }
                    }
                    Text(appText(R.string.ui_the_border_and_badge_appear_only), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
                    CaptureRatioSettings(unlocked)
                    SectionTitle(appText(R.string.ui_hdr_image_quality))
                    Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
                        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                            EffectSwitch(appText(R.string.ui_full_resolution_gain_map_experimental), appText(R.string.ui_save_the_gain_map_at_the), "pixel_precision", false)
                        }
                    }
                    Text(appText(R.string.ui_applies_to_the_next_screenshot_files), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
                    SectionTitle(appText(R.string.ui_hdr_compatibility))
                    HdrCaptureSettingsCard(unlocked)
                }
            }
            TextButton(onClick = { aboutReturn = 2; page = 5 }) { Icon(Icons.Default.Info, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(appText(R.string.ui_about_mi_capture_plus)) }
        }
    }
    @Composable private fun SectionTitle(title: String) { Text(title, style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 12.dp)) }
    @Composable private fun EffectSwitch(title: String, desc: String, key: String, defaultValue: Boolean = true) {
        val prefs = getSharedPreferences("ui_options", MODE_PRIVATE)
        var checked by remember { mutableStateOf(prefs.getBoolean(key, defaultValue)) }
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(title, style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(4.dp)); Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Switch(checked = checked, enabled = LocalModules.current.active(ModuleCatalog.HDR), onCheckedChange = { if (prefs.edit().putBoolean(key, it).commit()) checked = it },
                thumbContent = if (checked) { { Icon(Icons.Default.Check, null, Modifier.size(SwitchDefaults.IconSize)) } } else null)
        }
    }
    @Composable private fun TestPage(full: Boolean, setFull: (Boolean) -> Unit) {
        val unlocked = LocalModules.current.active(ModuleCatalog.HDR)
        LaunchedEffect(unlocked) { if (!unlocked && full) setFull(false) }
        var source by rememberSaveable { mutableIntStateOf(0) }
        var mode by rememberSaveable { mutableIntStateOf(1) }
        var report by remember { mutableStateOf<String?>(null) }
        var loadingError by remember { mutableStateOf<String?>(null) }
        var inspecting by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        val images by produceState<Array<Bitmap>?>(null, unlocked) {
            if (!unlocked) { value = null; return@produceState }
            try { value = withContext(Dispatchers.IO) { HdrTestAssets.load(this@SettingsActivity) } }
            catch (e: Exception) { loadingError = e.message }
        }
        val hdr = images?.get(if (source == 0) 0 else 2)
        val sdr = images?.get(if (source == 0) 1 else 3)
        val ratio = hdr?.gainmap?.displayRatioForFullHdr ?: 1f
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (unlocked && uri != null) scope.launch {
            inspecting = true
            report = withContext(Dispatchers.IO) { try { HdrTestAssets.inspect(this@SettingsActivity, uri) } catch (e: Exception) { appText(R.string.ui_couldn_t_inspect_the_image_1, e.message) } }
            inspecting = false
        } }
        DisposableEffect(mode, ratio, unlocked) {
            if (unlocked) {
            window.colorMode = if (mode == 0) ActivityInfo.COLOR_MODE_DEFAULT else ActivityInfo.COLOR_MODE_HDR
            if (android.os.Build.VERSION.SDK_INT >= 35) window.setDesiredHdrHeadroom(if (mode == 0) 1f else ratio)
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            onDispose { window.colorMode = ActivityInfo.COLOR_MODE_DEFAULT; if (android.os.Build.VERSION.SDK_INT >= 35) window.setDesiredHdrHeadroom(1f); window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }
        DisposableEffect(full) {
            if (full) { window.insetsController?.apply { systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; hide(PlatformInsets.Type.systemBars()) } }
            else window.insetsController?.show(PlatformInsets.Type.systemBars())
            onDispose { window.insetsController?.show(PlatformInsets.Type.systemBars()) }
        }
        Column(Modifier.fillMaxSize().then(if (full) Modifier.background(Color.Black) else Modifier.statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 22.dp, bottom = 106.dp)), verticalArrangement = Arrangement.spacedBy(if (full) 0.dp else 10.dp)) {
            if (!full) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(appText(R.string.ui_hdr_test), style = MaterialTheme.typography.headlineLarge)
                    IconButton(enabled = unlocked, onClick = { report = appText(R.string.ui_clouds_and_sunlight_mishaal_rahman_cc) }) { Icon(Icons.Default.Info, appText(R.string.ui_image_credits)) }
                }
                ModuleNotice(ModuleCatalog.HDR)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf(appText(R.string.ui_sunlight), appText(R.string.ui_brightness_steps)).forEachIndexed { i, text -> SegmentedButton(enabled = unlocked, selected = source == i, onClick = { source = i }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(text) } }
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("SDR", "HDR", appText(R.string.ui_compare)).forEachIndexed { i, text -> SegmentedButton(enabled = unlocked, selected = mode == i, onClick = { mode = i }, shape = SegmentedButtonDefaults.itemShape(i, 3)) { Text(text) } }
                }
            }
            Box(Modifier.fillMaxWidth().then(if (full) Modifier.weight(1f) else Modifier), contentAlignment = Alignment.Center) {
                if (!unlocked) {
                    Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).alpha(.45f), contentAlignment = Alignment.Center) {
                        Text(appText(R.string.test_locked))
                    }
                } else if (hdr == null) {
                    Surface(Modifier.fillMaxWidth().aspectRatio(4f / 3f), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                        Box(contentAlignment = Alignment.Center) { if (loadingError != null) Text(appText(R.string.ui_couldn_t_load_images_1_s, loadingError)) else CircularProgressIndicator() }
                    }
                } else if (mode == 2) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PreviewUnit("SDR", sdr!!, source == 0, full, Modifier.weight(1f)) { setFull(!full) }
                        PreviewUnit("HDR", hdr, source == 0, full, Modifier.weight(1f)) { setFull(!full) }
                    }
                } else PreviewUnit(if (mode == 0) "SDR" else "HDR", if (mode == 0) sdr!! else hdr,
                    false, full, Modifier.fillMaxWidth()) { setFull(!full) }
            }
            if (!full) {
                if (unlocked) Text(if (mode == 0) appText(R.string.ui_sdr_base_image) else if (mode == 2) appText(R.string.ui_same_area_sdr_on_the_left) else String.format(Locale.ROOT, appText(R.string.ui_hdr_maximum_gain_2f), ratio), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(appText(R.string.ui_tap_to_expand_take_a_screenshot), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(onClick = { setFull(true) }, modifier = Modifier.weight(1f), enabled = unlocked) { Icon(Icons.Default.Fullscreen, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(appText(R.string.ui_full_screen)) }
                    Button(onClick = { picker.launch(arrayOf("image/*")) }, enabled = unlocked && !inspecting, modifier = Modifier.weight(1f)) { Text(if (inspecting) appText(R.string.ui_checking) else appText(R.string.ui_check_image)) }
                }
            }
        }
        if (unlocked && report != null) WindowBlurDialog(appText(R.string.ui_hdr_test), report!!, appText(R.string.ui_done)) { report = null }
    }
}

/** An image-sized preview unit. Comparison units use identical highlight crops. */
@Composable private fun PreviewUnit(label: String, image: Bitmap, focus: Boolean, full: Boolean, modifier: Modifier, click: () -> Unit) {
    val crop = remember(image, focus) {
        if (focus) android.graphics.Rect((image.width * .28f).toInt(), (image.height * .06f).toInt(),
            (image.width * .48f).toInt(), (image.height * .54f).toInt())
        else android.graphics.Rect(0, 0, image.width, image.height)
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge,
            color = if (full) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp))
        AndroidView(factory = { HdrPreview(it) }, update = { v ->
            v.bitmap = image; v.sourceRect = crop; v.contentDescription = appText(R.string.ui_1_s_preview_tap_to_toggle, label)
            v.setOnClickListener { click() }; v.invalidate()
        }, modifier = Modifier.fillMaxWidth().aspectRatio(crop.width().toFloat() / crop.height()).clip(RoundedCornerShape(24.dp)))
    }
}

private class HdrPreview(context: android.content.Context) : View(context) {
    var bitmap: Bitmap? = null
    var sourceRect: android.graphics.Rect? = null
    private val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)
    override fun onDraw(c: AndroidCanvas) {
        val image = bitmap ?: return
        c.drawBitmap(image, sourceRect, RectF(0f, 0f, width.toFloat(), height.toFloat()), paint)
    }
}

// Keep existing intent IDs for shortcuts and restored activity state.
private data class MainTab(val page: Int, val name: String, val icon: ImageVector)
private val mainTabs get() = listOf(
    MainTab(0, appText(R.string.ui_home), Icons.Default.Home),
    MainTab(1, appText(R.string.ui_test), Icons.Default.Image),
    MainTab(6, appText(R.string.ui_record), Icons.Default.Videocam),
    MainTab(2, appText(R.string.ui_settings_2), Icons.Default.Settings)
)

/** Adapted from SukiSU Nova BottomBarMaterial.kt, GPL-3.0, df84920b. */
@Composable private fun FloatingNavigation(selected: Int, select: (Int) -> Unit, modifier: Modifier) {
    Box(modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center) {
        Surface(Modifier.widthIn(max = 480.dp), shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest, shadowElevation = 6.dp) {
            Row(Modifier.fillMaxWidth().padding(6.dp).selectableGroup(),
                verticalAlignment = Alignment.CenterVertically) {
                mainTabs.forEach { tab ->
                    val active = selected == tab.page
                    val bg by animateColorAsState(if (active) MaterialTheme.colorScheme.primary
                        else Color.Transparent, label = "nav_bg")
                    val fg by animateColorAsState(if (active) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurfaceVariant, label = "nav_fg")
                    Column(Modifier.weight(1f).heightIn(min = 56.dp).clip(CircleShape).background(bg)
                        .selectable(selected = active, role = Role.Tab, onClick = { select(tab.page) })
                        .padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                        Icon(tab.icon, null, Modifier.size(22.dp), tint = fg)
                        Text(tab.name, color = fg, style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                    }
                }
            }
        }
    }
}
