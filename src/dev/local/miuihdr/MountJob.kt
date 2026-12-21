package dev.local.miuihdr

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.SystemClock
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import java.io.Closeable
import java.io.File
import java.util.Locale
import java.util.Date
import java.text.SimpleDateFormat

/** One application-lifetime install/export job, with a full on-disk log and bounded UI tail. */
internal object MountJob {
    private const val LOG_LIMIT = 96000
    private const val LOG_FILE = "last-install.log"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    var busy by mutableStateOf(false); private set
    var success by mutableStateOf(false); private set
    var status by mutableStateOf<String?>(null); private set
    var phase by mutableStateOf(appText(R.string.ui_preparing)); private set
    var progress by mutableIntStateOf(0); private set
    var text by mutableStateOf(""); private set
    var truncated by mutableStateOf(false); private set
    var logLocation by mutableStateOf<String?>(null); private set
    var mode by mutableStateOf("install"); private set
    var generatedZip by mutableStateOf<String?>(null); private set
    val isExport: Boolean get() = mode == "export"
    val actionName: String get() = if (isExport) appText(R.string.ui_export) else if (mode == "submix") appText(R.string.ui_recorder_installation) else appText(R.string.ui_install)
    val completedPhase: String get() = if (isExport) appText(R.string.ui_export_complete) else appText(R.string.ui_installation_complete)
    class Decision(val options: List<PatchChoice.Item>, val previous: String?) {
        val answer = CompletableDeferred<String?>()
    }
    var decision by mutableStateOf<Decision?>(null); private set
    private const val CANCELLED = -2
    private var incompleteLog = false
    /** A diagnostic write failure must never abandon a still-running root installer. */
    private class InstallLog(file: File) : Closeable {
        private val writer = file.bufferedWriter()
        val visible = StringBuilder()
        val controls = mutableListOf<String>()
        var lastUiFlush = 0L
        var warned = false
        var rootStarted = false
        var failureExplained = false
        var failure: String? = null; private set
        fun append(value: String) {
            if (failure != null) return
            try { writer.appendLine(value); writer.flush() }
            catch (e: Exception) { failure = e.message ?: appText(R.string.ui_couldn_t_write_the_log) }
        }
        override fun close() {
            try { writer.close() } catch (e: Exception) { failure = failure ?: e.message ?: appText(R.string.ui_couldn_t_close_the_log) }
        }
    }
    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
    private fun stageName(value: String): String? = when(value) {
        "STAGE=prepare" -> appText(R.string.ui_preparing); "STAGE=discover" -> appText(R.string.ui_scanning); "STAGE=library" -> appText(R.string.ui_library_found)
        "STAGE=offset" -> appText(R.string.ui_offset_found); "STAGE=patch" -> appText(R.string.ui_patching)
        "STAGE=install" -> appText(R.string.ui_installing_the_patched_module); "STAGE=complete" -> appText(R.string.ui_installation_complete)
        "STAGE=export" -> appText(R.string.ui_exporting_the_patched_module); "STAGE=export_complete" -> appText(R.string.ui_export_complete); else -> null
    }
    private fun appendUi(displayed: String) {
        val combined = text + displayed
        truncated = truncated || combined.length > LOG_LIMIT
        text = combined.takeLast(LOG_LIMIT)
    }
    private fun control(value: String) {
        InstallProgress.parse(value)?.let {
            if (it.percent >= progress) {
                progress = InstallProgress.advance(progress, it.percent)
                phase = it.phase
            }
        }
        stageName(value)?.let { phase = it }
        if (value.startsWith("GENERATED_ZIP=")) {
            generatedZip = value.removePrefix("GENERATED_ZIP=").trim().takeIf { it.isNotEmpty() }
        }
    }
    private fun timestamp(started: Long): String {
        val elapsed = SystemClock.elapsedRealtime() - started
        return String.format(Locale.ROOT, "[%02d:%02d.%03d] ", elapsed / 60000, elapsed / 1000 % 60, elapsed % 1000)
    }
    private suspend fun flushUi(writer: InstallLog, prefs: SharedPreferences, force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - writer.lastUiFlush < 100) return
        if (writer.controls.isEmpty() && writer.visible.isEmpty()) return
        val controls = writer.controls.toList(); writer.controls.clear()
        val visible = writer.visible.toString(); writer.visible.setLength(0)
        withContext(Dispatchers.Main) {
            val previous = progress; val previousPhase = phase
            controls.forEach(::control)
            appendUi(visible)
            if (writer.failure != null) incompleteLog = true
            if (progress != previous || phase != previousPhase || controls.any { it.startsWith("GENERATED_ZIP=") }) prefs.edit()
                .putInt("last_job_progress", progress).putString("last_job_phase", phase)
                .putString("last_job_detail", text).putInt("install_log_ui_version", 3)
                .putString("last_job_generated_zip", generatedZip)
                .putBoolean("last_job_log_incomplete", incompleteLog).apply()
        }
        writer.lastUiFlush = SystemClock.elapsedRealtime()
    }
    private suspend fun emit(writer: InstallLog, prefs: SharedPreferences, started: Long, value: String) {
        val event = InstallProgress.parse(value)
        val stamp = timestamp(started)
        val body = event?.let { "[${it.percent}%] ${it.phase}" } ?: stageName(value)?.let { appText(R.string.ui_stage_1_s, it) } ?: value
        writer.append(stamp + body)
        if (value == "STAGE=prepare") writer.rootStarted = true
        if (value.startsWith(appText(R.string.ui_user_log_failed))) writer.failureExplained = true
        if (event != null || stageName(value) != null || value.startsWith("GENERATED_ZIP=")) writer.controls.add(value)
        // Keep stage summaries, selected library details and the root manager's install output.
        InstallProgress.userLine(value)?.let { writer.visible.append(it).append('\n') }
        if (!writer.warned && writer.failure != null) {
            writer.warned = true
            writer.visible.append(appText(R.string.ui_detailed_logging_failed_waiting_for_the, actionName))
        }
        flushUi(writer, prefs, value.startsWith(appText(R.string.ui_stage)))
    }
    private fun publishLog(context: Context): String {
        val folder = "${Environment.DIRECTORY_DOWNLOADS}/MI-Capture-Plus/logs"
        val name = "$mode-1.8.2_a-${SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(Date())}.txt"
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error(appText(R.string.ui_couldn_t_create_a_log_in))
        try {
            resolver.openOutputStream(uri)?.use { output ->
                if (incompleteLog) output.write(exportLog(context).toByteArray(Charsets.UTF_8))
                else File(context.filesDir, LOG_FILE).inputStream().use { it.copyTo(output) }
            } ?: error(appText(R.string.ui_couldn_t_write_a_log_to))
            check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) > 0) { appText(R.string.ui_log_not_fully_saved) }
            return "$folder/$name"
        } catch (e: Exception) {
            try { resolver.delete(uri, null, null) } catch (_: Exception) { }
            throw e
        }
    }
    /** Called on an IO dispatcher by the export action. */
    fun exportLog(context: Context): String = File(context.filesDir, LOG_FILE).let {
        if (incompleteLog) appText(R.string.ui_only_the_end_of_the_log, text)
        else if (it.isFile) it.readText() else text
    }
    fun start(context: Context, uri: Uri?, audio: Boolean = false) {
        if (busy) return
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("local_status", Context.MODE_PRIVATE)
        val log = File(app.filesDir, LOG_FILE)
        val started = SystemClock.elapsedRealtime()
        mode = if (audio) "submix" else if (uri == null) "install" else "export"
        busy = true; success = false; text = ""; truncated = false; incompleteLog = false; logLocation = null; generatedZip = null; status = null; phase = appText(R.string.ui_preparing); progress = 0
        prefs.edit().putString("last_job_mode", mode).putBoolean("job_in_progress", true).putBoolean("last_job_success", false)
            .putInt("last_job_progress", 0).putString("last_job_phase", phase).putString("last_job_detail", "")
            .putBoolean("last_job_log_incomplete", false).putString("last_job_log_location", null)
            .putString("last_job_generated_zip", null)
            .putInt("install_log_ui_version", 3).putString("last_job_result", appText(R.string.ui_1_s_incomplete, actionName)).apply()
        scope.launch {
            var imported: File? = null
            var installLog: InstallLog? = null
            try {
                val result = withContext(Dispatchers.IO) {
                    InstallLog(log).also { installLog = it }.use { writer ->
                        try {
                        emit(writer, prefs, started, appText(R.string.ui_user_log_preparing_1_s_checking, actionName))
                        if (uri != null) {
                            val length = try { app.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                                if (it.moveToFirst() && !it.isNull(0)) it.getLong(0).takeIf { n -> n > 0 } else null
                            } } catch (_: Exception) { null }
                            emit(writer, prefs, started, appText(R.string.ui_user_log_reading_the_selected_so, if (length != null) appText(R.string.so_size, length) else appText(R.string.so_unknown)))
                            emit(writer, prefs, started, appText(R.string.ui_progress_1_preparing))
                            imported = File.createTempFile("original-", ".so", app.cacheDir)
                            app.contentResolver.openInputStream(uri).use { input ->
                                requireNotNull(input) { appText(R.string.ui_couldn_t_read_the_selected_file) }
                                imported!!.outputStream().use { output ->
                                    val buffer = ByteArray(32768); var total = 0L; var reported = 1
                                    while (true) { val n = input.read(buffer); if (n < 0) break
                                        total += n; require(total <= 128L * 1024 * 1024) { appText(R.string.ui_the_so_file_exceeds_128_mb) }; output.write(buffer, 0, n)
                                        val percent = length?.let { (total * 4 / it).coerceIn(1, 4).toInt() } ?: 1
                                        if (percent > reported) {
                                            emit(writer, prefs, started, appText(R.string.ui_read_1_s_of_2_s, total, length))
                                            emit(writer, prefs, started, appText(R.string.ui_progress_1_s_preparing, percent)); reported = percent
                                        }
                                    }
                                    emit(writer, prefs, started, appText(R.string.ui_user_log_read_the_original_so, total))
                                }
                            }
                        } else emit(writer, prefs, started, if (audio) appText(R.string.ui_user_log_checking_the_device_audio) else appText(R.string.ui_user_log_detecting_the_display_library))
                        emit(writer, prefs, started, appText(R.string.ui_progress_4_preparing))
                        emit(writer, prefs, started, appText(R.string.ui_user_log_requesting_root_access_for, actionName))
                        flushUi(writer, prefs, true)
                        val apk = app.applicationInfo.sourceDir
                        val hdrScope = if (!audio && prefs.getBoolean("capture_hdr_global", false)) " --global-hdr" else ""
                        val command = "export PATH=/system/bin:/system/xbin:/data/adb/ksu/bin:/data/adb/ap/bin:/data/adb/magisk; MI_CAPTURE_LANG=${Lang.pick("zh", "en")} CLASSPATH=${quote(apk)} /system/bin/app_process /system/bin dev.local.miuihdr.RootSetup ${quote(apk)} $mode${imported?.let { " " + quote(it.absolutePath) } ?: ""}$hdrScope"
                        var answer: String? = null
                        var code: Int
                        while (true) {
                            val reply = answer?.let { " --confirm=" + quote(it) } ?: ""
                            val process = ProcessBuilder("su", "-c", command + reply).redirectErrorStream(true).start()
                            val rows = mutableListOf<String>()
                            process.inputStream.bufferedReader().use { reader ->
                                while (true) {
                                    val next = reader.readLine() ?: break
                                    if (next.startsWith(PatchChoice.PREFIX)) rows.add(next)
                                    emit(writer, prefs, started, next)
                                }
                            }
                            code = process.waitFor()
                            if (code != PatchChoice.WAIT) break
                            check(answer == null && rows.size in 2..32) { appText(R.string.ui_incomplete_results_scan_again) }
                            val items = rows.map { PatchChoice.parse(it) }
                            val prompt = Decision(items, prefs.getString("confirmed_site_$mode", null))
                            flushUi(writer, prefs, true)
                            withContext(Dispatchers.Main) { decision = prompt }
                            answer = try { prompt.answer.await() } finally {
                                withContext(Dispatchers.Main) { decision = null }
                            }
                            if (answer == null) {
                                code = CANCELLED
                                emit(writer, prefs, started, appText(R.string.ui_user_log_selection_canceled_no_patches))
                                break
                            }
                            check(items.any { it.available() && it.token() == answer }) { appText(R.string.ui_invalid_selection) }
                            emit(writer, prefs, started, appText(R.string.ui_user_log_checking_the_selected_location))
                        }
                        if (code != CANCELLED) {
                            emit(writer, prefs, started, appText(R.string.ui_1_s_exited_with_code_2, actionName, code))
                            if (code != 0 && !writer.failureExplained) {
                                val reason = if (writer.rootStarted) appText(R.string.ui_1_s_stopped_unexpectedly, actionName) else appText(R.string.ui_couldn_t_start_1_s_check, actionName)
                                emit(writer, prefs, started, appText(R.string.ui_user_log_failed_1_s_exit, reason, code))
                            }
                            if (code == 0) prefs.edit().putString("confirmed_site_$mode", answer).apply()
                        }
                        code
                        } finally { flushUi(writer, prefs, true) }
                    }
                }
                success = result == 0 && (!isExport || !generatedZip.isNullOrEmpty())
                progress = InstallProgress.finish(progress, success)
                if (success) phase = completedPhase
                status = when {
                    result == CANCELLED -> appText(R.string.ui_1_s_canceled_system_libraries_are, actionName)
                    success && isExport -> appText(R.string.ui_module_exported_install_it_on_the)
                    success && audio -> appText(R.string.ui_recording_module_installed_restart_to_activate)
                    success -> appText(R.string.ui_screenshot_module_installed_restart_to_activate)
                    result == 0 && isExport -> appText(R.string.ui_export_incomplete_no_file_path_was)
                    else -> appText(R.string.ui_1_s_stopped_at_2_s_2, actionName, phase, progress)
                }
            } catch (e: Exception) {
                success = false; progress = InstallProgress.finish(progress, false)
                status = appText(R.string.ui_1_s_stopped_at_2_s, actionName, phase, progress, e.message ?: appText(R.string.task_failed))
            } finally {
                incompleteLog = incompleteLog || installLog == null || installLog?.failure != null
                if (incompleteLog) status = appText(R.string.ui_1_s_the_log_is_incomplete, status)
                val summary = timestamp(started) + (status ?: appText(R.string.ui_1_s_result_unknown, actionName))
                withContext(Dispatchers.IO) {
                    try { log.appendText(summary + "\n") } catch (_: Exception) { }
                    imported?.delete()
                }
                appendUi((status ?: appText(R.string.ui_1_s_result_unknown, actionName)) + "\n")
                try {
                    logLocation = withContext(Dispatchers.IO) { publishLog(app) }
                    appendUi(if (incompleteLog) appText(R.string.ui_partial_log_saved_to_1_s, logLocation) else appText(R.string.ui_full_log_saved_to_1_s, logLocation))
                } catch (e: Exception) {
                    appendUi(appText(R.string.ui_couldn_t_automatically_save_the_full, e.message))
                }
                busy = false
                prefs.edit().putString("last_job_result", status).putString("last_job_detail", text)
                    .putString("last_job_log_location", logLocation).putInt("install_log_ui_version", 3)
                    .putBoolean("last_job_success", success).putBoolean("job_in_progress", false)
                    .putBoolean("last_job_log_incomplete", incompleteLog)
                    .putString("last_job_generated_zip", generatedZip)
                    .putInt("last_job_progress", progress).putString("last_job_phase", phase)
                    .apply { if (mode == "install" && success) putString("installed_version", "1.6.9") }.apply()
            }
        }
    }
    fun restore(context: Context) {
        if (busy || text.isNotEmpty()) return
        val p = context.getSharedPreferences("local_status", Context.MODE_PRIVATE)
        val hasJob = p.contains("last_job_mode")
        fun key(current: String, legacy: String) = if (hasJob) current else legacy
        mode = p.getString("last_job_mode", "install")?.takeIf { it == "export" || it == "submix" } ?: "install"
        text = p.getString(key("last_job_detail", "detail"), "") ?: ""
        status = p.getString(key("last_job_result", "result"), null)
        incompleteLog = p.getBoolean(key("last_job_log_incomplete", "last_install_log_incomplete"), false)
        logLocation = p.getString(key("last_job_log_location", "last_install_log_location"), null)
        generatedZip = if (hasJob) p.getString("last_job_generated_zip", null) else null
        val interrupted = p.getBoolean(key("job_in_progress", "install_in_progress"), false)
        if (p.getInt("install_log_ui_version", 0) < 3 || interrupted) {
            val log = File(context.filesDir, LOG_FILE)
            if (log.isFile) try {
                val selected = StringBuilder()
                log.forEachLine { line ->
                    val content = line.substringAfter("] ", line)
                    val visible = InstallProgress.userLine(content)
                    if (visible != null) selected.append(visible).append('\n')
                    else if (content.startsWith("LIBRARY_SELECTED=")) selected.append(appText(R.string.ui_target_library)).append(content.removePrefix("LIBRARY_SELECTED=")).append('\n')
                }
                text = selected.toString().takeLast(LOG_LIMIT)
            } catch (_: Exception) { text = appText(R.string.ui_export_the_full_log_with_the) }
            else text = appText(R.string.ui_see_the_last_1_s_result, actionName)
        }
        success = p.getBoolean(key("last_job_success", "last_install_success"), false) && !interrupted
        progress = if (success) 100 else p.getInt(key("last_job_progress", "last_install_progress"), 0).coerceIn(0, 99)
        phase = if (success) completedPhase else p.getString(key("last_job_phase", "last_install_phase"), appText(R.string.ui_preparing)) ?: appText(R.string.ui_preparing)
        if (interrupted) status = appText(R.string.ui_the_previous_1_s_stopped_at, actionName, progress)
    }
}
