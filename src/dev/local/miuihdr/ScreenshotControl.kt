package dev.local.miuihdr

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.*
import kotlinx.coroutines.*

/** A user-requested stop of Xiaomi's screenshot package, independent of mounting. */
internal object ScreenshotControl {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    var busy by mutableStateOf(false); private set
    fun stop(context: Context) {
        if (busy) return
        val app = context.applicationContext
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val process = ProcessBuilder("su", "-c", "/system/bin/am force-stop --user all com.miui.screenshot")
                        .redirectErrorStream(true).start()
                    val output = process.inputStream.bufferedReader().use { it.readText().takeLast(1500) }
                    if (process.waitFor() == 0) appText(R.string.ui_screenshots_closed_it_will_restart_on)
                    else appText(R.string.ui_couldn_t_close_screenshots_1_s_2, output.ifBlank { appText(R.string.root_denied) })
                } catch (e: Exception) { appText(R.string.ui_couldn_t_close_screenshots_1_s, e.message ?: appText(R.string.root_denied)) }
            }
            busy = false
            Toast.makeText(app, result, Toast.LENGTH_LONG).show()
        }
    }
}
