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
        if (!proc.waitFor(15, TimeUnit.SECONDS)) throw IOException(appText(R.string.ui_request_timed_out_check_root_access))
        if (proc.exitValue() != 0) throw IOException(appText(R.string.ui_can_t_read_module_status_check))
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
    get() = if (id == ModuleCatalog.HDR) appText(R.string.ui_hdr_screenshots) else appText(R.string.ui_recording_enhancements)

private fun connection(source: String) = when (source) {
    "reply" -> appText(R.string.ui_connected)
    "legacy" -> appText(R.string.ui_legacy_module_connected)
    else -> appText(R.string.ui_installed_version)
}

private fun moduleState(state: String) = when (state) {
    "ready", "hal_loaded" -> appText(R.string.ui_active)
    "reboot" -> appText(R.string.ui_restart_required)
    "waiting", "prepared" -> appText(R.string.ui_waiting_for_startup_checks)
    "disabled" -> appText(R.string.ui_disabled)
    "removing" -> appText(R.string.ui_pending_removal)
    "failed" -> appText(R.string.ui_failed_to_start)
    "stale" -> appText(R.string.ui_status_out_of_date)
    else -> appText(R.string.ui_installed)
}

// Only the manager process reads root status. The host apps receive a boolean.
internal object ModuleAccess {
    @Volatile private var current = emptyList<ModuleCatalog.Report>()

    @Synchronized fun read(context: Context): List<ModuleCatalog.Report> {
        try {
            return moduleReports(context).also { current = it }
        } catch (e: Exception) {
            current = emptyList()
            throw e
        }
    }

    @JvmStatic fun check(context: Context, id: String): Boolean =
        try { read(context).any { it.id == id && it.active() } } catch (_: Exception) { false }

    @JvmStatic fun requireActive(id: String) {
        kotlin.check(current.any { it.id == id && it.active() }) { appText(R.string.module_inactive) }
    }
}

internal class Modules(val reports: List<ModuleCatalog.Report>, val loading: Boolean,
                       val failure: String, val refresh: () -> Unit) {
    fun report(id: String) = reports.firstOrNull { it.id == id }
    fun active(id: String) = !loading && report(id)?.active() == true
}

internal val LocalModules = compositionLocalOf<Modules> { error("Missing module state") }

@Composable
internal fun rememberModules(): Modules {
    val context = LocalContext.current
    val lifecycle = (context as? ComponentActivity)?.lifecycle
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var reports by remember { mutableStateOf<List<ModuleCatalog.Report>>(emptyList()) }
    var failure by remember { mutableStateOf("") }
    val busy = MountJob.busy
    DisposableEffect(lifecycle) {
        var paused = false
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_PAUSE) paused = true
            if (e == Lifecycle.Event.ON_RESUME && paused && !loading) { paused = false; loading = true; refresh++ }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    LaunchedEffect(refresh, busy) {
        if (busy) { loading = true; return@LaunchedEffect }
        loading = true
        failure = ""
        try {
            reports = withContext(Dispatchers.IO) { ModuleAccess.read(context.applicationContext) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { reports = emptyList(); failure = e.message ?: appText(R.string.ui_couldn_t_check_module_status) }
        finally { loading = false }
    }
    return Modules(reports, loading, failure) { loading = true; refresh++ }
}

@Composable
internal fun ModuleNotice(vararg ids: String) {
    val modules = LocalModules.current
    val missing = ids.filterNot { modules.active(it) }
    if (missing.isEmpty()) return
    if (modules.loading) {
        Text(appText(R.string.module_checking), style = MaterialTheme.typography.bodyMedium)
        return
    }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.errorContainer) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(appText(R.string.module_inactive), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = modules.refresh) { Text(appText(R.string.module_retry)) }
            }
            missing.forEach { id ->
                val r = modules.report(id)
                val name = appText(if (id == ModuleCatalog.HDR) R.string.ui_hdr_screenshots
                    else R.string.ui_recording_enhancements)
                val message = when {
                    r == null || r.error -> R.string.module_unknown
                    r.state == "disabled" -> R.string.module_disabled
                    r.state == "removing" -> R.string.module_removing
                    r.pending != null || r.state == "reboot" -> R.string.module_pending
                    r.current == null -> R.string.module_missing
                    else -> R.string.module_failed
                }
                if (id == ModuleCatalog.HDR && ModuleCatalog.AUDIO in ids) {
                    Text(appText(R.string.module_hdr_scope), style = MaterialTheme.typography.labelLarge)
                }
                Text(appText(message, name), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
internal fun ModulePanel(onInstall: (Boolean) -> Unit) {
    val modules = LocalModules.current
    val reports = modules.reports
    val loading = modules.loading
    val failure = modules.failure
    val busy = MountJob.busy
    var selected by remember(reports, loading) { mutableStateOf<ModuleCatalog.Report?>(null) }
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceBright) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(appText(R.string.ui_system_modules), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                IconButton(onClick = modules.refresh, enabled = !busy && !loading) {
                    Icon(Icons.Default.Refresh, appText(R.string.ui_refresh_module_status))
                }
            }
            if (failure.isNotEmpty()) Text(failure, color = MaterialTheme.colorScheme.error)
            reports.forEach { r ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        if (r.canUpdate()) FilledTonalButton(onClick = { selected = r }, enabled = !loading && !busy) {
                            Text(if (r.newest() == 0) appText(R.string.ui_install) else appText(R.string.ui_update))
                        }
                    }
                    val current = r.current
                    val next = r.pending
                    if (current != null) Text(moduleState(r.state) + "  " + current.label() + "  ·  " + connection(r.via),
                        style = MaterialTheme.typography.bodyMedium)
                    if (next != null) Text(appText(R.string.ui_pending_restart) + next.label() + "  ·  " + connection(r.pendingVia),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    if (!r.error && current == null && next == null) Text(appText(R.string.ui_not_installed))
                    if (r.error) Text(appText(R.string.ui_couldn_t_verify_the_module_refresh), color = MaterialTheme.colorScheme.error)
                    val note = when {
                        r.blocked() -> ""
                        r.newest() > r.bundled.code -> appText(R.string.ui_a_newer_version_is_installed)
                        r.newest() == r.bundled.code && next == null -> appText(R.string.ui_up_to_date)
                        else -> ""
                    }
                    Text(appText(R.string.ui_bundled_version) + r.bundled.label() + note, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    selected?.let { r ->
        val audio = r.id == ModuleCatalog.AUDIO
        val action = if (r.newest() == 0) appText(R.string.ui_install) else appText(R.string.ui_update)
        WindowBlurDialog(title = appText(if (r.newest() == 0) R.string.module_install_title else R.string.module_update_title, r.title), confirmText = action, dismissText = appText(R.string.ui_cancel),
            confirmEnabled = !busy && !loading,
            text = appText(R.string.module_install_body, r.title, r.bundled.name) + "\n\n" +
                (if (r.pending != null) appText(R.string.ui_this_replaces_the_pending_update) + "\n\n" else "") +
                (if (audio) appText(R.string.ui_the_buffer_change_also_affects_other) else appText(R.string.ui_the_app_will_find_and_back))
        ) { yes ->
            selected = null
            if (yes && !MountJob.busy) onInstall(audio)
        }
    }
}
