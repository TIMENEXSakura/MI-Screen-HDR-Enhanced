/* SPDX-License-Identifier: GPL-3.0-only
 * Home, install, flash and about layouts adapted from SukiSU Nova (GPL-3.0),
 * commit df84920b20a925fd1135530f6e403361ad494d7b. See assets/UI-SOURCE.txt.
 * UI framework: Google / AndroidX Jetpack Compose Material 3 Expressive.
 */
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
package dev.local.miuihdr

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val RELEASE = "1.8.2_a"
private const val PROJECT = "https://github.com/TIMENEXSakura/MI-Capture-Plus"

@Composable
internal fun ManagerScaffold(title: String, onBack: (() -> Unit)? = null,
                            actions: @Composable RowScope.() -> Unit = {},
                            bottomSpace: Int = 24, collapse: Boolean = false,
                            content: @Composable ColumnScope.() -> Unit) {
    val behavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    if (collapse) LaunchedEffect(behavior.state.heightOffsetLimit) {
        behavior.state.heightOffset = behavior.state.heightOffsetLimit
    }
    Scaffold(containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            LargeFlexibleTopAppBar(title = { Text(title) },
                navigationIcon = { if (onBack != null) IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, appText(R.string.ui_back))
                } }, actions = actions, scrollBehavior = behavior,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer),
                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        }, contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).nestedScroll(behavior.nestedScrollConnection)
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            content()
            Spacer(Modifier.navigationBarsPadding().height(bottomSpace.dp))
        }
    }
}

@Composable
internal fun ManagerHome(onModuleInstall: (Boolean) -> Unit, onInstall: () -> Unit, onTest: () -> Unit, onSettings: () -> Unit,
                         onAbout: () -> Unit, onLog: () -> Unit) {
    val context = LocalContext.current
    val hdrReady = LocalModules.current.active(ModuleCatalog.HDR)
    var confirmReload by remember(hdrReady) { mutableStateOf(false) }
    val screenshotVersion = remember { try {
        context.packageManager.getPackageInfo("com.miui.screenshot", 0).versionName ?: "—"
    } catch (_: Exception) { appText(R.string.ui_not_detected) } }
    val haptic = LocalHapticFeedback.current
    ManagerScaffold(appText(R.string.app_name), bottomSpace = 108, actions = {
        TooltipBox(positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
            tooltip = { PlainTooltip { Text(appText(R.string.ui_restart_screenshots)) } }, state = rememberTooltipState()) {
            IconButton(onClick = { if (!ScreenshotControl.busy) confirmReload = true },
                enabled = hdrReady && !ScreenshotControl.busy && !confirmReload) {
                if(ScreenshotControl.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(Icons.Default.PowerSettingsNew, appText(R.string.ui_restart_screenshots))
            }
        }
        IconButton(onClick = onAbout) { Icon(Icons.Default.Info, appText(R.string.ui_about)) }
    }) {
        val foreground = MaterialTheme.colorScheme.onPrimary
        Surface(onClick = { haptic.performHapticFeedback(HapticFeedbackType.VirtualKey); onInstall() },
            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.primary, contentColor = foreground) {
            Column(Modifier.fillMaxWidth().drawBehind {
                val color = foreground.copy(alpha = .18f)
                val center = Offset(size.width - 36.dp.toPx(), 32.dp.toPx())
                val stroke = 2.dp.toPx()
                drawCircle(color, 112.dp.toPx(), center, style = Stroke(stroke))
                drawCircle(color, 84.dp.toPx(), center, style = Stroke(stroke,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 8.dp.toPx()))))
                drawCircle(color, 56.dp.toPx(), center, style = Stroke(stroke))
                drawCircle(color, 18.dp.toPx(), center)
            }.heightIn(min = 188.dp).padding(22.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Surface(color = foreground, contentColor = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(50)) {
                    Text("API 102", Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (MountJob.busy) appText(R.string.ui_1_s_in_progress, MountJob.actionName) else appText(R.string.ui_hdr_screenshots),
                        style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (MountJob.busy) MountJob.phase else appText(R.string.ui_install_or_export_the_screenshot_module),
                            modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp))
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HomeTile(Icons.Default.HdrOn, appText(R.string.ui_hdr_test), Modifier.weight(1f), onTest)
            HomeTile(Icons.Default.Tune, appText(R.string.ui_settings), Modifier.weight(1f), onSettings)
        }
        ModulePanel(onModuleInstall)
        Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceBright) {
            Column {
                InfoRow(appText(R.string.ui_app_version), "$RELEASE · 186")
                InfoRow(appText(R.string.ui_framework), "LSPosed · API 102")
                InfoRow(appText(R.string.ui_device), Build.MODEL)
                InfoRow(appText(R.string.ui_system), "Android ${Build.VERSION.RELEASE}")
                InfoRow(appText(R.string.ui_screenshots), screenshotVersion, last = true)
            }
        }
        Segments {
            ManagerLink(appText(R.string.ui_activity_log), appText(R.string.ui_view_installation_and_export_logs), Icons.Default.Terminal, true, onLog)
            ManagerLink(appText(R.string.ui_about), appText(R.string.ui_project_and_licenses), Icons.Default.Info, false, onAbout)
        }
    }
    if (hdrReady && confirmReload) WindowBlurDialog(
        title = appText(R.string.ui_restart_screenshots),
        text = appText(R.string.ui_unsaved_edits_will_be_lost_the),
        confirmText = appText(R.string.ui_close_screenshots),
        dismissText = appText(R.string.ui_cancel)
    ) { confirmed ->
        confirmReload = false
        if (confirmed && !ScreenshotControl.busy) ScreenshotControl.stop(context)
    }
}

