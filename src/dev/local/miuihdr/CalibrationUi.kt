package dev.local.miuihdr

import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

/** The flash target is a separate window-centred View owned by SyncActivity.
 * Only the counter changes here during playback, never the marker's timing. */
internal class CalibrationUi(private val activity: SyncActivity) {
    private sealed interface Step {
        data object Intro : Step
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
                        ManagerScaffold("高级校准", onBack = { activity.finish() }) {
                            when (current) {
                                Step.Intro -> Preparation()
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
        Banner(RecorderOptions.label(backend), "录制校准视频", "约 15 秒  ·  10 组提示音")
        Panel {
            GuideRow(1, "将录屏的声音来源设为「系统声音」")
            GuideRow(2, "从控制中心开始录屏")
            GuideRow(3, "回到这里，点击「播放提示音」")
        }
        Notice(warning)
        MainAction("播放提示音", Icons.Default.PlayArrow, activity::play)
        if (keys.isNotEmpty()) {
            TextButton(onClick = { choose = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.VideoLibrary, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("导入校准视频")
            }
        }
        if (choose) {
            var selected by remember { mutableStateOf(keys.first()) }
            WindowBlurDialog(title = "导入校准视频", text = "选择录制这段视频时使用的模式和帧率。",
                confirmText = "下一步", dismissText = "取消", content = {
                    Column(Modifier.selectableGroup()) {
                        keys.forEach { entry ->
                            Row(Modifier.fillMaxWidth().selectable(selected = selected == entry,
                                role = Role.RadioButton, onClick = { selected = entry }).padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = selected == entry, onClick = null)
                                Column(Modifier.padding(start = 12.dp)) {
                                    Text(profileLabel(entry), style = MaterialTheme.typography.titleMedium)
                                    Text("当前设置 · " + shift(SyncFit.find(table, entry)), style = MaterialTheme.typography.bodySmall)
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
        Banner(profileLabel(current.key), if (current.importing) "导入校准视频" else "提示音已播放完毕",
            if (current.importing) "使用已有录屏测量音画偏差" else "接下来，请停止系统录屏")
        Panel {
            if (current.importing) {
                Text("请选择首次校准前录制的视频。重复导入同一段视频不会重复叠加校准值。")
            } else {
                GuideRow(1, "在控制中心停止录屏")
                GuideRow(2, "等待视频保存，再选择刚才的录屏")
            }
        }
        Notice(warning)
        var sources by remember { mutableStateOf(false) }
        MainAction(if (current.importing) "选择校准视频" else "选择刚才的录屏",
            Icons.Default.VideoLibrary) { if (activity.canPick()) sources = true }
        if (sources) {
            val gallery = remember { activity.hasGallery() }
            AlertDialog(onDismissRequest = { sources = false }, title = { Text("选择视频来源") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (gallery) SourceRow("小米相册", Icons.Default.PhotoLibrary) {
                            sources = false
                            activity.pickGallery()
                        }
                        SourceRow("系统文件", Icons.Default.Folder) {
                            sources = false
                            activity.pickDocument()
                        }
                        SourceRow("其他应用", Icons.Default.Apps) {
                            sources = false
                            activity.pickOther()
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { sources = false }) { Text("取消") } })
        }
        Text("视频仅在本机分析，校准后可删除。", Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    @Composable
    private fun Analysis() {
        Panel {
            Text("正在测量音画偏差", style = MaterialTheme.typography.titleLarge)
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("正在对比方格亮起和提示音响起的时间。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    @Composable
    private fun Review(current: Step.Review) {
        val fit = current.fit
        var details by remember { mutableStateOf(false) }
        val residual = fit.residual()
        val measured = when {
            residual > 0 -> "声音晚了 " + SyncFit.label(residual)
            residual < 0 -> "声音早了 " + SyncFit.label(residual)
            else -> "声音与画面同步"
        }
        Banner(profileLabel(current.key), shift(fit.applied()), "保存后，在普通同步的基础上应用此调整")
        Panel {
            Metric("本次偏差（中位数）", measured)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Metric("有效样本", "${fit.count()} / ${SyncFit.MS.size} 组")
        }
        Notice(warning)
        MainAction("保存校准结果", Icons.Default.Check, activity::save)
        TextButton(onClick = { details = true }, modifier = Modifier.fillMaxWidth()) {
            Text("查看测量明细")
        }
        if (details) {
            WindowBlurDialog(title = "音画偏差明细", text = "正数表示声音晚于画面，负数表示声音早于画面。",
                confirmText = "关闭", content = {
                    Text(fit.details().trimEnd(), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }) { details = false }
        }
    }
}

private fun profileLabel(key: String): String {
    val parts = key.split('.')
    return RecorderOptions.label(parts.first()) + " · " + parts.getOrNull(1).orEmpty() + " 帧"
}

private fun shift(us: Int): String = when {
    us > 0 -> "声音提前 " + SyncFit.label(us)
    us < 0 -> "声音延后 " + SyncFit.label(us)
    else -> "无需额外调整"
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
            Text("正在校准", style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium)
            if (!compact) {
                Spacer(Modifier.height(10.dp))
                Text("请保持录屏，直到提示音播放完毕", textAlign = TextAlign.Center,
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
                Text("已播放 $count / $total 组", style = MaterialTheme.typography.titleMedium)
            }
            FilledTonalButton(onClick = cancel, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("取消校准")
            }
        }
    }
}
