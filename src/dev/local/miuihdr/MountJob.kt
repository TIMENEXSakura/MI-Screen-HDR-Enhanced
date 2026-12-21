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
    var phase by mutableStateOf("开始阶段"); private set
    var progress by mutableIntStateOf(0); private set
    var text by mutableStateOf(""); private set
    var truncated by mutableStateOf(false); private set
    var logLocation by mutableStateOf<String?>(null); private set
    var mode by mutableStateOf("install"); private set
    var generatedZip by mutableStateOf<String?>(null); private set
    val isExport: Boolean get() = mode == "export"
    val actionName: String get() = if (isExport) "导出" else if (mode == "submix") "安装录屏增强" else "安装"
    val completedPhase: String get() = if (isExport) "导出完成" else "刷入完成"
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
            catch (e: Exception) { failure = e.message ?: "无法写入日志文件" }
        }
        override fun close() {
            try { writer.close() } catch (e: Exception) { failure = failure ?: e.message ?: "无法关闭日志文件" }
        }
    }
    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
    private fun stageName(value: String): String? = when(value) {
        "STAGE=prepare" -> "开始阶段"; "STAGE=discover" -> "扫描阶段"; "STAGE=library" -> "获取到库"
        "STAGE=offset" -> "获取到偏移量"; "STAGE=patch" -> "开始修补"
        "STAGE=install" -> "修补完成，正在刷入"; "STAGE=complete" -> "刷入完成"
        "STAGE=export" -> "修补完成，正在导出"; "STAGE=export_complete" -> "导出完成"; else -> null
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
        val body = event?.let { "[${it.percent}%] ${it.phase}" } ?: stageName(value)?.let { "阶段：$it" } ?: value
        writer.append(stamp + body)
        if (value == "STAGE=prepare") writer.rootStarted = true
        if (value.startsWith("USER_LOG=未完成：")) writer.failureExplained = true
        if (event != null || stageName(value) != null || value.startsWith("GENERATED_ZIP=")) writer.controls.add(value)
        // Keep stage summaries, selected library details and the root manager's install output.
        InstallProgress.userLine(value)?.let { writer.visible.append(it).append('\n') }
        if (!writer.warned && writer.failure != null) {
            writer.warned = true
            writer.visible.append("详细日志写入失败，正在等待实际${actionName}结果。\n")
        }
        flushUi(writer, prefs, value.startsWith("[阶段 "))
    }
    private fun publishLog(context: Context): String {
        val folder = "${Environment.DIRECTORY_DOWNLOADS}/MI-Screen-HDR-Enhanced/logs"
        val name = "$mode-1.8.1-${SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(Date())}.txt"
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("无法创建下载目录日志")
        try {
            resolver.openOutputStream(uri)?.use { output ->
                if (incompleteLog) output.write(exportLog(context).toByteArray(Charsets.UTF_8))
                else File(context.filesDir, LOG_FILE).inputStream().use { it.copyTo(output) }
            } ?: error("无法写入下载目录日志")
            check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) > 0) { "日志文件未能完成保存" }
            return "$folder/$name"
        } catch (e: Exception) {
            try { resolver.delete(uri, null, null) } catch (_: Exception) { }
            throw e
        }
    }
    /** Called on an IO dispatcher by the export action. */
    fun exportLog(context: Context): String = File(context.filesDir, LOG_FILE).let {
        if (incompleteLog) "注意：日志文件写入曾失败，以下为界面保留的日志末尾，并非完整记录。\n\n$text"
        else if (it.isFile) it.readText() else text
    }
    fun start(context: Context, uri: Uri?, audio: Boolean = false) {
        if (busy) return
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("local_status", Context.MODE_PRIVATE)
        val log = File(app.filesDir, LOG_FILE)
        val started = SystemClock.elapsedRealtime()
        mode = if (audio) "submix" else if (uri == null) "install" else "export"
        busy = true; success = false; text = ""; truncated = false; incompleteLog = false; logLocation = null; generatedZip = null; status = null; phase = "开始阶段"; progress = 0
        prefs.edit().putString("last_job_mode", mode).putBoolean("job_in_progress", true).putBoolean("last_job_success", false)
            .putInt("last_job_progress", 0).putString("last_job_phase", phase).putString("last_job_detail", "")
            .putBoolean("last_job_log_incomplete", false).putString("last_job_log_location", null)
            .putString("last_job_generated_zip", null)
            .putInt("install_log_ui_version", 3).putString("last_job_result", "${actionName}尚未完成").apply()
        scope.launch {
            var imported: File? = null
            var installLog: InstallLog? = null
            try {
                val result = withContext(Dispatchers.IO) {
                    InstallLog(log).also { installLog = it }.use { writer ->
                        try {
                        emit(writer, prefs, started, "USER_LOG=准备${actionName}，检查输入文件并请求 Root 权限。")
                        if (uri != null) {
                            val length = try { app.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                                if (it.moveToFirst() && !it.isNull(0)) it.getLong(0).takeIf { n -> n > 0 } else null
                            } } catch (_: Exception) { null }
                            emit(writer, prefs, started, "USER_LOG=读取选定的原始 SO：${length?.let { "文件大小 $it 字节" } ?: "文件提供方未返回总大小，将按实际读取字节检查"}。")
                            emit(writer, prefs, started, "PROGRESS=1|开始阶段")
                            imported = File.createTempFile("original-", ".so", app.cacheDir)
                            app.contentResolver.openInputStream(uri).use { input ->
                                requireNotNull(input) { "无法读取所选文件" }
                                imported!!.outputStream().use { output ->
                                    val buffer = ByteArray(32768); var total = 0L; var reported = 1
                                    while (true) { val n = input.read(buffer); if (n < 0) break
                                        total += n; require(total <= 128L * 1024 * 1024) { "SO 文件超过 128 MB" }; output.write(buffer, 0, n)
                                        val percent = length?.let { (total * 4 / it).coerceIn(1, 4).toInt() } ?: 1
                                        if (percent > reported) {
                                            emit(writer, prefs, started, "已读取原始 SO：$total / $length 字节。")
                                            emit(writer, prefs, started, "PROGRESS=$percent|开始阶段"); reported = percent
                                        }
                                    }
                                    emit(writer, prefs, started, "USER_LOG=原始 SO 读取完成：$total 字节。")
                                }
                            }
                        } else emit(writer, prefs, started, if (audio) "USER_LOG=仅安装录屏增强，检查本机内录服务。" else "USER_LOG=输入方式：自动查找本机截屏所需的运行库。")
                        emit(writer, prefs, started, "PROGRESS=4|开始阶段")
                        emit(writer, prefs, started, "USER_LOG=请求 Root 权限，准备${actionName}。")
                        flushUi(writer, prefs, true)
                        val apk = app.applicationInfo.sourceDir
                        val hdrScope = if (!audio && prefs.getBoolean("capture_hdr_global", false)) " --global-hdr" else ""
                        val command = "export PATH=/system/bin:/system/xbin:/data/adb/ksu/bin:/data/adb/ap/bin:/data/adb/magisk; CLASSPATH=${quote(apk)} /system/bin/app_process /system/bin dev.local.miuihdr.RootSetup ${quote(apk)} $mode${imported?.let { " " + quote(it.absolutePath) } ?: ""}$hdrScope"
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
                            check(answer == null && rows.size in 2..32) { "候选信息不完整，请重新扫描。" }
                            val items = rows.map { PatchChoice.parse(it) }
                            val prompt = Decision(items, prefs.getString("confirmed_site_$mode", null))
                            flushUi(writer, prefs, true)
                            withContext(Dispatchers.Main) { decision = prompt }
                            answer = try { prompt.answer.await() } finally {
                                withContext(Dispatchers.Main) { decision = null }
                            }
                            if (answer == null) {
                                code = CANCELLED
                                emit(writer, prefs, started, "USER_LOG=已取消选择，未写入任何补丁。")
                                break
                            }
                            check(items.any { it.available() && it.token() == answer }) { "选择无效。" }
                            emit(writer, prefs, started, "USER_LOG=正在重新扫描，核对所选位置和文件校验值。")
                        }
                        if (code != CANCELLED) {
                            emit(writer, prefs, started, "${actionName}进程退出码：$code（0 表示成功）。")
                            if (code != 0 && !writer.failureExplained) {
                                val reason = if (writer.rootStarted) "${actionName}进程提前结束" else "Root ${actionName}进程未能启动，请检查 Root 授权"
                                emit(writer, prefs, started, "USER_LOG=未完成：$reason（退出码 $code）；具体错误请查看完整日志。")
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
                    result == CANCELLED -> "已取消${actionName}，没有改动系统库。"
                    success && isExport -> "挂载模块已导出，可在对应设备及系统版本上安装。"
                    success && audio -> "录屏增强已刷入，重启设备后加载。"
                    success -> "HDR 截屏已刷入，重启设备后加载。"
                    result == 0 && isExport -> "导出未完成：未收到生成包的保存路径。请查看完整日志。"
                    else -> "${actionName}未完成，停留在“$phase”（$progress%）。请查看下方失败原因。"
                }
            } catch (e: Exception) {
                success = false; progress = InstallProgress.finish(progress, false)
                status = "${actionName}未完成，停留在“$phase”（$progress%）：${e.message ?: "无法启动任务"}"
            } finally {
                incompleteLog = incompleteLog || installLog == null || installLog?.failure != null
                if (incompleteLog) status = "$status 日志文件保存不完整，请查看当前界面记录。"
                val summary = timestamp(started) + (status ?: "${actionName}结果未确认")
                withContext(Dispatchers.IO) {
                    try { log.appendText(summary + "\n") } catch (_: Exception) { }
                    imported?.delete()
                }
                appendUi((status ?: "${actionName}结果未确认") + "\n")
                try {
                    logLocation = withContext(Dispatchers.IO) { publishLog(app) }
                    appendUi(if (incompleteLog) "日志已保存（记录不完整）：$logLocation\n" else "完整日志已保存：$logLocation\n")
                } catch (e: Exception) {
                    appendUi("完整日志自动保存失败：${e.message}；可使用右上角保存按钮。\n")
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
                    else if (content.startsWith("LIBRARY_SELECTED=")) selected.append("目标库：").append(content.removePrefix("LIBRARY_SELECTED=")).append('\n')
                }
                text = selected.toString().takeLast(LOG_LIMIT)
            } catch (_: Exception) { text = "完整记录可使用右上角保存按钮导出。" }
            else text = "上次${actionName}结果见上方状态。"
        }
        success = p.getBoolean(key("last_job_success", "last_install_success"), false) && !interrupted
        progress = if (success) 100 else p.getInt(key("last_job_progress", "last_install_progress"), 0).coerceIn(0, 99)
        phase = if (success) completedPhase else p.getString(key("last_job_phase", "last_install_phase"), "开始阶段") ?: "开始阶段"
        if (interrupted) status = "上次${actionName}记录中断，结果未知（$progress%）。请查看日志。"
    }
}