@Composable
private fun HomeTile(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceBright) {
        Column(Modifier.height(88.dp).padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Icon(icon, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String, last: Boolean = false) {
    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
            textAlign = TextAlign.End, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (!last) HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
}

@Composable
private fun Segments(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
}

@Composable
private fun ManagerLink(title: String, summary: String?, icon: ImageVector, first: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(topStart = if(first) 22.dp else 4.dp,
        topEnd = if(first) 22.dp else 4.dp, bottomStart = if(first) 4.dp else 22.dp,
        bottomEnd = if(first) 4.dp else 22.dp), color = MaterialTheme.colorScheme.surfaceBright) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                Icon(icon, null, Modifier.padding(10.dp).size(20.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
        }
    }
}

@Composable
internal fun ManagerInstall(onBack: () -> Unit, onInstall: (Uri?) -> Unit) {
    val context = LocalContext.current
    var method by rememberSaveable { mutableIntStateOf(0) }
    var selectedUri by rememberSaveable { mutableStateOf<String?>(null) }
    var fileName by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri != null) {
            selectedUri = uri.toString(); method = 1
            try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            fileName = try { context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if(it.moveToFirst()) it.getString(0) else null
            } } catch (_: Exception) { null }
        }
    }
    ManagerScaffold(appText(R.string.ui_install_or_export), onBack, collapse = true) {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            InstallOption(appText(R.string.ui_install_on_this_device), appText(R.string.ui_find_and_back_up_the_display), method == 0) { method = 0 }
            InstallOption(appText(R.string.ui_export_from_an_so_file), appText(R.string.ui_build_a_module_for_the_system), method == 1) {
                method = 1; picker.launch(arrayOf("*/*"))
            }
        }
        if(method == 1) Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceBright,
            onClick = { picker.launch(arrayOf("*/*")) }) {
            Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(Icons.Default.InsertDriveFile, null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(fileName ?: if(selectedUri != null) appText(R.string.ui_original_library_selected) else appText(R.string.ui_no_file_selected), style = MaterialTheme.typography.titleSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(appText(R.string.ui_tap_to_choose_another_file), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
            }
        }
        Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceBright) {
            Column {
                if (method == 1) {
                    InfoRow(appText(R.string.ui_saved_to), "Download/MI-Capture-Plus")
                    InfoRow(appText(R.string.ui_compatible_with), appText(R.string.ui_the_original_device_and_system_version))
                    InfoRow(appText(R.string.ui_installation), appText(R.string.ui_open_the_zip_in_the_target), last = true)
                } else {
                    InfoRow(appText(R.string.ui_mount_method), appText(R.string.ui_selected_for_your_root_environment))
                    InfoRow(appText(R.string.ui_original_library), appText(R.string.ui_backed_up_automatically_and_kept_if))
                    InfoRow(appText(R.string.ui_after_installation), appText(R.string.ui_restart_to_load_the_module), last = true)
                }
            }
        }
        Button(onClick = { onInstall(if(method == 1) Uri.parse(selectedUri!!) else null) },
            enabled = !MountJob.busy && (method == 0 || selectedUri != null), modifier = Modifier.fillMaxWidth()) {
            Text(if (method == 1) appText(R.string.ui_patch_and_export) else appText(R.string.ui_install))
        }
    }
}

