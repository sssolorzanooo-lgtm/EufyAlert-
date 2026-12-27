package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.example.data.RingerIconOption
import com.example.data.UserPreferences
import com.example.notifications.NotificationAccessHelper
import com.example.ui.components.RestrictedSettingsGuideDialog
import com.example.ui.components.formatWindowDuration
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.ClearEmerald
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.InfoSky
import com.example.ui.theme.InfoSkyContainer
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SteelBorder
import com.example.updates.AppReleaseInfo
import com.example.updates.AppUpdateStatus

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
    expandedSections: Set<SettingsSection>? = null,
    onToggleSection: ((SettingsSection) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()

    // Use ViewModel-backed state when provided (persists across tab switches),
    // falling back to local remembered state for standalone previews/tests.
    var localExpandedSections by remember {
        mutableStateOf(
            initialExpandedSettingsSections(
                hasNotificationPermission = hasNotificationPermission,
                hasNotificationAccess = hasNotificationAccess,
                isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations
            )
        )
    }
    val activeExpandedSections = expandedSections ?: localExpandedSections
    val toggleSection: (SettingsSection) -> Unit = { section ->
        if (onToggleSection != null) {
            onToggleSection(section)
        } else {
            localExpandedSections = if (section in localExpandedSections) {
                localExpandedSections - section
            } else {
                localExpandedSections + section
            }
        }
    }

    LaunchedEffect(scrollToUpdatesToken) {
        if (scrollToUpdatesToken > 0) {
            if (expandedSections == null && SettingsSection.ABOUT !in localExpandedSections) {
                localExpandedSections = localExpandedSections + SettingsSection.ABOUT
            }
            val aboutIndex = 1 + SettingsSection.entries.indexOf(SettingsSection.ABOUT)
            listState.animateScrollToItem(aboutIndex)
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

    val needsAttention = statusNeedsAttention(
        hasNotificationPermission = hasNotificationPermission,
        hasNotificationAccess = hasNotificationAccess,
        isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations
    )
    val statusSummary = formatStatusSummary(
        hasNotificationPermission = hasNotificationPermission,
        hasNotificationAccess = hasNotificationAccess,
        isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations
    )
    val wordCount = preferences.bundleTriggerWords.size
    val bundlingSummary = buildString {
        append(formatWindowDuration(preferences.defaultWindowSeconds))
        append(" · ")
        append(formatCompactHalfMinutes(preferences.continueBundleWindowSeconds))
        append(" follow-up · ")
        append(preferences.thumbnailSettleSeconds)
        append("s settle · ")
        append(wordCount)
        append(if (wordCount == 1) " word" else " words")
    }
    val ringerLabel = stringResource(RingerIconOption.fromKey(preferences.ringerIconKey).labelRes)
    val clampedRows = preferences.maxShadeExtraRows.coerceIn(2, 12)
    val appearanceSummary = "$clampedRows rows · Grid ${if (preferences.compactGridLargeBundles) "on" else "off"} · $ringerLabel"
    val autoDeleteLabel = if (preferences.autoDeleteDays == 0) {
        "Never delete"
    } else {
        "${preferences.autoDeleteDays}d auto-delete"
    }
    val storageSummary = "$autoDeleteLabel · $dismissedCount dismissed"
    val logsLabel = if (preferences.diagnosticLoggingEnabled) "Logs on" else "Logs off"
    val aboutSummary = when (updateStatus) {
        is AppUpdateStatus.UpdateAvailable -> "Build ${updateStatus.release.buildNumber} available · $logsLabel"
        is AppUpdateStatus.Downloading -> "Downloading update…"
        else -> "v${BuildConfig.VERSION_NAME} (b${BuildConfig.VERSION_CODE}) · $logsLabel"
    }
    val aboutSummaryColor = if (updateStatus is AppUpdateStatus.UpdateAvailable) {
        SignalAmber
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxSize()
            .testTag("settings_screen")
    ) {
        item(key = "settings_header") {
            Column(modifier = Modifier.padding(bottom = 2.dp)) {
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

        item(key = "section_status") {
            SettingsCollapsibleSection(
                section = SettingsSection.STATUS,
                summary = statusSummary,
                summaryColor = if (needsAttention) SignalAmber else ClearEmerald,
                icon = if (needsAttention) Icons.Rounded.WarningAmber else Icons.Rounded.CheckCircle,
                iconTint = if (needsAttention) SignalAmber else ClearEmerald,
                iconContainerColor = if (needsAttention) AmberContainer else EmeraldContainer,
                borderColor = if (needsAttention) SignalAmber.copy(alpha = 0.5f) else ClearEmerald.copy(alpha = 0.35f),
                expanded = SettingsSection.STATUS in activeExpandedSections,
                onToggle = { toggleSection(SettingsSection.STATUS) }
            ) {
                StatusSectionContent(
                    hasNotificationPermission = hasNotificationPermission,
                    hasNotificationAccess = hasNotificationAccess,
                    isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
                    preferences = preferences,
                    onRequestNotificationPermission = {
                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    },
                    onSendShadePreview = onSendShadePreview,
                    onToggleAutoNotify = onToggleAutoNotify,
                    onOpenNotificationAccess = onOpenNotificationAccess,
                    onOpenRestrictedGuide = { showRestrictedGuide = true },
                    onToggleAutoDismissOriginals = onToggleAutoDismissOriginals,
                    onRequestBatteryOptimization = onRequestBatteryOptimization
                )
            }
        }

        item(key = "section_bundling") {
            SettingsCollapsibleSection(
                section = SettingsSection.BUNDLING,
                summary = bundlingSummary,
                summaryColor = MaterialTheme.colorScheme.onSurfaceVariant,
                icon = Icons.Rounded.Layers,
                iconTint = SignalAmber,
                iconContainerColor = AmberContainer,
                borderColor = SteelBorder,
                expanded = SettingsSection.BUNDLING in activeExpandedSections,
                onToggle = { toggleSection(SettingsSection.BUNDLING) }
            ) {
                BundlingSectionContent(
                    preferences = preferences,
                    onSelectDefaultWindow = onSelectDefaultWindow,
                    onChangeContinueWindow = onChangeContinueWindow,
                    onSelectSettleDelay = onSelectSettleDelay,
                    onAddTriggerWord = onAddTriggerWord,
                    onRemoveTriggerWord = onRemoveTriggerWord,
                    onResetTriggerWords = onResetTriggerWords
                )
            }
        }

        item(key = "section_appearance") {
            SettingsCollapsibleSection(
                section = SettingsSection.APPEARANCE,
                summary = appearanceSummary,
                summaryColor = MaterialTheme.colorScheme.onSurfaceVariant,
                icon = Icons.Rounded.Palette,
                iconTint = SignalAmber,
                iconContainerColor = AmberContainer,
                borderColor = SteelBorder,
                expanded = SettingsSection.APPEARANCE in activeExpandedSections,
                onToggle = { toggleSection(SettingsSection.APPEARANCE) }
            ) {
                AppearanceSectionContent(
                    preferences = preferences,
                    onChangeMaxShadeRows = onChangeMaxShadeRows,
                    onToggleOverflowLink = onToggleOverflowLink,
                    onToggleCompactGrid = onToggleCompactGrid,
                    onSelectRingerIcon = onSelectRingerIcon
                )
            }
        }

        item(key = "section_storage") {
            SettingsCollapsibleSection(
                section = SettingsSection.STORAGE,
                summary = storageSummary,
                summaryColor = MaterialTheme.colorScheme.onSurfaceVariant,
                icon = Icons.Rounded.FolderOpen,
                iconTint = InfoSky,
                iconContainerColor = InfoSkyContainer,
                borderColor = SteelBorder,
                expanded = SettingsSection.STORAGE in activeExpandedSections,
                onToggle = { toggleSection(SettingsSection.STORAGE) }
            ) {
                StorageSectionContent(
                    preferences = preferences,
                    dismissedCount = dismissedCount,
                    onSelectAutoDeleteDays = onSelectAutoDeleteDays,
                    onClearDismissed = onClearDismissed,
                    onOpenSaveThumbnails = onOpenSaveThumbnails,
                    onBackupDevices = onBackupDevices,
                    onRestoreDevices = onRestoreDevices
                )
            }
        }

        item(key = "section_about") {
            SettingsCollapsibleSection(
                section = SettingsSection.ABOUT,
                summary = aboutSummary,
                summaryColor = aboutSummaryColor,
                icon = Icons.Rounded.Info,
                iconTint = ClearEmerald,
                iconContainerColor = EmeraldContainer,
                borderColor = if (updateStatus is AppUpdateStatus.UpdateAvailable) {
                    SignalAmber.copy(alpha = 0.45f)
                } else {
                    SteelBorder
                },
                expanded = SettingsSection.ABOUT in activeExpandedSections,
                onToggle = { toggleSection(SettingsSection.ABOUT) }
            ) {
                AboutSectionContent(
                    preferences = preferences,
                    updateStatus = updateStatus,
                    onCheckForUpdates = onCheckForUpdates,
                    onDownloadUpdate = onDownloadUpdate,
                    onOpenInstallPermissionSettings = onOpenInstallPermissionSettings,
                    onInstallDownloadedUpdate = onInstallDownloadedUpdate,
                    onToggleDiagnosticLogging = onToggleDiagnosticLogging,
                    onViewDiagnostics = {
                        diagnosticsLogText = DiagnosticLogger.readLogText(context)
                        showDiagnosticsDialog = true
                    },
                    onCopyDiagnostics = { copyDiagnosticsToClipboard() },
                    onClearDiagnostics = {
                        onClearDiagnosticLog()
                        diagnosticsLogText = ""
                    },
                    onOpenDisclaimer = { showDisclaimerDialog = true }
                )
            }
        }

        item(key = "settings_bottom_spacer") {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
