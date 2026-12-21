package dev.local.miuihdr

import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

/** The flash target is a separate window-centred View owned by SyncActivity.
 * Only the counter changes here during playback, never the marker's timing. */
internal class CalibrationUi(private val activity: SyncActivity) {
    private sealed interface Step {
        data object Intro : Step
        data class Adjust(val key: String, val base: Int, val delay: Int) : Step
        data object Playing : Step
        data class Select(val key: String, val importing: Boolean) : Step
        data object Analyzing : Step
        data class Review(val key: String, val fit: SyncFit.Estimate) : Step
    }

    private var step by mutableStateOf<Step>(Step.Intro)
    private var warning by mutableStateOf("")
    private var count by mutableIntStateOf(0)

    fun attach() {
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        activity.setContent {
            activity.HdrTheme {
                val current = step
                if (current == Step.Playing) {
                    BackHandler { activity.cancelTest() }
                    Playback(count, activity::cancelTest)
                } else {
                    key(current) {
                        val back = { if (current is Step.Adjust) intro("") else activity.finish() }
                        BackHandler(enabled = current is Step.Adjust) { back() }
                        ManagerScaffold(appText(R.string.ui_custom_sync), onBack = back) {
                            when (current) {
                                Step.Intro -> Preparation()
                                is Step.Adjust -> {
                                    var delay by rememberSaveable { mutableIntStateOf(current.delay) }
                                    Banner(profileLabel(current.key), shift(SyncFit.effectiveUs(current.base, delay)), appText(R.string.ui_final_adjustment))
                                    DelayWheel(current.base, delay) { delay = it }
                                    Notice(warning)
                                    MainAction(appText(R.string.ui_save_adjustment), Icons.Default.Check) {
                                        activity.adjust(current.key, current.base, delay)
                                    }
                                }
                                is Step.Select -> ClipPicker(current)
                                Step.Analyzing -> Analysis()
                                is Step.Review -> Review(current)
                                Step.Playing -> Unit
                            }
                        }
                    }
                }
            }
        }
    }

    fun intro(message: String) { warning = message; step = Step.Intro }
    fun playing() { warning = ""; count = 0; step = Step.Playing }
    fun progress(value: Int) { count = value }
    fun selectClip(key: String, importing: Boolean) { warning = ""; step = Step.Select(key, importing) }
    fun analyzing() { warning = ""; step = Step.Analyzing }
    fun result(key: String, fit: SyncFit.Estimate) { warning = ""; step = Step.Review(key, fit) }
    fun error(message: String) { warning = message }

