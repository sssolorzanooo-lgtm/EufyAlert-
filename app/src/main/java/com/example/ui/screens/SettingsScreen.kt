package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.DiagnosticLogger
import com.example.data.UserPreferences
import com.example.notifications.NotificationAccessHelper
import com.example.ui.components.AppUpdatesSettingsCard
import com.example.ui.components.BundleTriggerWordsCard
import com.example.ui.components.RestrictedSettingsGuideDialog
import com.example.ui.components.RingerIconPickerCard
import com.example.ui.components.formatWindowDuration
import com.example.updates.AppReleaseInfo
import com.example.updates.AppUpdateStatus
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.ClearEmerald
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.InfoSky
import com.example.ui.theme.InfoSkyContainer
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SteelBorder

private val DEFAULT_WINDOW_PRESETS = listOf(15, 30, 45, 60, 120, 300)
private val SETTLE_DELAY_PRESETS = listOf(2, 3, 5, 8, 10, 12, 14)
private val AUTO_DELETE_DAY_PRESETS = listOf(1, 2, 3, 7, 14, 30, 0)

@Composable
fun SettingsScreen(
    hasNotificationPermission: Boolean,
    hasNotificationAccess: Boolean,
    preferences: UserPreferences,
    dismissedCount: Int,
    onPermissionResult: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onToggleAutoNotify: (Boolean) -> Unit,
    onToggleAutoDismissOriginals: (Boolean) -> Unit,
    onSelectSettleDelay: (Int) -> Unit,
    onSelectDefaultWindow: (Int) -> Unit,
    onChangeContinueWindow: (Int) -> Unit,
    onChangeMaxShadeRows: (Int) -> Unit,
    onToggleOverflowLink: (Boolean) -> Unit,
    onToggleCompactGrid: (Boolean) -> Unit,
    onSendShadePreview: () -> Unit,
    onBackupDevices: () -> Unit,
    onRestoreDevices: () -> Unit,
    onOpenSaveThumbnails: () -> Unit,
    onSelectAutoDeleteDays: (Int) -> Unit,
    onClearDismissed: () -> Unit,
    onAddTriggerWord: (String) -> Unit,
    onRemoveTriggerWord: (String) -> Unit,
    onResetTriggerWords: () -> Unit,
    onToggleDiagnosticLogging: (Boolean) -> Unit = {},
    onClearDiagnosticLog: () -> Unit = {},
    onDiagnosticLogCopied: (Boolean) -> Unit = {},
    onSelectRingerIcon: (String) -> Unit = {},
    isIgnoringBatteryOptimizations: Boolean = false,
    onRequestBatteryOptimization: () -> Unit = {},
    updateStatus: AppUpdateStatus = AppUpdateStatus.Idle,
    onCheckForUpdates: () -> Unit = {},
    onDownloadUpdate: (AppReleaseInfo) -> Unit = {},
    onOpenInstallPermissionSettings: () -> Unit = {},
    onInstallDownloadedUpdate: () -> Unit = {},
    scrollToUpdatesToken: Int = 0,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    LaunchedEffect(scrollToUpdatesToken) {
        if (scrollToUpdatesToken > 0) {
            val lastIndex = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
            listState.animateScrollToItem(lastIndex)
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        onPermissionResult()
    }
    var showDisclaimerDialog by remember { mutableStateOf(false) }
    var showDiagnosticsDialog by remember { mutableStateOf(false) }
    var showRestrictedGuide by remember { mutableStateOf(false) }
    var diagnosticsLogText by remember { mutableStateOf("") }

    if (showRestrictedGuide) {
        RestrictedSettingsGuideDialog(
            onOpenAppInfo = { NotificationAccessHelper.openAppInfoSettings(context) },
            onOpenNotificationAccess = onOpenNotificationAccess,
            onDismiss = { showRestrictedGuide = false }
        )
    }

    fun copyDiagnosticsToClipboard() {
        val text = DiagnosticLogger.readLogText(context)
        if (text.isNotBlank()) {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("EufyAlert diagnostic log", text))
            onDiagnosticLogCopied(true)
        } else {
            onDiagnosticLogCopied(false)
        }
    }

    if (showDiagnosticsDialog) {
        AlertDialog(
            onDismissRequest = { showDiagnosticsDialog = false },
            containerColor = SlateSurface,
            title = {
                Text(
                    text = stringResource(R.string.settings_diagnostics_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 380.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(ObsidianCanvas)
                        .border(1.dp, SteelBorder, RoundedCornerShape(12.dp))
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(
                        text = diagnosticsLogText.ifBlank {
                            stringResource(R.string.settings_diagnostics_empty)
                        },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("diagnostics_log_text")
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { copyDiagnosticsToClipboard() },
                    modifier = Modifier.testTag("diagnostics_dialog_copy_button")
                ) {
                    Text(
                        text = stringResource(R.string.settings_diagnostics_copy),
                        color = InfoSky
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showDiagnosticsDialog = false },
                    modifier = Modifier.testTag("diagnostics_dialog_close_button")
                ) {
                    Text(
                        text = "Close",
                        color = SignalAmber
                    )
                }
            }
        )
    }

    if (showDisclaimerDialog) {
        AlertDialog(
            onDismissRequest = { showDisclaimerDialog = false },
            containerColor = SlateSurface,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = null,
                    tint = ClearEmerald
                )
            },
            title = {
                Text(
                    text = stringResource(R.string.settings_compliance_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = ClearEmerald,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.settings_compliance_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { showDisclaimerDialog = false },
                    modifier = Modifier.testTag("disclaimer_dialog_close_button")
                ) {
                    Text(
                        text = "Close",
                        color = SignalAmber
                    )
                }
            }
        )
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .testTag("settings_screen")
    ) {
        item(key = "settings_header") {
            Column {
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // System notification status & shade preview (top of Settings)
        item(key = "notifications_card") {
            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SteelBorder, RoundedCornerShape(20.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (hasNotificationPermission) EmeraldContainer else AmberContainer)
                        ) {
                            Icon(
                                imageVector = if (hasNotificationPermission) Icons.Rounded.CheckCircle else Icons.Rounded.NotificationsActive,
                                contentDescription = null,
                                tint = if (hasNotificationPermission) ClearEmerald else SignalAmber,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.settings_notif_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (hasNotificationPermission) "Ready to post grouped previews" else "Permission needed for shade alerts",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (hasNotificationPermission) ClearEmerald else SignalAmber
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-post summarized notifications",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Mirror completed bundles into your Android drawer",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = preferences.autoNotifyEnabled,
                            onCheckedChange = onToggleAutoNotify,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = ObsidianCanvas,
                                checkedTrackColor = SignalAmber
                            ),
                            modifier = Modifier.testTag("settings_autonotify_switch")
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    if (!hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Button(
                            onClick = {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SignalAmber,
                                contentColor = ObsidianCanvas
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("grant_notification_permission_button")
                        ) {
                            Text(stringResource(R.string.settings_grant_permission))
                        }
                    } else {
                        Button(
                            onClick = onSendShadePreview,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AmberContainer,
                                contentColor = SignalAmber
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("send_shade_preview_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NotificationsActive,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.settings_send_test))
                        }
                    }
                }
            }
        }

        // Notification Access & Auto-Dismiss card
        item(key = "listener_access_card") {
            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        1.dp,
                        if (hasNotificationAccess) ClearEmerald.copy(alpha = 0.4f) else SignalAmber.copy(alpha = 0.45f),
                        RoundedCornerShape(20.dp)
                    )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (hasNotificationAccess) EmeraldContainer else AmberContainer)
                        ) {
                            Icon(
                                imageVector = if (hasNotificationAccess) Icons.Rounded.CheckCircle else Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                tint = if (hasNotificationAccess) ClearEmerald else SignalAmber,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Notification Access",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (hasNotificationAccess) {
                                    "Enabled — watching apps active in Rules"
                                } else {
                                    "Required to read & dismiss Eufy alerts"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (hasNotificationAccess) ClearEmerald else SignalAmber
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-dismiss original alerts",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Clear originals only after EufyAlert posts the bundled summary",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = preferences.autoDismissOriginals,
                            onCheckedChange = onToggleAutoDismissOriginals,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = ObsidianCanvas,
                                checkedTrackColor = SignalAmber
                            ),
                            modifier = Modifier.testTag("settings_autodismiss_switch")
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = "Thumbnail settle wait (early exit on image)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Waits up to ${preferences.thumbnailSettleSeconds}s per alert for a picture before adding it to the bundle.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        SETTLE_DELAY_PRESETS.forEach { sec ->
                            val selected = preferences.thumbnailSettleSeconds == sec
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectSettleDelay(sec) },
                                label = { Text("${sec}s") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AmberContainer,
                                    selectedLabelColor = SignalAmber
                                ),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("settle_delay_${sec}s")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = onOpenNotificationAccess,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (hasNotificationAccess) AmberContainer else SignalAmber,
                            contentColor = if (hasNotificationAccess) SignalAmber else ObsidianCanvas
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("open_notification_access_button")
                    ) {
                        Text(
                            text = if (hasNotificationAccess) "Manage Notification Access" else "Enable Notification Access"
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    TextButton(
                        onClick = { showRestrictedGuide = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("settings_restricted_help_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                            contentDescription = null,
                            tint = SignalAmber,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.restricted_guide_link),
                            style = MaterialTheme.typography.labelMedium,
                            color = SignalAmber
                        )
                    }
                }
            }
        }

        // Background use / battery optimization card
        item(key = "battery_optimization_card") {
            val statusColor = if (isIgnoringBatteryOptimizations) ClearEmerald else AlertCoral
            val borderColor = if (isIgnoringBatteryOptimizations) {
                ClearEmerald.copy(alpha = 0.45f)
            } else {
                AlertCoral.copy(alpha = 0.5f)
            }
            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, borderColor, RoundedCornerShape(20.dp))
                    .testTag("settings_battery_optimization_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = if (isIgnoringBatteryOptimizations) {
                                Icons.Rounded.BatteryChargingFull
                            } else {
                                Icons.Rounded.BatteryAlert
                            },
                            contentDescription = null,
                            tint = statusColor,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = stringResource(
                                if (isIgnoringBatteryOptimizations) {
                                    R.string.settings_battery_opt_allowed
                                } else {
                                    R.string.settings_battery_opt_not_allowed
                                }
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = statusColor,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_battery_optimization_status")
                        )
                    }
                    Text(
                        text = stringResource(R.string.battery_opt_explanation),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onRequestBatteryOptimization,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isIgnoringBatteryOptimizations) AmberContainer else SignalAmber,
                            contentColor = if (isIgnoringBatteryOptimizations) SignalAmber else ObsidianCanvas
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("request_battery_optimization_button")
                    ) {
                        Text(
                            text = stringResource(
                                if (isIgnoringBatteryOptimizations) {
                                    R.string.settings_battery_opt_manage_button
                                } else {
                                    R.string.settings_battery_opt_allow_button
                                }
                            )
                        )
                    }
                }
            }
        }

        // Default bundling window
        item(key = "default_window_card") {
            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SteelBorder, RoundedCornerShape(20.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Default Eufy Bundling Window",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Alerts arriving inside this window fold into a single expandable summary.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        DEFAULT_WINDOW_PRESETS.forEach { sec ->
                            val selected = preferences.defaultWindowSeconds == sec
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectDefaultWindow(sec) },
                                label = { Text(formatWindowDuration(sec)) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AmberContainer,
                                    selectedLabelColor = SignalAmber
                                ),
                                modifier = Modifier.height(48.dp)
                            )
                        }
                    }
                }
            }
        }

        // Follow-up keep-adding window (1.0m to 10.0m in 0.5m increments)
        item(key = "continue_bundle_window_card") {
            val currentSec = preferences.continueBundleWindowSeconds.coerceIn(60, 600)
            val currentMin = currentSec / 60f
            val formattedMin = formatHalfMinutes(currentSec)

            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SignalAmber.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Keep-Adding Window",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            color = AmberContainer,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.border(
                                1.dp,
                                SignalAmber.copy(alpha = 0.45f),
                                RoundedCornerShape(999.dp)
                            )
                        ) {
                            Text(
                                text = formattedMin,
                                style = MaterialTheme.typography.labelLarge,
                                color = SignalAmber,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "After a bundle completes, new alerts within $formattedMin keep adding to the same notification (great for yard work). After $formattedMin of quiet—or if you swipe it away—the next alert starts fresh.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        FilledTonalIconButton(
                            onClick = { onChangeContinueWindow((currentSec - 30).coerceAtLeast(60)) },
                            enabled = currentSec > 60,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = AmberContainer,
                                contentColor = SignalAmber
                            ),
                            modifier = Modifier.testTag("continue_window_minus")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Remove,
                                contentDescription = "Decrease keep-adding window by 0.5 minutes",
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Slider(
                            value = currentMin,
                            onValueChange = { rawMin ->
                                val snappedHalfSteps = Math.round(rawMin * 2f).coerceIn(2, 20)
                                onChangeContinueWindow(snappedHalfSteps * 30)
                            },
                            valueRange = 1f..10f,
                            steps = 17,
                            colors = SliderDefaults.colors(
                                thumbColor = SignalAmber,
                                activeTrackColor = SignalAmber,
                                inactiveTrackColor = SteelBorder
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("continue_window_slider")
                        )

                        FilledTonalIconButton(
                            onClick = { onChangeContinueWindow((currentSec + 30).coerceAtMost(600)) },
                            enabled = currentSec < 600,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = AmberContainer,
                                contentColor = SignalAmber
                            ),
                            modifier = Modifier.testTag("continue_window_plus")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Increase keep-adding window by 0.5 minutes",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = "1.0 min",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "0.5 min steps",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "10.0 min",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Expanded notification shade rows & overflow link
        item(key = "max_shade_rows_card") {
            val currentRows = preferences.maxShadeExtraRows.coerceIn(2, 12)

            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SignalAmber.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Notification Shade Rows",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            color = AmberContainer,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.border(
                                1.dp,
                                SignalAmber.copy(alpha = 0.45f),
                                RoundedCornerShape(999.dp)
                            )
                        ) {
                            Text(
                                text = "$currentRows rows",
                                style = MaterialTheme.typography.labelLarge,
                                color = SignalAmber,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Shows up to $currentRows extra alerts underneath the #1 cover card when expanded. Android may visually clip very tall custom notifications depending on screen size and font scale.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        FilledTonalIconButton(
                            onClick = { onChangeMaxShadeRows((currentRows - 1).coerceAtLeast(2)) },
                            enabled = currentRows > 2,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = AmberContainer,
                                contentColor = SignalAmber
                            ),
                            modifier = Modifier.testTag("shade_rows_minus")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Remove,
                                contentDescription = "Decrease expanded notification rows",
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Slider(
                            value = currentRows.toFloat(),
                            onValueChange = { rawRows ->
                                onChangeMaxShadeRows(Math.round(rawRows).coerceIn(2, 12))
                            },
                            valueRange = 2f..12f,
                            steps = 9,
                            colors = SliderDefaults.colors(
                                thumbColor = SignalAmber,
                                activeTrackColor = SignalAmber,
                                inactiveTrackColor = SteelBorder
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("shade_rows_slider")
                        )

                        FilledTonalIconButton(
                            onClick = { onChangeMaxShadeRows((currentRows + 1).coerceAtMost(12)) },
                            enabled = currentRows < 12,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = AmberContainer,
                                contentColor = SignalAmber
                            ),
                            modifier = Modifier.testTag("shade_rows_plus")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Increase expanded notification rows",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = "2 rows",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "12 rows max",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp)
                        ) {
                            Text(
                                text = "Show overflow link",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Displays \"+N more · View full timeline in EufyAlert\" when a bundle exceeds $currentRows extra rows.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = preferences.showNotifOverflowLink,
                            onCheckedChange = onToggleOverflowLink,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = ObsidianCanvas,
                                checkedTrackColor = SignalAmber
                            ),
                            modifier = Modifier.testTag("settings_overflow_link_switch")
                        )
                    }
                }
            }
        }

        // Compact grid toggle for large bundles
        item(key = "compact_grid_card") {
            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SteelBorder, RoundedCornerShape(20.dp))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.settings_compact_grid_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.settings_compact_grid_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = preferences.compactGridLargeBundles,
                        onCheckedChange = onToggleCompactGrid,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianCanvas,
                            checkedTrackColor = SignalAmber
                        ),
                        modifier = Modifier.testTag("settings_compact_grid_switch")
                    )
                }
            }
        }

        // Ringer icon picker (6 gold doorbell/ringing icons)
        item(key = "ringer_icon_card") {
            RingerIconPickerCard(
                selectedKey = preferences.ringerIconKey,
                onSelectIcon = onSelectRingerIcon
            )
        }

        // History / data management
        item(key = "history_card") {
            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SteelBorder, RoundedCornerShape(20.dp))
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "Bundle History & Storage",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (preferences.autoDeleteDays == 0) {
                            "Auto-delete is off. Old bundles and thumbnails stay until you clear them."
                        } else {
                            "Automatically delete finished bundles and saved thumbnails older than ${preferences.autoDeleteDays} day${if (preferences.autoDeleteDays == 1) "" else "s"}."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        AUTO_DELETE_DAY_PRESETS.forEach { days ->
                            val selected = preferences.autoDeleteDays == days
                            val label = if (days == 0) "Never" else "${days}d"
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectAutoDeleteDays(days) },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AmberContainer,
                                    selectedLabelColor = SignalAmber
                                ),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("auto_delete_${if (days == 0) "never" else "${days}d"}")
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onClearDismissed,
                        enabled = dismissedCount > 0,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("clear_dismissed_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteSweep,
                            contentDescription = null,
                            tint = if (dismissedCount > 0) AlertCoral else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${stringResource(R.string.settings_clear_history)} ($dismissedCount)",
                            color = if (dismissedCount > 0) AlertCoral else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Bundle trigger words (right on top of Backup and Restore)
        item(key = "bundle_trigger_words_card") {
            BundleTriggerWordsCard(
                triggerWords = preferences.bundleTriggerWords,
                onAddWord = onAddTriggerWord,
                onRemoveWord = onRemoveTriggerWord,
                onResetDefaults = onResetTriggerWords
            )
        }

        // Backup and Restore at bottom of Settings
        item(key = "backup_restore_card") {
            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SignalAmber.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                    .testTag("settings_backup_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_backup_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.settings_backup_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = onBackupDevices,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("settings_backup_devices_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Save,
                                contentDescription = null,
                                tint = SignalAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Backup",
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        OutlinedButton(
                            onClick = onRestoreDevices,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("settings_restore_devices_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.UploadFile,
                                contentDescription = null,
                                tint = SignalAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Restore",
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    Text(
                        text = "Backup location: ${com.example.data.DeviceBackupManager.DISPLAY_PATH}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Clickable Save Thumbnail card right above Diagnostics
        item(key = "save_thumbnail_card") {
            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .border(1.dp, InfoSky.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                    .clickable(onClick = onOpenSaveThumbnails)
                    .testTag("settings_save_thumbnail_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(InfoSkyContainer)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhotoLibrary,
                                contentDescription = "Save cached bundle thumbnails",
                                tint = InfoSky,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_save_thumbnail_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = InfoSky,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(R.string.settings_save_thumbnail_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.settings_save_thumbnail_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("settings_save_thumbnail_description")
                    )
                }
            }
        }

        // Diagnostics card directly under Save Thumbnail
        item(key = "diagnostics_card") {
            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SteelBorder, RoundedCornerShape(20.dp))
                    .testTag("settings_diagnostics_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(AmberContainer)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BugReport,
                                contentDescription = "Diagnostics",
                                tint = SignalAmber,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.settings_diagnostics_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.settings_diagnostics_toggle_title),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.settings_diagnostics_toggle_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = preferences.diagnosticLoggingEnabled,
                            onCheckedChange = onToggleDiagnosticLogging,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = ObsidianCanvas,
                                checkedTrackColor = SignalAmber
                            ),
                            modifier = Modifier.testTag("diagnostics_logging_switch")
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = {
                                diagnosticsLogText = DiagnosticLogger.readLogText(context)
                                showDiagnosticsDialog = true
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("diagnostics_view_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Visibility,
                                contentDescription = null,
                                tint = InfoSky,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.settings_diagnostics_view),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                        }
                        OutlinedButton(
                            onClick = { copyDiagnosticsToClipboard() },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("diagnostics_copy_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                tint = SignalAmber,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.settings_diagnostics_copy),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                onClearDiagnosticLog()
                                diagnosticsLogText = ""
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1.15f)
                                .height(48.dp)
                                .testTag("diagnostics_clear_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                tint = AlertCoral,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.settings_diagnostics_clear),
                                color = AlertCoral,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // Clickable Local Listener Disclaimer under Diagnostics
        item(key = "local_listener_disclaimer_card") {
            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .border(1.dp, ClearEmerald.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                    .clickable { showDisclaimerDialog = true }
                    .testTag("settings_disclaimer_card")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(EmeraldContainer)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = "Disclaimer information",
                            tint = ClearEmerald,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.settings_disclaimer_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = ClearEmerald,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        item(key = "app_updates_card") {
            AppUpdatesSettingsCard(
                versionName = BuildConfig.VERSION_NAME,
                versionCode = BuildConfig.VERSION_CODE,
                updateStatus = updateStatus,
                onCheckForUpdates = onCheckForUpdates,
                onDownloadUpdate = onDownloadUpdate,
                onOpenInstallPermissionSettings = onOpenInstallPermissionSettings,
                onInstallDownloadedUpdate = onInstallDownloadedUpdate
            )
        }

        item(key = "settings_bottom_spacer") {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

private fun formatHalfMinutes(seconds: Int): String {
    val tenths = (seconds.coerceIn(60, 600) * 10) / 60
    val whole = tenths / 10
    val frac = tenths % 10
    return if (frac == 0) "$whole.0 min" else "$whole.$frac min"
}
