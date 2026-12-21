package dev.local.miuihdr

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.math.BigDecimal

@Composable
internal fun CaptureRatioSettings(unlocked: Boolean) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("ui_options", Context.MODE_PRIVATE) }
    var automatic by remember { mutableStateOf(prefs.getBoolean("capture_ratio_auto", true)) }
    var mode by remember { mutableStateOf(prefs.getString("capture_ratio_mode",
        if (!automatic || prefs.contains("capture_ratio")) "force" else "offset").let { if (it == "offset") "offset" else "force" }) }
    var offset by remember { mutableFloatStateOf(prefs.getFloat("capture_ratio_offset", 0f)) }
    var forced by remember { mutableFloatStateOf(prefs.getFloat("capture_ratio", 4f)) }
    var editing by rememberSaveable { mutableStateOf(false) }
    fun failed() { Toast.makeText(context, appText(R.string.ui_couldn_t_save_try_again), Toast.LENGTH_SHORT).show() }
    Text(appText(R.string.ui_hdr_brightness_ratio), style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 12.dp))
    Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(appText(R.string.ui_adjust_hdr_ratio), style = MaterialTheme.typography.titleMedium)
                    Text(if (automatic) appText(R.string.ui_automatic_keep_the_original_ratio_or)
                        else if (mode == "offset") appText(R.string.ui_adjust_the_current_ratio_by_1, signedRatio(offset))
                        else appText(R.string.ui_always_use_1_s, formatRatio(forced)),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = !automatic, enabled = unlocked, onCheckedChange = { enabled ->
                    if (enabled) editing = true
                    else if (prefs.edit().putBoolean("capture_ratio_auto", true).commit()) automatic = true
                    else failed()
                })
            }
            if (!automatic) TextButton(enabled = unlocked, onClick = { editing = true }) { Text(appText(R.string.ui_adjust_mode_and_value)) }
            Text(appText(R.string.ui_changes_the_highlights_in_hdr_screenshots),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (unlocked && editing) CaptureRatioDialog(mode, offset, forced) { selected, adjustment, fixed ->
        if (selected == null) editing = false
        else if (prefs.edit().putBoolean("capture_ratio_auto", false)
                .putString("capture_ratio_mode", selected).putFloat("capture_ratio_offset", adjustment)
                .putFloat("capture_ratio", fixed).commit()) {
            mode = selected; offset = adjustment; forced = fixed; automatic = false; editing = false
        } else { editing = false; failed() }
    }
}

@Composable
private fun CaptureRatioDialog(initialMode: String, initialOffset: Float, initialForced: Float,
                               onResult: (String?, Float, Float) -> Unit) {
    var mode by rememberSaveable { mutableStateOf(initialMode) }
    var offset by rememberSaveable { mutableStateOf(formatRatio(initialOffset)) }
    var forced by rememberSaveable { mutableStateOf(formatRatio(initialForced)) }
    val relative = mode == "offset"
    val input = if (relative) offset else forced
    val value = input.toFloatOrNull()
    val low = if (relative) -9999f else 1f
    val high = if (relative) 9999f else 10000f
    val valid = value != null && value.isFinite() && value in low..high
    // Immutable values let the dialog commit exactly what was confirmed before its exit animation.
    val selectedMode = mode
    val selectedOffset = if (relative && valid) value!! else initialOffset
    val selectedForced = if (!relative && valid) value!! else initialForced
    fun update(text: String) { if (relative) offset = text else forced = text }
    WindowBlurDialog(title = appText(R.string.ui_adjust_hdr_ratio), text = appText(R.string.ui_choose_how_to_adjust_brightness_changes),
        confirmText = appText(R.string.ui_apply), dismissText = appText(R.string.ui_cancel), confirmEnabled = valid,
        content = {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RatioMode("offset", mode, appText(R.string.ui_relative_adjustment), appText(R.string.ui_add_to_or_subtract_from_the)) { mode = it }
                RatioMode("force", mode, appText(R.string.ui_fixed_ratio), appText(R.string.ui_use_the_same_hdr_to_sdr)) { mode = it }
            }
            OutlinedTextField(value = input, onValueChange = ::update, singleLine = true,
                label = { Text(if (relative) appText(R.string.ui_offset) else appText(R.string.ui_fixed_hdr_to_sdr_ratio)) },
                supportingText = { Text(if (!valid) appText(R.string.ui_enter_a_number_from_1_s, low, high)
                    else if (relative) appText(R.string.ui_at_4_1_gives_5_and)
                    else appText(R.string.ui_for_example_set_4_to_use)) },
                isError = !valid, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { update(formatRatio((value!! - .25f).coerceAtLeast(low))) },
                    enabled = valid && value!! > low) {
                    Icon(Icons.Default.Remove, appText(R.string.ui_decrease_by_0_25), Modifier.size(18.dp)); Text(" 0.25")
                }
                OutlinedButton(onClick = { update(formatRatio((value!! + .25f).coerceAtMost(high))) },
                    enabled = valid && value!! < high) {
                    Icon(Icons.Default.Add, appText(R.string.ui_increase_by_0_25), Modifier.size(18.dp)); Text(" 0.25")
                }
            }
        }) { confirmed ->
        onResult(if (confirmed && valid) selectedMode else null, selectedOffset, selectedForced)
    }
}

@Composable
private fun RatioMode(id: String, selected: String, title: String, description: String,
                      onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected = selected == id, role = Role.RadioButton,
        onClick = { onSelect(id) }).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected == id, onClick = null)
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun formatRatio(value: Float): String = if (value.isFinite()) BigDecimal(value.toString()).stripTrailingZeros().toPlainString() else value.toString()
private fun signedRatio(value: Float): String = if (value >= 0) "+${formatRatio(value)}" else formatRatio(value)
