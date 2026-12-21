package dev.local.miuihdr

import android.app.Application
import android.app.LocaleManager
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

private lateinit var application: Application

class CaptureApp : Application() {
    override fun onCreate() {
        super.onCreate()
        application = this
    }
}

// For manager code that also formats messages outside a composition.
internal fun appText(@StringRes id: Int, vararg args: Any?): String =
    if (args.isEmpty()) application.getString(id) else application.getString(id, *args)

@Composable
internal fun LanguageSetting() {
    val manager = LocalContext.current.getSystemService(LocaleManager::class.java) ?: return
    val current = manager.applicationLocales
    val tag = if (current.isEmpty) "" else if (current[0]?.language == "zh") "zh-CN" else "en"
    val options = listOf("" to appText(R.string.language_system), "zh-CN" to "简体中文", "en" to "English")
    var open by remember { mutableStateOf(false) }
    Card(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        ListItem(headlineContent = { Text(appText(R.string.language_title)) },
            supportingContent = { Text(options.first { it.first == tag }.second) })
    }
    if (open) {
        var selected by remember(tag) { mutableStateOf(tag) }
        WindowBlurDialog(appText(R.string.language_title), appText(R.string.language_help),
            appText(R.string.language_apply), appText(R.string.language_cancel),
            content = {
                Column(Modifier.selectableGroup()) {
                    options.forEach { (code, label) ->
                        Row(Modifier.fillMaxWidth().selectable(selected == code, role = Role.RadioButton,
                            onClick = { selected = code }).padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected == code, onClick = null)
                            Text(label, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }) { apply ->
            open = false
            if (apply && selected != tag) manager.applicationLocales = LocaleList.forLanguageTags(selected)
        }
    }
}
