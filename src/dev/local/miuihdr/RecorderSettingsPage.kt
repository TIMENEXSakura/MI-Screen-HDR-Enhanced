package dev.local.miuihdr

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.*
import kotlin.math.roundToInt

@Composable
internal fun RecorderSettingsPage() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("local_status", android.content.Context.MODE_PRIVATE) }
    var requestedGlobal by remember { mutableStateOf(prefs.getBoolean("capture_hdr_global", false)) }
    val activeScope by produceState<String?>(null) {
        value = withContext(Dispatchers.IO) {
            when {
                !RecorderMirror.available() -> "none"
                RecorderMirror.global() -> "global"
                else -> "xiaomi"
            }
        }
    }
    fun setScope(all: Boolean) {
        requestedGlobal = all
        prefs.edit().putBoolean("capture_hdr_global", all).apply()
    }
    val lifecycle = (context as? ComponentActivity)?.lifecycle
    var resumed by remember { mutableStateOf(lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) != false) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { owner, _ -> resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    var state by remember { mutableStateOf<Bundle?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var dialog by remember { mutableStateOf("") }
    var choice by remember { mutableStateOf("") }
    var cpuChoice by remember { mutableStateOf("") }
    var inventory by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(Unit) {
        inventory = withContext(Dispatchers.IO) { RecorderCodecs.inventory() }
    }
    val scope = rememberCoroutineScope()
    LaunchedEffect(resumed, saving) {
        while (resumed && !saving) {
            try {
                withContext(Dispatchers.IO) { RecorderCommunication.settings(context, true) }
                state = RecorderCommunication.current()
            } catch (e: CancellationException) { throw e }
              catch (e: Exception) { error = e.message ?: "录屏设置读取失败" }
            delay(2000)
        }
    }
    fun save(option: String, selected: String, cpuConfirmed: Boolean = false, readFrames: Int = AudioBufferPolicy.READ) {
        saving = true; error = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (option == "system") RecorderCommunication.saveSystem(context, selected)
                    else RecorderCommunication.save(context, Bundle().apply {
                        if (cpuConfirmed) putBoolean("confirm_cpu", true)
                        when (option) {
                            AudioBufferPolicy.BUFFER -> {
                                putInt(AudioBufferPolicy.BUFFER, selected.toInt())
                                putInt(AudioBufferPolicy.BLOCK, readFrames)
                            }
                            PcmGain.KEY, RecorderOptions.HS, "timeout_ms" -> putInt(option, selected.toInt())
                            "timeout_fatal" -> putBoolean(option, selected == "stop")
                            "sync_mode" -> {
                                putBoolean("advanced_sync", selected == "advanced")
                                putBoolean("auto_sync", selected == "automatic")
                            }
                            "mp4_edit_list", "keep_hdr", "fixed_fps", "stereo_playback", "stereo_mic", "audio_sync", "clear_sync", "efficient_video" -> putBoolean(option, selected == "on")
                            else -> putString(option, selected)
                        }
                    })
                }
                state = RecorderCommunication.current()
            } catch (e: CancellationException) { throw e }
              catch (e: Exception) { error = e.message ?: "设置保存失败，请重试" }
            finally { saving = false }
        }
    }
    val s = state
    val enabled = s != null && !saving && !s.getBoolean("recording")
    val systemEnabled = enabled && s?.getBoolean("system_saving") == false &&
        s.getBoolean("root_fresh") && s.getString("root_stage") == "ready"
    val vulkan = s?.getString("backend") == "vulkan"
    fun open(option: String, current: String) { choice = current; dialog = option }
    ManagerScaffold("录屏", bottomSpace = 108) {
        if (s == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("正在读取设置…", style = MaterialTheme.typography.bodyMedium)
        } else {
            RecorderSection("常规") {
                RecorderChoice("录屏模式", RecorderOptions.label(s.getString("backend", "gles")), enabled) {
                    open("backend", s.getString("backend", "gles"))
                }
                RecorderSwitch("固定帧率", "按系统录屏选择的帧率持续编码。缺帧或静止时重复上一帧，功耗会增加。", s.getBoolean("fixed_fps", true), enabled) {
                    save("fixed_fps", if (it) "on" else "off")
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                RecorderChoice("全局音频缓冲", AudioBufferPolicy.summary(
                    s.getInt(AudioBufferPolicy.BUFFER, AudioBufferPolicy.AUTO),
                    s.getInt(AudioBufferPolicy.BLOCK, AudioBufferPolicy.READ), if (s.getBoolean("auto_sync") && s.getBoolean("audio_sync", true)) 48000 else 44100), enabled) {
                    dialog = AudioBufferPolicy.BUFFER
                }
                val gain = s.getInt(PcmGain.KEY, 0)
                RecorderChoice("录屏增益", PcmGain.label(gain) + if (gain == 0) " · 原始音量" else " · 仅影响录制文件", enabled) {
                    dialog = PcmGain.KEY
                }
                if (remember(context) { MicStereo.available(context) }) {
                    RecorderSwitch("麦克风录制（立体声）", "仅单独录制麦克风时尝试左右双声道。无法初始化时沿用原输入。", s.getBoolean("stereo_mic"), enabled) {
                        save("stereo_mic", if (it) "on" else "off")
                    }
                }
                val autoStereo = s.getBoolean("audio_sync", true) && s.getBoolean("auto_sync") && !s.getBoolean("advanced_sync")
                RecorderSwitch("内录双声道", if (autoStereo) "全自动同步优先使用双声道，切换模式后恢复原设置。" else "单独录制系统声音时保留左右声道。关闭后录制单声道。混录沿用系统声道。", autoStereo || s.getBoolean("stereo_playback", true), enabled && !autoStereo) {
                    save("stereo_playback", if (it) "on" else "off")
                }
                RecorderSwitch("音画同步", "自动对齐系统声音或单独麦克风。混录沿用系统同步方式。", s.getBoolean("audio_sync", true), enabled) {
                    save("audio_sync", if (it) "on" else "off")
                }
                if (s.getBoolean("audio_sync", true)) {
                    val mode = when {
                        s.getBoolean("advanced_sync") -> "advanced"
                        s.getBoolean("auto_sync") -> "automatic"
                        else -> "normal"
                    }
                    val summary = when (mode) {
                        "advanced" -> "自定义修改 · 在普通同步基础上应用校准值"
                        "automatic" -> "全自动同步 · 内录自动测量，不使用校准值"
                        else -> "普通 · 录屏开始时自动对齐"
                    }
                    RecorderChoice("同步方式", summary, enabled) { open("sync_mode", mode) }
                    if (mode == "automatic") {
                        Text("优先使用 48 kHz 双声道，内录先估算环回延迟，再用系统输出音量复核。信号不足时保留估算。录完写入同步标记。混录沿用系统时序。",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (mode == "advanced") {
                        RecorderSwitch("MP4 同步标记（实验）", "按实测起点和校准值分别标记音轨与画面的播放起点。原始内容保留，支持的播放器会跳过开头未对齐的部分。", s.getBoolean("mp4_edit_list", false), enabled) {
                            save("mp4_edit_list", if (it) "on" else "off")
                        }
                        val entries = s.getString("sync_profiles", "").split(",").filter { it.startsWith(if (vulkan) "vulkan." else "gles.") }
                        val saved = entries.mapNotNull { row ->
                            val us = row.substringAfter("=").substringBefore("@").toIntOrNull() ?: return@mapNotNull null
                            val fps = row.split(".").getOrNull(1) ?: return@mapNotNull null
                            val shift = when { us > 0 -> "提前"; us < 0 -> "延后"; else -> "偏移" }
                            "$fps FPS · ${SyncFit.sourceLabel(row.substringBefore('='))} · 声音$shift ${SyncFit.label(us)}"
                        }
                        RecorderChoice("自定义修改", if (saved.isEmpty()) "录一段测试视频，测量声音和画面的时间差" else saved.joinToString("，"), enabled) {
                            context.startActivity(android.content.Intent(context, SyncActivity::class.java))
                        }
                        if (s.getString("sync_profiles", "").isNotEmpty()) {
                            TextButton(enabled = enabled, onClick = { dialog = "clear" }) { Text("清除全部校准数据") }
                        }
                    }
                }
                RecorderSwitch("降低 CPU 占用", "等待下一帧时，减少 CPU 唤醒次数。", s.getBoolean("efficient_video", true), enabled) {
                    save("efficient_video", if (it) "on" else "off")
                }
                Text(if (s.getBoolean("recording")) "录屏结束后可修改设置。" else "下次录屏时生效。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (vulkan) RecorderSection("Vulkan") {
                RecorderChoice("最长等待时间", RecorderOptions.waitLabel(s.getInt("timeout_ms", 2000)), enabled) {
                    open("timeout_ms", s.getInt("timeout_ms", 2000).toString())
                }
                RecorderSwitch("跳过超时帧", "等待超时后继续录屏。关闭此选项后，超时会停止录屏。", !s.getBoolean("timeout_fatal"), enabled) {
                    save("timeout_fatal", if (it) "continue" else "stop")
                }
            }
            RecorderSection("录屏状态") {
                Text(RecorderCommunication.recordingLabel(s), style = MaterialTheme.typography.bodyMedium)
                val audio = s.getString("audio_status", "").substringBefore("|")
                if (audio.isNotBlank()) Text(audio, style = MaterialTheme.typography.bodySmall)
                val timeouts = RecorderCommunication.timeoutSummary(s)
                if (timeouts.isNotEmpty()) Text(timeouts, style = MaterialTheme.typography.bodySmall)
            }
            RecorderSection("系统合成") {
                RecorderChoice("合成方式", if (s.getBoolean("system_saving")) "正在保存…"
                    else RecorderOptions.label(s.getString("selected", "default")), systemEnabled) {
                    open("system", s.getString("selected", "default"))
                }
                val current = RecorderOptions.label(s.getString("actual", "unknown"))
                if (s.getBoolean("root_fresh")) Text("当前使用 $current", style = MaterialTheme.typography.bodyMedium)
                else Text(s.getString("root_status", "等待底层模块连接"), style = MaterialTheme.typography.bodySmall)
                val message = s.getString("message", "")
                Text(message.ifBlank { "更改后需重启手机，对整个系统生效。" },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val failure = s.getString("selection_error", "")
                if (failure.isNotBlank()) Text(failure, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            RecorderSection("捕获范围") {
                RecorderSwitch("全局捕获 HDR", "开启后，其他应用录屏、共享屏幕或投屏时也会尝试保留屏幕 HDR。", requestedGlobal, enabled, divider = false) {
                    if (it) dialog = "global_hdr" else setScope(false)
                }
                val active = when (activeScope) {
                    "global" -> "当前范围为所有应用"
                    "xiaomi" -> "当前仅对小米录屏生效"
                    "none" -> "未检测到录屏增益修复"
                    else -> "正在检查底层模块…"
                }
                val pending = activeScope != null && (activeScope == "global") != requestedGlobal
                Text(if (pending) "$active。请重新安装底层模块并重启手机，以应用新范围。" else active,
                    style = MaterialTheme.typography.bodySmall)
            }
            RecorderSection("录屏") {
                val keep = s.getBoolean("keep_hdr")
                RecorderSwitch("保留 HDR（实验）", "录屏时尽量保留 HDR 画面的亮部细节。关闭后以 SDR 录制。", keep, enabled, divider = false) {
                    save("keep_hdr", if (it) "on" else "off")
                }
                val codecKey = if (keep) RecorderOptions.CODEC else RecorderOptions.SDR_CODEC
                val codec = s.getString(codecKey, "auto")
                RecorderChoice("录屏编码器", if (inventory == null) "正在读取…" else RecorderCodecs.description(codec, keep),
                    enabled && inventory != null) { open(codecKey, codec) }
                if (keep) {
                    val transfer = s.getString(RecorderOptions.TRANSFER, "auto")
                    RecorderChoice("HDR 格式", RecorderCodecs.transferLabel(transfer), enabled) {
                        open(RecorderOptions.TRANSFER, transfer)
                    }
                    val hs = s.getInt(RecorderOptions.HS, RecorderOptions.DEFAULT_HS)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    var value by remember(hs, saving, enabled) { mutableIntStateOf(hs) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("HDR/SDR比例", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text("${value / 10}.${value % 10}×", style = MaterialTheme.typography.titleMedium)
                        TextButton(enabled = enabled && hs != RecorderOptions.DEFAULT_HS,
                            onClick = { save(RecorderOptions.HS, RecorderOptions.DEFAULT_HS.toString()) }) { Text("恢复默认") }
                    }
                    Slider(value = value.toFloat(), valueRange = 10f..80f, steps = 69, enabled = enabled,
                        onValueChange = { value = it.roundToInt() },
                        onValueChangeFinished = { if (value != hs && enabled) save(RecorderOptions.HS, value.toString()) })
                    Text("调高比例可保留更亮的高光。默认亮度上限为 SDR 白色的 2 倍。", style = MaterialTheme.typography.bodySmall)
                    if (transfer == "hlg") Text("使用 HLG 时，亮度最高为 1000 尼特（约 4.9 倍）。", style = MaterialTheme.typography.bodySmall)
                }
                RecorderChoice("本机编解码器", "查看手机支持的视频格式和编解码器厂商", inventory != null) { dialog = "inventory" }
                val hdr = s.getString("hdr_status", "")
                if (hdr.isNotBlank()) Text(hdr, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
    if (dialog == "inventory") {
        WindowBlurDialog(title = "本机编解码器", text = "厂商根据组件名称识别，软硬件类型由系统提供。", confirmText = "关闭",
            content = { inventory.orEmpty().forEach { Text(it, style = MaterialTheme.typography.bodySmall) } }) { dialog = "" }
    } else if (dialog == RecorderOptions.CODEC || dialog == RecorderOptions.SDR_CODEC) {
        val key = dialog
        val rows = remember(key) { RecorderCodecs.options(key == RecorderOptions.CODEC) }
        if (cpuChoice.isNotEmpty()) {
            AlertDialog(onDismissRequest = { cpuChoice = "" },
                icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                title = { Text("要使用软件编码吗？") },
                text = { Text("软件编码支持更多视频格式，但会增加 CPU 负载。录屏时手机可能发热，游戏也可能掉帧。") },
                confirmButton = { TextButton(enabled = enabled, onClick = {
                    val selected = cpuChoice
                    cpuChoice = ""; dialog = ""
                    save(key, selected, cpuConfirmed = true)
                }) { Text("仍要使用") } },
                dismissButton = { TextButton(onClick = { cpuChoice = "" }) { Text("取消") } })
        } else {
            AlertDialog(onDismissRequest = { dialog = "" }, title = { Text("录屏编码器") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                        rows.forEach { (code, label) ->
                            val available = enabled && !code.startsWith("none:")
                            Row(Modifier.fillMaxWidth().selectable(selected = choice == code, enabled = available,
                                role = Role.RadioButton, onClick = {
                                    if (code.startsWith("sw:")) cpuChoice = code
                                    else { dialog = ""; save(key, code) }
                                }).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(enabled = available, selected = choice == code, onClick = null)
                                Column(Modifier.padding(start = 12.dp)) {
                                    Text(label.substringBefore('\n'), style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (available) 1f else 0.45f))
                                    if ('\n' in label) Text(label.substringAfter('\n'), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }, confirmButton = { TextButton(onClick = { dialog = "" }) { Text("取消") } })
        }
    } else if (dialog == PcmGain.KEY && s != null) {
        var db by remember { mutableIntStateOf(s.getInt(PcmGain.KEY, 0)) }
        WindowBlurDialog(title = "录屏增益",
            text = "系统声音、麦克风和混录共用。左右声道等比例调整，手机播放音量不变。下次录屏生效。",
            confirmText = "保存", dismissText = "取消", confirmEnabled = enabled,
            content = {
                Column(Modifier.fillMaxWidth()) {
                    Text(PcmGain.label(db), style = MaterialTheme.typography.headlineMedium)
                    Slider(value = db.toFloat(), onValueChange = { db = it.roundToInt() },
                        valueRange = PcmGain.MIN.toFloat()..PcmGain.MAX.toFloat(),
                        steps = PcmGain.MAX - PcmGain.MIN - 1, enabled = enabled,
                        modifier = Modifier.fillMaxWidth().semantics {
                            contentDescription = "录屏增益"
                            stateDescription = PcmGain.label(db)
                        })
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(PcmGain.label(PcmGain.MIN), style = MaterialTheme.typography.labelSmall)
                        Text(PcmGain.label(PcmGain.MAX), style = MaterialTheme.typography.labelSmall)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(enabled = enabled, onClick = { db = -5 }) { Text("设为 -5 dB") }
                        TextButton(enabled = enabled, onClick = { db = 0 }) { Text("恢复 0 dB") }
                    }
                    Text(if (db > 0) "增益过高可能使响亮的片段失真。" else "打击音过响时，可以先试试 -5 dB。",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (db > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }) { confirmed ->
                dialog = ""
                if (confirmed) save(PcmGain.KEY, db.toString())
            }
    } else if (dialog == AudioBufferPolicy.BUFFER && s != null) {
        GlobalBufferDialog(s, enabled, cancel = { dialog = "" }) { capacity, frames ->
            dialog = ""
            save(AudioBufferPolicy.BUFFER, capacity.toString(), readFrames = frames)
        }
    } else if (dialog == "global_hdr") {
        AlertDialog(onDismissRequest = { dialog = "" }, title = { Text("开启全局捕获 HDR？") },
            text = { Text("共享屏幕或投屏时，部分应用可能出现画面偏暗或颜色异常。视频能否保留 HDR 取决于应用本身。更改范围后需重新安装底层模块并重启手机。") },
            confirmButton = { TextButton(enabled = enabled, onClick = { dialog = ""; setScope(true) }) { Text("开启") } },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text("取消") } })
    } else if (dialog == "clear") {
        AlertDialog(onDismissRequest = { dialog = "" }, title = { Text("清除全部校准数据？") },
            text = { Text("将清除小米原生和 Vulkan 模式下所有帧率的校准记录。") },
            confirmButton = { TextButton(enabled = enabled, onClick = { dialog = ""; save("clear_sync", "on") }) { Text("清除") } },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text("取消") } })
    } else if (dialog.isNotEmpty()) {
        val option = dialog
        val options = when (option) {
            RecorderOptions.TRANSFER -> listOf("auto", "pq", "hlg").map { it to RecorderCodecs.transferLabel(it) }
            "sync_mode" -> listOf("normal" to "普通", "advanced" to "自定义修改（固定偏移）", "automatic" to "全自动同步（实时校正）")
            "backend" -> listOf("gles" to "OpenGL ES（小米原生）", "vulkan" to "Vulkan（实验）")
            "system" -> listOf("default" to "系统默认", "gles" to "OpenGL ES", "vulkan" to "Vulkan")
            else -> listOf("500" to "0.5 秒", "1000" to "1 秒", "2000" to "2 秒（默认）", "5000" to "5 秒", "10000" to "10 秒")
        }
        WindowBlurDialog(title = when (option) { RecorderOptions.TRANSFER -> "HDR 格式"; "sync_mode" -> "同步方式"; "backend" -> "录屏模式"; "system" -> "合成方式"; else -> "最长等待时间" },
            text = when (option) { RecorderOptions.TRANSFER -> "选择「自动」时优先使用 PQ，设备不支持时改用 HLG。"; "sync_mode" -> "自定义修改按音源和实际缓冲大小匹配校准值。旧版记录仅用于系统声音。全自动同步会实时调整，无需提前校准。"; "system" -> "更改后需重启手机，对整个系统生效。"; "backend" -> "下次录屏时生效。"; else -> "设置录屏时等待单帧画面的最长时间。" },
            confirmText = "保存", dismissText = "取消", confirmEnabled = if (option == "system") systemEnabled else enabled,
            content = {
                Column(Modifier.selectableGroup()) {
                    options.forEach { (code, label) ->
                        val available = if (option == "system") systemEnabled else enabled
                        Row(Modifier.fillMaxWidth().selectable(enabled = available, selected = choice == code, role = Role.RadioButton,
                            onClick = { choice = code }).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(enabled = available, selected = choice == code, onClick = null)
                            Text(label, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }) { confirmed ->
                dialog = ""
                if (confirmed) save(option, choice)
            }
    }
}

@Composable
private fun RecorderSwitch(name: String, description: String, checked: Boolean, enabled: Boolean, divider: Boolean = true, change: (Boolean) -> Unit) {
    if (divider) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = change)
    }
}

@Composable
private fun RecorderSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary)
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceBright) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

@Composable
private fun RecorderChoice(title: String, subtitle: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, color = MaterialTheme.colorScheme.surfaceBright) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Default.ChevronRight, null)
        }
    }
}

@Composable
private fun GlobalBufferDialog(settings: Bundle, enabled: Boolean, cancel: () -> Unit, save: (Int, Int) -> Unit) {
    val preferredRate = if (settings.getBoolean("auto_sync") && settings.getBoolean("audio_sync", true)) 48000 else 44100
    val initial = settings.getInt(AudioBufferPolicy.BUFFER, AudioBufferPolicy.AUTO)
    var mode by remember { mutableIntStateOf(if (initial > 0) 1 else initial) }
    var custom by remember { mutableStateOf(if (initial > 0) initial.toString() else "2048") }
    var stops by remember { mutableStateOf(AudioBufferPolicy.sliderStops(initial)) }
    var block by remember { mutableIntStateOf(settings.getInt(AudioBufferPolicy.BLOCK, AudioBufferPolicy.READ)) }
    val frames = if (mode == 1) custom.toIntOrNull() ?: 0 else mode
    val valid = mode != 1 || frames in AudioBufferPolicy.MIN_CUSTOM..AudioBufferPolicy.RATE
    val audio = settings.getString("audio_status", "").substringBefore("|").split(" · ")
    val actual = audio.firstOrNull { it.startsWith("实际缓冲 ") }
    val requested = audio.firstOrNull { it.startsWith("申请 ") }
    WindowBlurDialog(title = "全局音频缓冲",
        text = "保存后从下次录屏生效，系统声音、麦克风和混录共用。",
        confirmText = "保存", dismissText = "取消", confirmEnabled = enabled && valid,
        content = {
            Column(Modifier.fillMaxWidth()) {
                Text("采集缓冲容量", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(AudioBufferPolicy.AUTO to "自动", AudioBufferPolicy.MINIMUM to "系统最小", 1 to "自定义").forEach { (id, label) ->
                        FilterChip(selected = mode == id, onClick = { mode = id }, enabled = enabled, label = { Text(label) })
                    }
                }
                if (mode == 1) {
                    val position = stops.binarySearch(frames.coerceIn(stops.first(), stops.last())).coerceAtLeast(0)
                    Slider(value = position.toFloat(), steps = stops.size - 2,
                        valueRange = 0f..stops.lastIndex.toFloat(), enabled = enabled,
                        onValueChange = { custom = stops[it.roundToInt().coerceIn(stops.indices)].toString() },
                        modifier = Modifier.fillMaxWidth().semantics {
                            contentDescription = "目标缓冲容量"
                            stateDescription = if (valid) "$frames 帧" else "请输入有效帧数"
                        })
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("256 帧", style = MaterialTheme.typography.labelSmall)
                        Text("44100 帧", style = MaterialTheme.typography.labelSmall)
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = custom, onValueChange = { value ->
                        if (value.length <= 5 && value.all { it in '0'..'9' }) {
                            custom = value
                            stops = AudioBufferPolicy.sliderStops(value.toIntOrNull() ?: 0)
                        }
                    }, modifier = Modifier.fillMaxWidth(), singleLine = true, isError = !valid, enabled = enabled,
                        label = { Text("目标帧数") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        suffix = { if (valid) Text(AudioBufferPolicy.duration(frames, preferredRate)) },
                        supportingText = { Text(if (valid) "可直接输入帧数。容量时长不代表音画延迟。" else "请输入 256 到 44100") })
                }
            }
            Text(when (mode) {
                AudioBufferPolicy.AUTO -> "从系统默认容量开始。遇到读取阻塞时，后续录制可增加缓冲。"
                AudioBufferPolicy.MINIMUM -> "按实际声道数申请系统允许的最小容量。"
                else -> "目标低于系统下限时，申请值或实际容量会被调高。"
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (actual != null) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Text("最近录屏 · " + audio.first(), style = MaterialTheme.typography.labelMedium)
                        Text(listOfNotNull(requested, actual).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            HorizontalDivider()
            Text("每次读取", style = MaterialTheme.typography.titleMedium)
            Column(Modifier.selectableGroup()) {
                listOf(256, 512, 1024).forEach { n ->
                    BufferOption("$n 帧 · " + AudioBufferPolicy.duration(n, preferredRate), block == n) { block = n }
                }
            }
            Text("时长按 44.1 kHz 计算。读取越短，唤醒越频繁。", style = MaterialTheme.typography.bodySmall)
        }) { confirmed ->
            if (confirmed && valid) save(frames, block) else cancel()
        }
}

@Composable
private fun BufferOption(label: String, selected: Boolean, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = choose)
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null)
        Text(label, Modifier.padding(start = 12.dp))
    }
}
