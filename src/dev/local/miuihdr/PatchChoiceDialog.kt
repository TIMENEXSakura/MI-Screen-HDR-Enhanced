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
    semantic() -> "截屏函数和亮度判断逻辑均匹配"
    else -> "指令特征匹配，缺少可核对的函数信息"
}
private fun PatchChoice.Site.details(): String = buildString {
    appendLine("库文件  " + path())
    if (loaded()) appendLine("显示进程已加载此库")
    appendLine("函数  " + symbol().takeUnless { it == "unavailable" }.orEmpty().ifEmpty { "无符号" })
    appendLine("文件偏移  " + offset())
    appendLine("ELF 虚拟地址  " + address())
    appendLine("当前状态  " + if (patched()) "已修补" else "原始指令")
    append("SHA-256  " + sha())
}
private fun PatchChoice.Item.note(previous: String?): String = listOfNotNull(
    if (token() == previous) "上次选择" else null,
    when {
        !available() -> "已有其他位置被修补"
        site().patched() -> "当前修补位置"
        recommended() -> "推荐"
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
        title = { Text("选择修补位置") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text("找到 ${options.size} 个位置。选错可能导致截屏异常或系统无法正常启动。不确定时，请先导出报告。")
                if (options.none { it.recommended() }) {
                    Text("现有信息不足以推荐其中一个位置。", Modifier.padding(top = 8.dp))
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
                                Text("位置 ${index+1}  ·  ${site.offset()}", style = MaterialTheme.typography.titleSmall)
                                Text(site.path().substringAfterLast('/'))
                                Text(site.evidence(), style = MaterialTheme.typography.bodySmall)
                                val note = item.note(previous)
                                if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        TextButton(onClick = { expanded = if (open) null else item.token() }) {
                            Text(if (open) "收起详情" else "查看详情")
                        }
                        if (open) Text(site.details(), style = MaterialTheme.typography.bodySmall)
                    }
                }
                OutlinedButton(onClick = {
                    export(buildString {
                        appendLine("HDR 截图增强 1.6.7 · 修补位置分析")
                        options.forEachIndexed { i, item ->
                            appendLine()
                            appendLine("位置 ${i+1}  ${item.note(previous)}")
                            appendLine(item.site().evidence())
                            appendLine(item.site().details())
                        }
                    })
                }, modifier = Modifier.fillMaxWidth()) { Text("导出分析报告") }
            }
        },
        dismissButton = { TextButton(onClick = { cancel() }) { Text("取消") } },
        confirmButton = {
            Button(enabled = chosen != null, onClick = { chosen?.let { prompt.answer.complete(it.token()) } }) {
                Text(if (MountJob.isExport) "确认并导出" else "确认修补")
            }
        }
    )
}