@Composable
private fun InstallOption(title: String, summary: String, selected: Boolean, onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val border by animateColorAsState(if(selected) MaterialTheme.colorScheme.primary else Color.Transparent, label = "install_method_border")
    val background by animateColorAsState(if(selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceBright,
        label = "install_method_color")
    Surface(selected = selected, onClick = { haptic.performHapticFeedback(HapticFeedbackType.VirtualKey); onClick() },
        modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = background, border = BorderStroke(2.dp, border)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected, onClick = null)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun ManagerFlash(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val snapshot = MountJob.text
    var exportText by remember { mutableStateOf("") }
    var preparingExport by remember { mutableStateOf(false) }
    val displayedProgress by animateFloatAsState(MountJob.progress / 100f,
        animationSpec = tween(220), label = "installation_progress")
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if(uri != null) scope.launch {
            val error = withContext(Dispatchers.IO) { try {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(exportText) }
                    ?: error(appText(R.string.ui_couldn_t_create_the_log_file))
                null
            } catch(e: Exception) { e.message ?: appText(R.string.ui_couldn_t_write_the_file) } }
            Toast.makeText(context, error ?: appText(R.string.ui_log_saved), Toast.LENGTH_SHORT).show()
        }
    }
    MountJob.decision?.let { pending ->
        PatchChoiceDialog(pending) { report ->
            exportText = report
            save.launch("HDR-$RELEASE-candidates.txt")
        }
    }
    LaunchedEffect(snapshot, scroll.maxValue) { if(MountJob.busy) scroll.animateScrollTo(scroll.maxValue) }
    Scaffold(containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = { TopAppBar(title = { Text(if(MountJob.busy) appText(R.string.ui_1_s_in_progress, MountJob.actionName) else if(MountJob.success) appText(R.string.ui_1_s_complete, MountJob.actionName) else appText(R.string.ui_1_s_log, MountJob.actionName)) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, appText(R.string.ui_back)) } },
            actions = { IconButton(onClick = {
                preparingExport = true
                scope.launch {
                    try {
                        exportText = withContext(Dispatchers.IO) { MountJob.exportLog(context) }
                        save.launch("MI-Capture-Plus-$RELEASE-${MountJob.mode}.txt")
                    } catch (e: Exception) {
                        Toast.makeText(context, appText(R.string.ui_couldn_t_read_the_full_log, e.message), Toast.LENGTH_LONG).show()
                    } finally { preparingExport = false }
                }
            }, enabled = snapshot.isNotEmpty() && !preparingExport) { Icon(Icons.Default.Save, appText(R.string.ui_save_full_log)) } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) },
        floatingActionButton = { if(!MountJob.busy) ExtendedFloatingActionButton(onClick = onBack,
            icon = { Icon(Icons.Default.Check, null) }, text = { Text(appText(R.string.ui_done)) }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if(MountJob.busy || MountJob.status != null) {
                LinearProgressIndicator(progress = { displayedProgress }, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(MountJob.phase, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Text("${MountJob.progress}%", style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary)
                }
            }
            if(!MountJob.busy && MountJob.status != null) Text(MountJob.status!!, style = MaterialTheme.typography.bodyMedium)
            if(!MountJob.busy && MountJob.success && MountJob.isExport && MountJob.generatedZip != null) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(appText(R.string.ui_saved_to_1_s, MountJob.generatedZip), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if(MountJob.truncated) Text(appText(R.string.ui_showing_recent_entries_use_the_save),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Surface(modifier = Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceBright, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(if(snapshot.isEmpty()) appText(R.string.ui_no_activity_yet_nopen_the_screenshot) else snapshot,
                        Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp).padding(bottom = 80.dp),
                        style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
internal fun ManagerAbout(onBack: () -> Unit) {
    val context = LocalContext.current
    ManagerScaffold(appText(R.string.ui_about), onBack) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary) {
            Column(Modifier.fillMaxWidth().heightIn(min = 240.dp).padding(24.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.onPrimary,
                    contentColor = MaterialTheme.colorScheme.primary) {
                    Icon(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(64.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(appText(R.string.app_name), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black)
                    if (appText(R.string.app_name) != "MI Capture Plus") Text("MI Capture Plus", style = MaterialTheme.typography.bodyMedium)
                    Text("$RELEASE · LSPosed API 102", style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                }
            }
        }
        Segments {
            ManagerLink(appText(R.string.ui_source_code), appText(R.string.ui_code_build_instructions_and_updates), Icons.Default.Code, true) { openLink(context, PROJECT) }
            ManagerLink(appText(R.string.ui_report_an_issue), appText(R.string.ui_share_logs_and_device_details), Icons.Default.BugReport, false) { openLink(context, "$PROJECT/issues") }
        }
        Text(appText(R.string.ui_licenses_and_credits), Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary)
        Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceBright) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Credit("Google / AndroidX", appText(R.string.ui_ui_and_design_system_based_on))
                Credit("SukiSU Nova", appText(R.string.ui_parts_of_home_installation_logs_about))
                Credit("LSPosed", appText(R.string.ui_module_api_102_see_the_repository))
                Credit("MaterialKolor · libjpeg-turbo", appText(R.string.ui_dynamic_colors_and_high_quality_jpeg))
                Credit(appText(R.string.ui_hdr_test_photo), "Mishaal Rahman · Ultra HDR Samples (CC BY 4.0)")
            }
        }
        Segments {
            ManagerLink(appText(R.string.ui_gpl_3_0_license), appText(R.string.ui_source_code_and_third_party_notices), Icons.Default.Description, true) {
                openLink(context, "$PROJECT/blob/v$RELEASE/LICENSE")
            }
            ManagerLink(appText(R.string.ui_ui_source), "SukiSU Nova · GitHub", Icons.Default.OpenInNew, false) {
                openLink(context, "https://github.com/SukiSU-Nova/SukiSU-Nova")
            }
        }
    }
}

@Composable
private fun Credit(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun openLink(context: Context, url: String) {
    try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    catch(_: Exception) { Toast.makeText(context, appText(R.string.ui_no_browser_available), Toast.LENGTH_SHORT).show() }
}
