package dev.local.miuihdr

import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.*

@Composable
internal fun HdrCaptureSettingsCard(unlocked: Boolean) {
    val context = LocalContext.current
    val uri = remember { Uri.parse("content://dev.local.miuihdr.options") }
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<Bundle?>(null) }
    var busy by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf(false) }
    var choice by remember { mutableStateOf("native") }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        try { state = withContext(Dispatchers.IO) { context.contentResolver.call(uri,"hdr_capture_settings",null,null) } }
        catch(e: CancellationException) { throw e }
        catch(e: Exception) { error = e.message ?: appText(R.string.ui_couldn_t_load_hdr_settings) }
    }
    fun save(request: Bundle) {
        if (!unlocked) return
        busy = true; error = ""
        scope.launch {
            try { state = withContext(Dispatchers.IO) { context.contentResolver.call(uri,"hdr_capture_configure",null,request) ?: error(appText(R.string.ui_hdr_settings_not_confirmed)) } }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) { error = e.message ?: appText(R.string.ui_couldn_t_save_hdr_settings) }
            finally { busy = false }
        }
    }
    fun label(mode: String) = when(mode) { "display" -> appText(R.string.ui_match_display_colors); "compat" -> appText(R.string.ui_compatibility_mode); else -> appText(R.string.ui_system_default) }
    val s = state
    Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Surface(onClick = { choice = s?.getString("hdr_capture_mode", "native") ?: "native"; dialog = true },
                enabled = unlocked && s != null && !busy, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(appText(R.string.ui_hdr_capture_mode), style = MaterialTheme.typography.titleMedium)
                        Text(if(s == null) appText(R.string.ui_loading) else label(s.getString("hdr_capture_mode", "native")), style = MaterialTheme.typography.bodySmall)
                    }
                    Icon(Icons.Default.ChevronRight, null)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(appText(R.string.ui_keep_rgb_gain_maps), style = MaterialTheme.typography.titleMedium)
                    Text(appText(R.string.ui_preserve_brightness_data_for_each_color), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = s?.getBoolean("hdr_capture_rgb") == true, enabled = unlocked && s != null && !busy,
                    onCheckedChange = { save(Bundle().apply { putBoolean("hdr_capture_rgb", it) }) })
            }
            Text(appText(R.string.ui_applies_to_the_next_screenshot_high), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if(s != null) {
                val report = try { JSONObject(s.getString("hdr_capture_report", "")) } catch(_: Exception) { null }
                val status = when(report?.optString("status")) {
                    "rebuilt_hdr" -> appText(R.string.ui_last_capture_used_a_rebuilt_hdr)
                    "rebuilt_hdr_normal_fallback" -> appText(R.string.ui_last_capture_used_a_standard_hdr)
                    "rebuilt_hdr_system_precise" -> appText(R.string.ui_last_capture_used_the_system_hdr)
                    "captured_sdr_normal_fallback" -> appText(R.string.ui_last_capture_was_sdr)
                    "captured_sdr" -> appText(R.string.ui_no_usable_hdr_gain_detected)
                    "native_fallback" -> if(report?.optBoolean("systemPrecisionStarted") == true)
                        appText(R.string.ui_kept_the_original_system_screenshot)
                        else if(report?.optBoolean("preciseReadStarted") == true)
                        appText(R.string.ui_high_precision_capture_failed_saved_the) else appText(R.string.ui_high_precision_data_unavailable_saved_the)
                    "unsupported_native_retained" -> appText(R.string.ui_experimental_capture_unavailable_kept_the_original)
                    "native_gainmap_retained" -> appText(R.string.ui_kept_the_gain_map_supplied_by)
                    "neutral_gainmap_retained" -> appText(R.string.ui_kept_the_gain_map_standard_metadata)
                    "failed" -> appText(R.string.ui_both_capture_methods_failed)
                    "protected" -> appText(R.string.ui_the_system_handled_protected_content)
                    "native" -> appText(R.string.ui_used_the_standard_screenshot_method)
                    else -> appText(R.string.ui_no_screenshot_diagnostics_for_this_version)
                }
                Text(status, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall)
            }
            TextButton(enabled = unlocked && !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        val latest = withContext(Dispatchers.IO) {
                            val data = context.contentResolver.call(uri,"hdr_capture_settings",null,null) ?: error(appText(R.string.ui_no_diagnostics_received))
                            val body = JSONObject().put("version", "1.8.2_a").put("mode", data.getString("hdr_capture_mode"))
                                .put("rgb", data.getBoolean("hdr_capture_rgb")).put("captures", JSONArray(data.getString("hdr_capture_history", "[]"))).toString(2)
                            val name = "hdr-capture-${SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(Date())}.json"
                            val values = ContentValues().apply {
                                put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/MI-Capture-Plus/logs/"); put(MediaStore.MediaColumns.IS_PENDING, 1)
                            }
                            val file = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error(appText(R.string.ui_couldn_t_create_the_diagnostics_file))
                            try {
                                context.contentResolver.openOutputStream(file)?.use { it.write(body.toByteArray()) } ?: error(appText(R.string.ui_couldn_t_write_the_diagnostics_file))
                                check(context.contentResolver.update(file, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) > 0)
                            } catch(e: Exception) { context.contentResolver.delete(file, null, null); throw e }
                            data
                        }
                        state = latest
                        Toast.makeText(context,appText(R.string.ui_saved_to_download_mi_capture_plus),Toast.LENGTH_LONG).show()
                    } catch(e: CancellationException) { throw e }
                      catch(e: Exception) { error = e.message ?: appText(R.string.ui_couldn_t_export_diagnostics) }
                    finally { busy = false }
                }
            }) { Text(appText(R.string.ui_refresh_and_export_diagnostics)) }
            if(error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
    if(unlocked && dialog) WindowBlurDialog(appText(R.string.ui_hdr_capture_mode), appText(R.string.ui_if_screenshot_colors_look_wrong_try),
        appText(R.string.ui_save), appText(R.string.ui_cancel), confirmEnabled = !busy, content = {
            Column(Modifier.selectableGroup()) {
                listOf("native", "display", "compat").forEach { mode ->
                    Row(Modifier.fillMaxWidth().selectable(selected = choice == mode, role = Role.RadioButton,
                        onClick = { choice = mode }).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = choice == mode, onClick = null);Text(label(mode), Modifier.padding(start = 12.dp))
                    }
                }
            }
        }) { confirmed -> dialog = false; if(confirmed) save(Bundle().apply { putString("hdr_capture_mode", choice) }) }
}
