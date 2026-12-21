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
import androidx.compose.ui.draw.alpha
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
    val modules = LocalModules.current
    val audioReady = modules.active(ModuleCatalog.AUDIO)
    val hdrReady = modules.active(ModuleCatalog.HDR)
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
        if (!audioReady || !hdrReady) return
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
    LaunchedEffect(resumed, saving, audioReady, hdrReady) {
        while (resumed && !saving) {
            try {
                withContext(Dispatchers.IO) { RecorderCommunication.settings(context, audioReady && hdrReady) }
                state = RecorderCommunication.current()
            } catch (e: CancellationException) { throw e }
              catch (e: Exception) { error = e.message ?: appText(R.string.ui_couldn_t_load_recording_settings) }
            if (!audioReady) break
            delay(2000)
        }
    }
    fun save(option: String, selected: String, cpuConfirmed: Boolean = false, readFrames: Int = AudioBufferPolicy.READ) {
        if (!audioReady || (option == "system" && !hdrReady)) return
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
              catch (e: Exception) { error = e.message ?: appText(R.string.ui_couldn_t_save_try_again_2) }
            finally { saving = false }
        }
    }
    val s = state
    val enabled = audioReady && s != null && !saving && !s.getBoolean("recording")
    val systemEnabled = enabled && hdrReady && s?.getBoolean("system_saving") == false &&
        s.getBoolean("root_fresh") && s.getString("root_stage") == "ready"
    val vulkan = s?.getString("backend") == "vulkan"
    fun open(option: String, current: String) { choice = current; dialog = option }
    ManagerScaffold(appText(R.string.ui_record), bottomSpace = 108) {
        if (audioReady) ModuleNotice(ModuleCatalog.AUDIO, ModuleCatalog.HDR)
        else ModuleNotice(ModuleCatalog.AUDIO)
        if (s == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(appText(R.string.ui_loading_settings), style = MaterialTheme.typography.bodyMedium)
        } else {
            RecorderSection(appText(R.string.ui_general)) {
                RecorderChoice(appText(R.string.ui_recording_mode), RecorderOptions.label(s.getString("backend", "gles")), enabled) {
                    open("backend", s.getString("backend", "gles"))
                }
                RecorderSwitch(appText(R.string.ui_fixed_frame_rate), appText(R.string.ui_match_the_selected_frame_rate_by), s.getBoolean("fixed_fps", true), enabled) {
                    save("fixed_fps", if (it) "on" else "off")
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                RecorderChoice(appText(R.string.ui_audio_buffer), AudioBufferPolicy.summary(
                    s.getInt(AudioBufferPolicy.BUFFER, AudioBufferPolicy.AUTO),
                    s.getInt(AudioBufferPolicy.BLOCK, AudioBufferPolicy.READ), if (s.getBoolean("auto_sync") && s.getBoolean("audio_sync", true)) 48000 else 44100), enabled) {
                    dialog = AudioBufferPolicy.BUFFER
                }
                val gain = s.getInt(PcmGain.KEY, 0)
                RecorderChoice(appText(R.string.ui_recording_gain), PcmGain.label(gain) + if (gain == 0) appText(R.string.ui_original_volume) else appText(R.string.ui_recording_only), enabled) {
                    dialog = PcmGain.KEY
                }
                if (remember(context) { MicStereo.available(context) }) {
                    RecorderSwitch(appText(R.string.ui_stereo_microphone), appText(R.string.ui_use_both_channels_in_microphone_only), s.getBoolean("stereo_mic"), enabled) {
                        save("stereo_mic", if (it) "on" else "off")
                    }
                }
                val autoStereo = s.getBoolean("audio_sync", true) && s.getBoolean("auto_sync") && !s.getBoolean("advanced_sync")
                RecorderSwitch(appText(R.string.ui_stereo_device_audio), if (autoStereo) appText(R.string.ui_auto_sync_uses_stereo_when_available) else appText(R.string.ui_keep_both_channels_when_recording_device), autoStereo || s.getBoolean("stereo_playback", true), enabled && !autoStereo) {
                    save("stereo_playback", if (it) "on" else "off")
                }
                RecorderSwitch(appText(R.string.ui_audio_sync), appText(R.string.ui_align_device_audio_or_the_microphone), s.getBoolean("audio_sync", true), enabled) {
                    save("audio_sync", if (it) "on" else "off")
                }
                if (s.getBoolean("audio_sync", true)) {
                    val mode = when {
                        s.getBoolean("advanced_sync") -> "advanced"
                        s.getBoolean("auto_sync") -> "automatic"
                        else -> "normal"
                    }
                    val summary = when (mode) {
                        "advanced" -> appText(R.string.ui_custom_apply_a_saved_offset)
                        "automatic" -> appText(R.string.ui_automatic_measure_each_recording_without_a)
                        else -> appText(R.string.ui_standard_align_at_the_start)
                    }
                    RecorderChoice(appText(R.string.ui_sync_mode), summary, enabled) { open("sync_mode", mode) }
                    if (mode == "automatic") {
                        Text(appText(R.string.ui_prefers_48_khz_stereo_the_app),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (mode == "advanced") {
                        RecorderSwitch(appText(R.string.ui_mp4_timing_data_experimental), appText(R.string.ui_store_the_measured_start_times_and), s.getBoolean("mp4_edit_list", false), enabled) {
                            save("mp4_edit_list", if (it) "on" else "off")
                        }
                        val entries = s.getString("sync_profiles", "").split(",").filter { it.startsWith(if (vulkan) "vulkan." else "gles.") }
                        val saved = entries.mapNotNull { row ->
                            val us = row.substringAfter("=").substringBefore("@").toIntOrNull() ?: return@mapNotNull null
                            val fps = row.split(".").getOrNull(1) ?: return@mapNotNull null
                            val shift = when { us > 0 -> appText(R.string.ui_earlier); us < 0 -> appText(R.string.ui_later); else -> appText(R.string.ui_offset_2) }
                            appText(R.string.ui_1_s_fps_2_s_audio, fps, SyncFit.sourceLabel(row.substringBefore('=')), shift, SyncFit.label(us))
                        }
                        RecorderChoice(appText(R.string.ui_custom_sync), if (saved.isEmpty()) appText(R.string.ui_record_a_test_clip_to_measure) else saved.joinToString(" · "), enabled) {
                            context.startActivity(android.content.Intent(context, SyncActivity::class.java))
                        }
                        if (s.getString("sync_profiles", "").isNotEmpty()) {
                            TextButton(enabled = enabled, onClick = { dialog = "clear" }) { Text(appText(R.string.ui_clear_all_calibration_data)) }
                        }
                    }
                }
                RecorderSwitch(appText(R.string.ui_reduce_cpu_usage), appText(R.string.ui_wake_the_cpu_less_often_while), s.getBoolean("efficient_video", true), enabled) {
                    save("efficient_video", if (it) "on" else "off")
                }
                Text(if (s.getBoolean("recording")) appText(R.string.ui_finish_recording_to_change_settings) else appText(R.string.ui_applies_to_the_next_recording),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (vulkan) RecorderSection("Vulkan") {
                RecorderChoice(appText(R.string.ui_frame_timeout), RecorderOptions.waitLabel(s.getInt("timeout_ms", 2000)), enabled) {
                    open("timeout_ms", s.getInt("timeout_ms", 2000).toString())
                }
                RecorderSwitch(appText(R.string.ui_skip_late_frames), appText(R.string.ui_continue_recording_after_a_timeout_turn), !s.getBoolean("timeout_fatal"), enabled) {
                    save("timeout_fatal", if (it) "continue" else "stop")
                }
            }
            RecorderSection(appText(R.string.ui_recording_status)) {
                Text(RecorderCommunication.recordingLabel(s), style = MaterialTheme.typography.bodyMedium)
                val audio = s.getString("audio_status", "").substringBefore("|")
                if (audio.isNotBlank()) Text(audio, style = MaterialTheme.typography.bodySmall)
                val timeouts = RecorderCommunication.timeoutSummary(s)
                if (timeouts.isNotEmpty()) Text(timeouts, style = MaterialTheme.typography.bodySmall)
            }
            RecorderSection(appText(R.string.ui_system_compositor), needsHdr = true) {
                RecorderChoice(appText(R.string.ui_rendering_backend), if (s.getBoolean("system_saving")) appText(R.string.ui_saving)
                    else RecorderOptions.label(s.getString("selected", "default")), systemEnabled) {
                    open("system", s.getString("selected", "default"))
                }
                val current = RecorderOptions.label(s.getString("actual", "unknown"))
                if (s.getBoolean("root_fresh")) Text(appText(R.string.ui_in_use_1_s, current), style = MaterialTheme.typography.bodyMedium)
                else Text(s.getString("root_status", appText(R.string.ui_waiting_for_the_system_module)), style = MaterialTheme.typography.bodySmall)
                val message = s.getString("message", "")
                Text(message.ifBlank { appText(R.string.ui_restart_your_phone_to_apply_this) },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val failure = s.getString("selection_error", "")
                if (failure.isNotBlank()) Text(failure, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            RecorderSection(appText(R.string.ui_capture_scope), needsHdr = true) {
                RecorderSwitch(appText(R.string.ui_hdr_capture_in_other_apps), appText(R.string.ui_try_to_preserve_hdr_when_other), requestedGlobal, enabled && hdrReady, divider = false) {
                    if (it) dialog = "global_hdr" else setScope(false)
                }
                val active = when (activeScope) {
                    "global" -> appText(R.string.ui_all_apps)
                    "xiaomi" -> appText(R.string.ui_xiaomi_screen_recorder_only)
                    "none" -> appText(R.string.ui_recording_gain_map_fix_not_detected)
                    else -> appText(R.string.ui_checking_system_modules)
                }
                val pending = activeScope != null && (activeScope == "global") != requestedGlobal
                Text(if (pending) appText(R.string.ui_1_s_reinstall_the_screenshot_module, active) else active,
                    style = MaterialTheme.typography.bodySmall)
            }
            RecorderSection(appText(R.string.ui_record)) {
                val keep = s.getBoolean("keep_hdr")
                RecorderSwitch(appText(R.string.ui_keep_hdr_experimental), appText(R.string.ui_hdr_recording_is_currently_unavailable_leave), keep, enabled && (hdrReady || keep), divider = false) {
                    save("keep_hdr", if (it) "on" else "off")
                }
                val codecKey = if (keep) RecorderOptions.CODEC else RecorderOptions.SDR_CODEC
                val codec = s.getString(codecKey, "auto")
                RecorderChoice(appText(R.string.ui_video_encoder), if (inventory == null) appText(R.string.ui_loading) else RecorderCodecs.description(codec, keep),
                    enabled && (!keep || hdrReady) && inventory != null) { open(codecKey, codec) }
                if (keep) {
                    val hdrEnabled = enabled && hdrReady
                    val transfer = s.getString(RecorderOptions.TRANSFER, "auto")
                    RecorderChoice(appText(R.string.ui_hdr_format), RecorderCodecs.transferLabel(transfer), hdrEnabled) {
                        open(RecorderOptions.TRANSFER, transfer)
                    }
                    val hs = s.getInt(RecorderOptions.HS, RecorderOptions.DEFAULT_HS)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    var value by remember(hs, saving, enabled) { mutableIntStateOf(hs) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(appText(R.string.ui_hdr_to_sdr_ratio), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text("${value / 10}.${value % 10}×", style = MaterialTheme.typography.titleMedium)
                        TextButton(enabled = hdrEnabled && hs != RecorderOptions.DEFAULT_HS,
                            onClick = { save(RecorderOptions.HS, RecorderOptions.DEFAULT_HS.toString()) }) { Text(appText(R.string.ui_reset)) }
                    }
                    Slider(value = value.toFloat(), valueRange = 10f..80f, steps = 69, enabled = hdrEnabled,
                        onValueChange = { value = it.roundToInt() },
                        onValueChangeFinished = { if (value != hs && hdrEnabled) save(RecorderOptions.HS, value.toString()) })
                    Text(appText(R.string.ui_increase_to_preserve_brighter_highlights_the), style = MaterialTheme.typography.bodySmall)
                    if (transfer == "hlg") Text(appText(R.string.ui_hlg_limits_highlights_to_1_000), style = MaterialTheme.typography.bodySmall)
                }
                RecorderChoice(appText(R.string.ui_device_codecs), appText(R.string.ui_view_supported_formats_and_codec_vendors), enabled && inventory != null) { dialog = "inventory" }
                val hdr = s.getString("hdr_status", "")
                if (hdr.isNotBlank()) Text(hdr, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
    if (!enabled || (!hdrReady && dialog in setOf("global_hdr", "system", RecorderOptions.CODEC, RecorderOptions.TRANSFER))) {
        LaunchedEffect(Unit) { dialog = ""; cpuChoice = "" }
        return
    }
    if (dialog == "inventory") {
        WindowBlurDialog(title = appText(R.string.ui_device_codecs), text = appText(R.string.ui_vendors_are_inferred_from_component_names), confirmText = appText(R.string.ui_close),
            content = { inventory.orEmpty().forEach { Text(it, style = MaterialTheme.typography.bodySmall) } }) { dialog = "" }
    } else if (dialog == RecorderOptions.CODEC || dialog == RecorderOptions.SDR_CODEC) {
        val key = dialog
        val rows = remember(key) { RecorderCodecs.options(key == RecorderOptions.CODEC) }
        if (cpuChoice.isNotEmpty()) {
            AlertDialog(onDismissRequest = { cpuChoice = "" },
                icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                title = { Text(appText(R.string.ui_use_software_encoding)) },
                text = { Text(appText(R.string.ui_software_encoding_supports_more_formats_but)) },
                confirmButton = { TextButton(enabled = enabled, onClick = {
                    val selected = cpuChoice
                    cpuChoice = ""; dialog = ""
                    save(key, selected, cpuConfirmed = true)
                }) { Text(appText(R.string.ui_use_software)) } },
                dismissButton = { TextButton(onClick = { cpuChoice = "" }) { Text(appText(R.string.ui_cancel)) } })
        } else {
            AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(appText(R.string.ui_video_encoder)) },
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
                }, confirmButton = { TextButton(onClick = { dialog = "" }) { Text(appText(R.string.ui_cancel)) } })
        }
    } else if (dialog == PcmGain.KEY && s != null) {
        var db by remember { mutableIntStateOf(s.getInt(PcmGain.KEY, 0)) }
        WindowBlurDialog(title = appText(R.string.ui_recording_gain),
            text = appText(R.string.ui_affects_both_channels_of_device_audio),
            confirmText = appText(R.string.ui_save), dismissText = appText(R.string.ui_cancel), confirmEnabled = enabled,
            content = {
                Column(Modifier.fillMaxWidth()) {
                    Text(PcmGain.label(db), style = MaterialTheme.typography.headlineMedium)
                    Slider(value = db.toFloat(), onValueChange = { db = it.roundToInt() },
                        valueRange = PcmGain.MIN.toFloat()..PcmGain.MAX.toFloat(),
                        steps = PcmGain.MAX - PcmGain.MIN - 1, enabled = enabled,
                        modifier = Modifier.fillMaxWidth().semantics {
                            contentDescription = appText(R.string.ui_recording_gain)
                            stateDescription = PcmGain.label(db)
                        })
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(PcmGain.label(PcmGain.MIN), style = MaterialTheme.typography.labelSmall)
                        Text(PcmGain.label(PcmGain.MAX), style = MaterialTheme.typography.labelSmall)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(enabled = enabled, onClick = { db = -5 }) { Text(appText(R.string.ui_set_to_5_db)) }
                        TextButton(enabled = enabled, onClick = { db = 0 }) { Text(appText(R.string.ui_reset_to_0_db)) }
                    }
                    Text(if (db > 0) appText(R.string.ui_high_gain_can_distort_loud_sounds) else appText(R.string.ui_try_5_db_if_percussion_sounds),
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
        AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(appText(R.string.ui_allow_hdr_capture_in_other_apps)) },
            text = { Text(appText(R.string.ui_screen_sharing_or_casting_may_look)) },
            confirmButton = { TextButton(enabled = enabled, onClick = { dialog = ""; setScope(true) }) { Text(appText(R.string.ui_enable)) } },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text(appText(R.string.ui_cancel)) } })
    } else if (dialog == "clear") {
        AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(appText(R.string.ui_clear_all_calibrations)) },
            text = { Text(appText(R.string.ui_this_removes_saved_offsets_for_all)) },
            confirmButton = { TextButton(enabled = enabled, onClick = { dialog = ""; save("clear_sync", "on") }) { Text(appText(R.string.ui_clear_all)) } },
            dismissButton = { TextButton(onClick = { dialog = "" }) { Text(appText(R.string.ui_cancel)) } })
    } else if (dialog.isNotEmpty()) {
        val option = dialog
        val options = when (option) {
            RecorderOptions.TRANSFER -> listOf("auto", "pq", "hlg").map { it to RecorderCodecs.transferLabel(it) }
            "sync_mode" -> listOf("normal" to appText(R.string.ui_standard), "advanced" to appText(R.string.ui_custom_fixed_offset), "automatic" to appText(R.string.ui_automatic_live_correction))
            "backend" -> listOf("gles" to appText(R.string.ui_opengl_es_xiaomi), "vulkan" to appText(R.string.ui_vulkan_experimental))
            "system" -> listOf("default" to appText(R.string.ui_system_default), "gles" to "OpenGL ES", "vulkan" to "Vulkan")
            else -> listOf("500" to appText(R.string.ui_0_5_seconds), "1000" to appText(R.string.ui_1_second), "2000" to appText(R.string.ui_2_seconds_default), "5000" to appText(R.string.ui_5_seconds), "10000" to appText(R.string.ui_10_seconds))
        }
        WindowBlurDialog(title = when (option) { RecorderOptions.TRANSFER -> appText(R.string.ui_hdr_format); "sync_mode" -> appText(R.string.ui_sync_mode); "backend" -> appText(R.string.ui_recording_mode); "system" -> appText(R.string.ui_rendering_backend); else -> appText(R.string.ui_frame_timeout) },
            text = when (option) { RecorderOptions.TRANSFER -> appText(R.string.ui_auto_uses_pq_when_supported_and); "sync_mode" -> appText(R.string.ui_custom_matches_saved_offsets_to_the); "system" -> appText(R.string.ui_restart_your_phone_to_apply_this); "backend" -> appText(R.string.ui_applies_to_the_next_recording); else -> appText(R.string.ui_choose_how_long_to_wait_for) },
            confirmText = appText(R.string.ui_save), dismissText = appText(R.string.ui_cancel), confirmEnabled = if (option == "system") systemEnabled else enabled,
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
private fun RecorderSection(title: String, needsHdr: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val modules = LocalModules.current
    val active = modules.active(ModuleCatalog.AUDIO) && (!needsHdr || modules.active(ModuleCatalog.HDR))
    val opacity = if (active) 1f else .45f
    Text(title, Modifier.alpha(opacity).padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary)
    Surface(modifier = Modifier.alpha(opacity), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceBright) {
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
    val actual = audio.firstOrNull { it.startsWith(appText(R.string.ui_actual_buffer)) }
    val requested = audio.firstOrNull { it.startsWith(appText(R.string.ui_requested)) }
    WindowBlurDialog(title = appText(R.string.ui_audio_buffer),
        text = appText(R.string.ui_applies_to_the_next_recording_including),
        confirmText = appText(R.string.ui_save), dismissText = appText(R.string.ui_cancel), confirmEnabled = enabled && valid,
        content = {
            Column(Modifier.fillMaxWidth()) {
                Text(appText(R.string.ui_capture_buffer), style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(AudioBufferPolicy.AUTO to appText(R.string.ui_auto), AudioBufferPolicy.MINIMUM to appText(R.string.ui_minimum), 1 to appText(R.string.ui_custom)).forEach { (id, label) ->
                        FilterChip(selected = mode == id, onClick = { mode = id }, enabled = enabled, label = { Text(label) })
                    }
                }
                if (mode == 1) {
                    val position = stops.binarySearch(frames.coerceIn(stops.first(), stops.last())).coerceAtLeast(0)
                    Slider(value = position.toFloat(), steps = stops.size - 2,
                        valueRange = 0f..stops.lastIndex.toFloat(), enabled = enabled,
                        onValueChange = { custom = stops[it.roundToInt().coerceIn(stops.indices)].toString() },
                        modifier = Modifier.fillMaxWidth().semantics {
                            contentDescription = appText(R.string.ui_target_buffer_size)
                            stateDescription = if (valid) appText(R.string.ui_1_s_frames_2, frames) else appText(R.string.ui_enter_a_valid_frame_count)
                        })
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(appText(R.string.ui_256_frames), style = MaterialTheme.typography.labelSmall)
                        Text(appText(R.string.ui_44_100_frames), style = MaterialTheme.typography.labelSmall)
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = custom, onValueChange = { value ->
                        if (value.length <= 5 && value.all { it in '0'..'9' }) {
                            custom = value
                            stops = AudioBufferPolicy.sliderStops(value.toIntOrNull() ?: 0)
                        }
                    }, modifier = Modifier.fillMaxWidth(), singleLine = true, isError = !valid, enabled = enabled,
                        label = { Text(appText(R.string.ui_target_frames)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        suffix = { if (valid) Text(AudioBufferPolicy.duration(frames, preferredRate)) },
                        supportingText = { Text(if (valid) appText(R.string.ui_enter_a_frame_count_buffer_duration) else appText(R.string.ui_enter_a_value_from_256_to)) })
                }
            }
            Text(when (mode) {
                AudioBufferPolicy.AUTO -> appText(R.string.ui_start_with_the_system_default_later)
                AudioBufferPolicy.MINIMUM -> appText(R.string.ui_request_the_smallest_buffer_allowed_for)
                else -> appText(R.string.ui_the_system_may_increase_the_buffer)
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (actual != null) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Text(appText(R.string.ui_last_recording) + audio.first(), style = MaterialTheme.typography.labelMedium)
                        Text(listOfNotNull(requested, actual).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            HorizontalDivider()
            Text(appText(R.string.ui_frames_per_read), style = MaterialTheme.typography.titleMedium)
            Column(Modifier.selectableGroup()) {
                listOf(256, 512, 1024).forEach { n ->
                    BufferOption(appText(R.string.ui_1_s_frames, n) + AudioBufferPolicy.duration(n, preferredRate), block == n) { block = n }
                }
            }
            Text(appText(R.string.ui_duration_is_based_on_44_1), style = MaterialTheme.typography.bodySmall)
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
