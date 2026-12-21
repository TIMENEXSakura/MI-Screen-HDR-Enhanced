package dev.local.miuihdr

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.*
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

private fun moduleReports(context: Context): List<ModuleCatalog.Report> {
    val nonce = UUID.randomUUID().toString()
    val script = context.assets.open("module-query.sh").bufferedReader().use { it.readText() }
    val proc = ProcessBuilder("su", "-c", "nonce=$nonce\n$script").redirectErrorStream(true).start()
    val text = try {
        if (!proc.waitFor(15, TimeUnit.SECONDS)) throw IOException("查询超时，请检查 Root 授权")
        if (proc.exitValue() != 0) throw IOException("暂时无法访问模块，请检查 Root 管理器和授权")
        proc.inputStream.bufferedReader().use { it.readText() }
    } finally {
        if (proc.isAlive) proc.destroyForcibly()
    }
    return ZipFile(context.applicationInfo.sourceDir).use { apk ->
        listOf(ModuleCatalog.HDR, ModuleCatalog.AUDIO).map { id ->
            val version = ModuleCatalog.bundled(apk, id)
            try { ModuleCatalog.parse(id, version, nonce, text) }
            catch (_: IOException) { ModuleCatalog.Report(id, version).apply { error = true } }
        }
    }
}

private val ModuleCatalog.Report.title: String
    get() = if (id == ModuleCatalog.HDR) "HDR 截屏" else "录屏增强"

private fun connection(source: String) = when (source) {
    "reply" -> "模块已回复"
    "legacy" -> "旧版已连接"
    else -> "读取安装信息"
}

private fun moduleState(state: String) = when (state) {
    "ready", "hal_loaded" -> "运行中"
    "reboot" -> "待重启"
    "waiting", "prepared" -> "等待启动验证"
    "disabled" -> "已禁用"
    "removing" -> "待移除"
    "failed" -> "启动失败"
    "stale" -> "加载状态已失效"
    else -> "已安装"
}

@Composable
internal fun ModulePanel(onInstall: (Boolean) -> Unit) {
    val context = LocalContext.current
    val lifecycle = (context as? ComponentActivity)?.lifecycle
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var reports by remember { mutableStateOf<List<ModuleCatalog.Report>>(emptyList()) }
    var failure by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<ModuleCatalog.Report?>(null) }
    val busy = MountJob.busy
    DisposableEffect(lifecycle) {
        var paused = false
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_PAUSE) paused = true
            if (e == Lifecycle.Event.ON_RESUME && paused && !loading) { paused = false; refresh++ }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    LaunchedEffect(refresh, busy) {
        if (busy) return@LaunchedEffect
        loading = true
        failure = ""
        selected = null
        try {
            reports = withContext(Dispatchers.IO) { moduleReports(context.applicationContext) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { reports = emptyList(); failure = e.message ?: "模块查询失败" }
        finally { loading = false }
    }
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceBright) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("底层模块", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                IconButton(onClick = { refresh++ }, enabled = !busy && !loading) {
                    Icon(Icons.Default.Refresh, "重新查询模块")
                }
            }
            if (failure.isNotEmpty()) Text(failure, color = MaterialTheme.colorScheme.error)
            reports.forEach { r ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        if (r.canUpdate()) FilledTonalButton(onClick = { selected = r }, enabled = !loading && !busy) {
                            Text(if (r.newest() == 0) "安装" else "更新")
                        }
                    }
                    val current = r.current
                    val next = r.pending
                    if (current != null) Text(moduleState(r.state) + "  " + current.label() + "  ·  " + connection(r.via),
                        style = MaterialTheme.typography.bodyMedium)
                    if (next != null) Text("待重启  " + next.label() + "  ·  " + connection(r.pendingVia),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    if (!r.error && current == null && next == null) Text("未安装")
                    if (r.error) Text("未能核对模块回复，请刷新重试", color = MaterialTheme.colorScheme.error)
                    val note = when {
                        r.blocked() -> ""
                        r.newest() > r.bundled.code -> " · 已有更高版本"
                        r.newest() == r.bundled.code && next == null -> " · 已是内置版本"
                        else -> ""
                    }
                    Text("内置 " + r.bundled.label() + note, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    selected?.let { r ->
        val audio = r.id == ModuleCatalog.AUDIO
        val action = if (r.newest() == 0) "安装" else "更新"
        WindowBlurDialog(title = action + r.title, confirmText = action, dismissText = "取消",
            confirmEnabled = !busy && !loading,
            text = "仅刷入" + r.title + " " + r.bundled.name + "。重启后加载，另一个模块保持原样。" +
                (if (r.pending != null) "会替换该模块的待生效版本。" else "") +
                (if (audio) "内录周期调整会影响其他使用相同内录通路的应用。若音频异常，请禁用录屏增强并重启。" else "将自动匹配本机显示库并备份原文件。")
        ) { yes ->
            selected = null
            if (yes && !MountJob.busy) onInstall(audio)
        }
    }
}