    @Composable
    private fun Preparation() {
        val options = remember { RecorderCommunication.current() }
        val backend = options.getString("backend", "gles")
        val table = options.getString(SyncFit.TABLE, "")
        val keys = remember(table, backend) {
            table.split(',').map { it.substringBefore('=') }.filter {
                it.startsWith("$backend.") && SyncFit.keyOk(it) && SyncFit.find(table, it) != Int.MIN_VALUE
            }
        }
        var choose by remember { mutableStateOf(false) }
        if (keys.isNotEmpty()) {
            Panel {
                Text(appText(R.string.ui_fine_tune_saved_calibration), style = MaterialTheme.typography.titleLarge)
                keys.forEach { entry ->
                    val base = SyncFit.baseUs(table, entry)
                    val delay = SyncFit.delayMs(table, entry)
                    Surface(onClick = {
                        warning = ""
                        step = Step.Adjust(entry, base, delay)
                    }, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                val tag = if (keys.count { profileLabel(it) == profileLabel(entry) } > 1)
                                    " · " + entry.split('.')[2].takeLast(4) else ""
                                Text(profileLabel(entry) + tag, style = MaterialTheme.typography.titleMedium)
                                Text(shift(SyncFit.find(table,entry)) + if (delay == 0) "" else appText(R.string.ui_adjustment_1_s_2_s_ms, if (delay > 0) "+" else "", delay),
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                            Icon(Icons.Default.Tune, appText(R.string.ui_adjust_delay), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
        Banner(RecorderOptions.label(backend), appText(R.string.ui_record_a_calibration_clip), appText(R.string.ui_about_15_seconds_10_tones))
        Panel {
            GuideRow(1, appText(R.string.ui_select_device_audio_or_microphone_only))
            GuideRow(2, appText(R.string.ui_start_screen_recording_in_control_center))
            GuideRow(3, appText(R.string.ui_return_here_and_tap_play_tones))
        }
        Notice(warning)
        MainAction(appText(R.string.ui_play_tones), Icons.Default.PlayArrow, activity::play)
        if (keys.isNotEmpty()) {
            TextButton(onClick = { choose = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.VideoLibrary, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(appText(R.string.ui_import_calibration_clip))
            }
        }
        if (choose) {
            var selected by remember { mutableStateOf(keys.first()) }
            WindowBlurDialog(title = appText(R.string.ui_import_calibration_clip), text = appText(R.string.ui_match_the_recording_mode_frame_rate),
                confirmText = appText(R.string.ui_next), dismissText = appText(R.string.ui_cancel), content = {
                    Column(Modifier.selectableGroup()) {
                        keys.forEach { entry ->
                            Row(Modifier.fillMaxWidth().selectable(selected = selected == entry,
                                role = Role.RadioButton, onClick = { selected = entry }).padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = selected == entry, onClick = null)
                                Column(Modifier.padding(start = 12.dp)) {
                                    Text(profileLabel(entry), style = MaterialTheme.typography.titleMedium)
                                    Text(appText(R.string.ui_current_settings) + shift(SyncFit.find(table, entry)), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }) { confirmed ->
                choose = false
                if (confirmed) activity.importClip(selected)
            }
        }
    }

    @Composable
    private fun ClipPicker(current: Step.Select) {
        Banner(profileLabel(current.key), if (current.importing) appText(R.string.ui_import_calibration_clip) else appText(R.string.ui_tones_finished),
            if (current.importing) appText(R.string.ui_measure_sync_in_an_existing_clip) else appText(R.string.ui_stop_screen_recording_now))
        Panel {
            if (current.importing) {
                Text(appText(R.string.ui_choose_a_clip_made_before_calibration))
            } else {
                GuideRow(1, appText(R.string.ui_stop_recording_in_control_center))
                GuideRow(2, appText(R.string.ui_wait_for_the_video_to_save))
            }
        }
        Notice(warning)
        var sources by remember { mutableStateOf(false) }
        MainAction(if (current.importing) appText(R.string.ui_choose_calibration_clip) else appText(R.string.ui_choose_recording),
            Icons.Default.VideoLibrary) { if (activity.canPick()) sources = true }
        if (sources) {
            val gallery = remember { activity.hasGallery() }
            AlertDialog(onDismissRequest = { sources = false }, title = { Text(appText(R.string.ui_open_video_from)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (gallery) SourceRow(appText(R.string.ui_xiaomi_gallery), Icons.Default.PhotoLibrary) {
                            sources = false
                            activity.pickGallery()
                        }
                        SourceRow(appText(R.string.ui_files), Icons.Default.Folder) {
                            sources = false
                            activity.pickDocument()
                        }
                        SourceRow(appText(R.string.ui_other_apps), Icons.Default.Apps) {
                            sources = false
                            activity.pickOther()
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { sources = false }) { Text(appText(R.string.ui_cancel)) } })
        }
        Text(appText(R.string.ui_analysis_runs_on_this_device_you), Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    @Composable
    private fun Analysis() {
        Panel {
            Text(appText(R.string.ui_measuring_audio_sync), style = MaterialTheme.typography.titleLarge)
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(appText(R.string.ui_comparing_the_flashes_with_the_tones), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    @Composable
    private fun Review(current: Step.Review) {
        val fit = current.fit
        var details by remember { mutableStateOf(false) }
        val residual = fit.residual()
        val measured = when {
            residual > 0 -> appText(R.string.ui_audio_is_late_by) + SyncFit.label(residual)
            residual < 0 -> appText(R.string.ui_audio_is_early_by) + SyncFit.label(residual)
            else -> appText(R.string.ui_audio_and_video_are_in_sync)
        }
        var delay by rememberSaveable { mutableIntStateOf(0) }
        Banner(profileLabel(current.key), shift(SyncFit.effectiveUs(fit.applied(), delay)), appText(R.string.ui_final_adjustment))
        DelayWheel(fit.applied(), delay) { delay = it }
        Panel {
            Metric(appText(R.string.ui_median_offset), measured)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Metric(appText(R.string.ui_variation_median_absolute_deviation), SyncFit.label(fit.spread()))
            Metric(appText(R.string.ui_valid_samples), appText(R.string.ui_1_s_of_2_s, fit.count(), SyncFit.MS.size))
        }
        Notice(warning)
        MainAction(appText(R.string.ui_save_calibration), Icons.Default.Check) { activity.save(delay) }
        TextButton(onClick = { details = true }, modifier = Modifier.fillMaxWidth()) {
            Text(appText(R.string.ui_view_measurements))
        }
        if (details) {
            WindowBlurDialog(title = appText(R.string.ui_audio_sync_measurements), text = appText(R.string.ui_positive_values_mean_the_sound_is),
                confirmText = appText(R.string.ui_close), content = {
                    Text(fit.details().trimEnd(), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }) { details = false }
        }
    }
}

@Composable
private fun DelayWheel(base: Int, delay: Int, change: (Int) -> Unit) {
    // Recorder offsets are advances in microseconds. The wheel is a delay in ms.
    val low = maxOf(-200, (base - SyncFit.LIMIT) / 1000)
    val high = minOf(200, (base + SyncFit.LIMIT) / 1000)
    val gap = with(LocalDensity.current) { 9.dp.toPx() }
    val colors = MaterialTheme.colorScheme
    var dragPosition by remember { mutableFloatStateOf(delay.toFloat()) }
    val update by rememberUpdatedState(change)
    var remainder by remember { mutableFloatStateOf(0f) }
    val drag = rememberDraggableState { delta ->
        val position = (dragPosition - delta / gap).coerceIn(low.toFloat(), high.toFloat())
        dragPosition = position
        val next = position.roundToInt()
        remainder = position - next
        update(next)
    }
    val label = when {
        delay > 0 -> appText(R.string.ui_1_s_ms_later, delay)
        delay < 0 -> appText(R.string.ui_1_s_ms_earlier, delay)
        else -> "0 ms"
    }
    Panel {
        Metric(appText(R.string.ui_auto_calibration), shift(base))
        HorizontalDivider(color = colors.outlineVariant)
        Text(appText(R.string.ui_extra_audio_delay), style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(enabled = delay > low, onClick = { change(delay - 1) }) {
                Icon(Icons.Default.Remove, appText(R.string.ui_decrease_by_1_ms))
            }
            Text(label, Modifier.weight(1f), textAlign = TextAlign.Center,
                color = colors.primary, style = MaterialTheme.typography.titleLarge)
            FilledTonalIconButton(enabled = delay < high, onClick = { change(delay + 1) }) {
                Icon(Icons.Default.Add, appText(R.string.ui_increase_by_1_ms))
            }
        }
        Canvas(Modifier.fillMaxWidth().height(64.dp)
            .background(colors.surfaceContainer, RoundedCornerShape(16.dp))
            .semantics {
                contentDescription = appText(R.string.ui_extra_audio_delay_in_1_ms)
                stateDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(delay.toFloat(), low.toFloat()..high.toFloat(), high-low-1)
                setProgress { value -> change(value.roundToInt().coerceIn(low,high)); true }
            }
            .draggable(drag, Orientation.Horizontal, onDragStarted = { dragPosition = delay.toFloat() }, onDragStopped = { remainder = 0f })) {
            val radius = (center.x / gap).toInt() + 1
            for (i in -radius..radius) {
                val tick = delay + i
                if (tick !in low..high) continue
                val dx = (i - remainder) * gap
                val opacity = (1f - kotlin.math.abs(dx) / center.x).coerceIn(0f,1f)
                if (opacity == 0f) continue
                val h = when { tick == 0 -> 19.dp; tick % 10 == 0 -> 16.dp; tick % 5 == 0 -> 12.dp; else -> 7.dp }.toPx()
                val x = center.x + dx
                drawLine((if (tick == 0) colors.primary else colors.onSurfaceVariant).copy(alpha = opacity),
                    Offset(x,center.y-h), Offset(x,center.y+h), 1.5.dp.toPx(), StrokeCap.Round)
            }
            drawLine(colors.primary, Offset(center.x,8.dp.toPx()), Offset(center.x,size.height-8.dp.toPx()),
                3.dp.toPx(), StrokeCap.Round)
        }
        Text(appText(R.string.ui_if_audio_is_early_increase_the),
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        TextButton(onClick = { change(0) }, enabled = delay != 0, modifier = Modifier.fillMaxWidth()) {
            Text(appText(R.string.ui_reset_to_automatic_calibration))
        }
    }
}

private fun profileLabel(key: String): String {
    val parts = key.split('.')
    return RecorderOptions.label(parts.first()) + " · " + parts.getOrNull(1).orEmpty() + " FPS · " + SyncFit.sourceLabel(key)
}

private fun shift(us: Int): String = when {
    us > 0 -> appText(R.string.ui_advance_audio_by) + SyncFit.label(us)
    us < 0 -> appText(R.string.ui_delay_audio_by) + SyncFit.label(us)
    else -> appText(R.string.ui_no_adjustment_needed)
}

@Composable
private fun Banner(mode: String, title: String, subtitle: String) {
    val palette = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
        color = palette.primary, contentColor = palette.onPrimary) {
        Column(Modifier.padding(horizontal = 22.dp, vertical = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = palette.onPrimary, contentColor = palette.primary) {
                    Text(mode, Modifier.padding(horizontal = 12.dp, vertical = 5.dp), style = MaterialTheme.typography.labelLarge)
                }
                Spacer(Modifier.width(20.dp))
                Waveform(Modifier.weight(1f).height(44.dp), palette.onPrimary)
            }
            Spacer(Modifier.height(18.dp))
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(6.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = palette.onPrimary.copy(alpha = .88f))
        }
    }
}

// Static artwork only. During the test the centre of the screen is reserved for the flash.
@Composable
private fun Waveform(modifier: Modifier, ink: Color) {
    val bars = remember { intArrayOf(2, 3, 5, 9, 6, 4, 6, 13, 17, 11, 6, 3, 2, 4, 8, 15, 20, 13, 6, 3, 4, 9, 12, 8, 5, 4, 6, 4, 2) }
    Canvas(modifier) {
        val gap = size.width / bars.size
        val stroke = minOf(3.dp.toPx(), gap * .52f)
        bars.forEachIndexed { i, level ->
            val x = (i + .5f) * gap
            val h = size.height * level / 46f
            drawLine(ink.copy(alpha = if (i <= 16) .95f else .36f), Offset(x, center.y - h),
                Offset(x, center.y + h), strokeWidth = stroke, cap = StrokeCap.Round)
        }
    }
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceBright) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp), content = content)
    }
}

@Composable
private fun SourceRow(title: String, icon: ImageVector, choose: () -> Unit) {
    Surface(onClick = choose, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceBright) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun GuideRow(number: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
            Box(Modifier.sizeIn(minWidth = 34.dp, minHeight = 34.dp), contentAlignment = Alignment.Center) {
                Text(number.toString(), style = MaterialTheme.typography.titleSmall)
            }
        }
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Metric(name: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1.25f), textAlign = TextAlign.End, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun Notice(message: String) {
    if (message.isEmpty()) return
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.errorContainer) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Default.Info, null, Modifier.size(20.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun MainAction(label: String, icon: ImageVector, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Icon(icon, null)
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun Playback(count: Int, cancel: () -> Unit) {
    val palette = MaterialTheme.colorScheme
    val total = SyncFit.MS.size
    // Only the text and controls use safe insets. The target must never be shifted by system bars.
    BoxWithConstraints(Modifier.fillMaxSize().background(palette.surfaceContainer)) {
        val compact = maxHeight < 520.dp
        val field = if (compact) 136.dp else 176.dp
        Box(Modifier.align(Alignment.Center).size(field).background(Color(0xff10171c), RoundedCornerShape(28.dp)))
        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().fillMaxHeight(.5f)
            .padding(bottom = field / 2 + 10.dp)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(appText(R.string.ui_calibrating), style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium)
            if (!compact) {
                Spacer(Modifier.height(10.dp))
                Text(appText(R.string.ui_keep_recording_until_the_tones_finish), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium, color = palette.onSurfaceVariant)
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.5f)
            .padding(top = field / 2 + 12.dp)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(horizontal = 28.dp, vertical = if (compact) 0.dp else 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.widthIn(max = 300.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    repeat(total) { i ->
                        Spacer(Modifier.weight(1f).height(6.dp).background(
                            if (i < count) palette.primary else palette.outlineVariant, CircleShape))
                    }
                }
                Spacer(Modifier.height(if (compact) 4.dp else 12.dp))
                Text(appText(R.string.ui_1_s_of_2_s_tones, count, total), style = MaterialTheme.typography.titleMedium)
            }
            FilledTonalButton(onClick = cancel, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(appText(R.string.ui_cancel_calibration))
            }
        }
    }
}
