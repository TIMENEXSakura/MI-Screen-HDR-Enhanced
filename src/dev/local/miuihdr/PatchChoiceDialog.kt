package dev.local.miuihdr

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

private fun PatchChoice.Site.evidence(): String = when {
    semantic() -> appText(R.string.ui_screenshot_function_and_brightness_checks_match)
    else -> appText(R.string.ui_instructions_match_but_function_details_are)
}
private fun PatchChoice.Site.details(): String = buildString {
    appendLine(appText(R.string.ui_library) + path())
    if (loaded()) appendLine(appText(R.string.ui_loaded_by_the_display_service))
    appendLine(appText(R.string.ui_function) + symbol().takeUnless { it == "unavailable" }.orEmpty().ifEmpty { appText(R.string.ui_no_symbol) })
    appendLine(appText(R.string.ui_file_offset) + offset())
    appendLine(appText(R.string.ui_elf_virtual_address) + address())
    appendLine(appText(R.string.ui_status) + if (patched()) appText(R.string.ui_patched) else appText(R.string.ui_original_instructions))
    append("SHA-256  " + sha())
}
private fun PatchChoice.Item.note(previous: String?): String = listOfNotNull(
    if (token() == previous) appText(R.string.ui_previous_selection) else null,
    when {
        !available() -> appText(R.string.ui_another_location_is_already_patched)
        site().patched() -> appText(R.string.ui_current_patch)
        recommended() -> appText(R.string.ui_recommended)
        else -> null
    }
).joinToString(" · ")

@Composable
internal fun PatchChoiceDialog(prompt: MountJob.Decision, export: (String) -> Unit) {
    val options = prompt.options
    val previous = options.firstOrNull { it.available() && it.token() == prompt.previous }?.token()
    var selected by rememberSaveable(options.first().token()) { mutableStateOf(previous) }
    var expanded by rememberSaveable(options.first().token()) { mutableStateOf<String?>(null) }
    val chosen = options.firstOrNull { it.token() == selected && it.available() }
    fun cancel() { prompt.answer.complete(null) }
    AlertDialog(
        onDismissRequest = { cancel() },
        title = { Text(appText(R.string.ui_select_a_patch_location)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(appText(R.string.ui_found_1_s_possible_locations_a, options.size))
                if (options.none { it.recommended() }) {
                    Text(appText(R.string.ui_there_isn_t_enough_information_to), Modifier.padding(top = 8.dp))
                }
                Column(Modifier.selectableGroup()) {
                    options.forEachIndexed { index, item ->
                        val site = item.site()
                        val open = expanded == item.token()
                        HorizontalDivider(Modifier.padding(vertical = 10.dp))
                        Row(
                            Modifier.fillMaxWidth().selectable(
                                selected = selected == item.token(), enabled = item.available(),
                                role = Role.RadioButton, onClick = { selected = item.token() }
                            ).heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected == item.token(), null, enabled = item.available())
                            Column(Modifier.padding(start = 10.dp).weight(1f)) {
                                Text(appText(R.string.ui_location_1_s_2_s_2, index+1, site.offset()), style = MaterialTheme.typography.titleSmall)
                                Text(site.path().substringAfterLast('/'))
                                Text(site.evidence(), style = MaterialTheme.typography.bodySmall)
                                val note = item.note(previous)
                                if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        TextButton(onClick = { expanded = if (open) null else item.token() }) {
                            Text(if (open) appText(R.string.ui_hide_details) else appText(R.string.ui_show_details))
                        }
                        if (open) Text(site.details(), style = MaterialTheme.typography.bodySmall)
                    }
                }
                OutlinedButton(onClick = {
                    export(buildString {
                        appendLine(appText(R.string.ui_mi_capture_plus_1_8_2))
                        options.forEachIndexed { i, item ->
                            appendLine()
                            appendLine(appText(R.string.ui_location_1_s_2_s, i+1, item.note(previous)))
                            appendLine(item.site().evidence())
                            appendLine(item.site().details())
                        }
                    })
                }, modifier = Modifier.fillMaxWidth()) { Text(appText(R.string.ui_export_report)) }
            }
        },
        dismissButton = { TextButton(onClick = { cancel() }) { Text(appText(R.string.ui_cancel)) } },
        confirmButton = {
            Button(enabled = chosen != null, onClick = { chosen?.let { prompt.answer.complete(it.token()) } }) {
                Text(if (MountJob.isExport) appText(R.string.ui_confirm_and_export) else appText(R.string.ui_apply_patch))
            }
        }
    )
}
