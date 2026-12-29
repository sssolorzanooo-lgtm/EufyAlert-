package com.example.ui.screens

import android.os.Build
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DeviceBackupManager
import com.example.data.UserPreferences
import com.example.ui.components.BundleTriggerWordsCard
import com.example.ui.components.RingerIconPickerCard
import com.example.ui.components.formatWindowDuration
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.ClearEmerald
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.InfoSky
import com.example.ui.theme.InfoSkyContainer
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SteelBorder

private val DEFAULT_WINDOW_PRESETS = listOf(15, 30, 45, 60, 120, 300)
private val AUTO_DELETE_DAY_PRESETS = listOf(1, 2, 3, 7, 14, 30, 0)

@Composable
internal fun StatusSectionContent(
    hasNotificationPermission: Boolean,
    hasNotificationAccess: Boolean,
    isIgnoringBatteryOptimizations: Boolean,
    preferences: UserPreferences,
    onRequestNotificationPermission: () -> Unit,
    onSendShadePreview: () -> Unit,
    onToggleAutoNotify: (Boolean) -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onOpenRestrictedGuide: () -> Unit,
    onToggleAutoDismissOriginals: (Boolean) -> Unit,
    onRequestBatteryOptimization: () -> Unit
) {
    // System notifications row
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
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
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (hasNotificationPermission) EmeraldContainer else AmberContainer)
            ) {
                Icon(
                    imageVector = if (hasNotificationPermission) Icons.Rounded.CheckCircle else Icons.Rounded.NotificationsActive,
                    contentDescription = null,
                    tint = if (hasNotificationPermission) ClearEmerald else SignalAmber,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_notif_title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = if (hasNotificationPermission) {
                        "Ready to post grouped previews."
                    } else {
                        "Permission needed for shade alerts."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (hasNotificationPermission) ClearEmerald else SignalAmber,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (!hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Button(
                onClick = onRequestNotificationPermission,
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

    SettingsRowDivider()

    SettingsSwitchRow(
        title = "Auto-post summarized notifications",
        subtitle = "Post completed bundles to the notification shade.",
        checked = preferences.autoNotifyEnabled,
        onCheckedChange = onToggleAutoNotify,
        switchTestTag = "settings_autonotify_switch"
    )

    SettingsRowDivider()

    // Listener / Notification Access row
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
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
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (hasNotificationAccess) EmeraldContainer else AmberContainer)
            ) {
                Icon(
                    imageVector = if (hasNotificationAccess) Icons.Rounded.CheckCircle else Icons.Rounded.VerifiedUser,
                    contentDescription = null,
                    tint = if (hasNotificationAccess) ClearEmerald else SignalAmber,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Notification Access",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = if (hasNotificationAccess) {
                        "Enabled — watching apps active in Rules."
                    } else {
                        "Required to read and dismiss alerts."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (hasNotificationAccess) ClearEmerald else SignalAmber,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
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
        TextButton(
            onClick = onOpenRestrictedGuide,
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

    SettingsRowDivider()

    SettingsSwitchRow(
        title = "Auto-dismiss original alerts",
        subtitle = "Clear originals after the summary posts.",
        checked = preferences.autoDismissOriginals,
        onCheckedChange = onToggleAutoDismissOriginals,
        switchTestTag = "settings_autodismiss_switch"
    )

    SettingsRowDivider()

    // Background use / battery optimization row
    val statusColor = if (isIgnoringBatteryOptimizations) ClearEmerald else AlertCoral
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
            .testTag("settings_battery_optimization_card")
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
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(
                        if (isIgnoringBatteryOptimizations) {
                            R.string.settings_battery_opt_allowed
                        } else {
                            R.string.settings_battery_opt_not_allowed
                        }
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = statusColor,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("settings_battery_optimization_status")
                )
                Text(
                    text = stringResource(R.string.battery_opt_explanation),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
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

@Composable
internal fun BundlingSectionContent(
    preferences: UserPreferences,
    onSelectDefaultWindow: (Int) -> Unit,
    onChangeContinueWindow: (Int) -> Unit,
    onSelectSettleDelay: (Int) -> Unit,
    onAddTriggerWord: (String) -> Unit,
    onRemoveTriggerWord: (String) -> Unit,
    onResetTriggerWords: () -> Unit
) {
    // Collection window
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Text(
            text = "Collection window",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = "Alerts in this window fold into one summary.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState())
        ) {
            DEFAULT_WINDOW_PRESETS.forEach { sec ->
                FilterChip(
                    selected = preferences.defaultWindowSeconds == sec,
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

    SettingsRowDivider()

    // Follow-up / Keep-adding window
    val currentSec = preferences.continueBundleWindowSeconds.coerceIn(60, 600)
    val currentMin = currentSec / 60f
    val formattedMin = formatHalfMinutes(currentSec)
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Follow-up window",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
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
                    style = MaterialTheme.typography.labelMedium,
                    color = SignalAmber,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
        Text(
            text = "New alerts within $formattedMin keep adding to the same bundle.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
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
            Text("1.0 min", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("0.5 min steps", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("10.0 min", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    SettingsRowDivider()

    // Thumbnail settle wait
    val minSettleSec = UserPreferences.MIN_THUMBNAIL_SETTLE_SECONDS
    val maxSettleSec = UserPreferences.MAX_THUMBNAIL_SETTLE_SECONDS
    val currentSettleSec = preferences.thumbnailSettleSeconds.coerceIn(minSettleSec, maxSettleSec)
    var settleDraft by remember { mutableStateOf(currentSettleSec.toString()) }
    var settleFieldHadFocus by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(currentSettleSec) {
        settleDraft = currentSettleSec.toString()
    }

    fun commitSettleDraft() {
        val parsed = settleDraft.trim().toIntOrNull()
        if (parsed == null) {
            settleDraft = currentSettleSec.toString()
            return
        }
        val clamped = parsed.coerceIn(minSettleSec, maxSettleSec)
        settleDraft = clamped.toString()
        if (clamped != currentSettleSec) {
            onSelectSettleDelay(clamped)
        }
    }

    val latestCommitSettleDraft by rememberUpdatedState(newValue = ::commitSettleDraft)

    DisposableEffect(Unit) {
        onDispose {
            if (settleFieldHadFocus) {
                settleFieldHadFocus = false
                latestCommitSettleDraft()
            }
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Thumbnail settle wait",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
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
                    text = "${currentSettleSec}s",
                    style = MaterialTheme.typography.labelMedium,
                    color = SignalAmber,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .testTag("settle_delay_value")
                )
            }
        }
        Text(
            text = "Waits up to ${currentSettleSec}s for an image before bundling.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            FilledTonalIconButton(
                onClick = {
                    val next = (currentSettleSec - 1).coerceAtLeast(minSettleSec)
                    settleFieldHadFocus = false
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    settleDraft = next.toString()
                    onSelectSettleDelay(next)
                },
                enabled = currentSettleSec > minSettleSec,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = AmberContainer,
                    contentColor = SignalAmber
                ),
                modifier = Modifier.testTag("settle_delay_minus")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Remove,
                    contentDescription = "Decrease thumbnail settle wait by 1 second",
                    modifier = Modifier.size(20.dp)
                )
            }
            OutlinedTextField(
                value = settleDraft,
                onValueChange = { raw ->
                    if (raw.length <= 3 && raw.all { it.isDigit() }) {
                        settleDraft = raw
                    }
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                ),
                suffix = {
                    Text(
                        text = "s",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                placeholder = {
                    Text(
                        text = currentSettleSec.toString(),
                        style = MaterialTheme.typography.bodyLarge.copy(
                            textAlign = TextAlign.Center
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        settleFieldHadFocus = false
                        commitSettleDraft()
                        focusManager.clearFocus()
                        keyboardController?.hide()
                    }
                ),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = SignalAmber,
                    unfocusedBorderColor = SteelBorder,
                    cursorColor = SignalAmber,
                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                ),
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { focusState ->
                        if (focusState.isFocused) {
                            settleFieldHadFocus = true
                        } else if (settleFieldHadFocus) {
                            settleFieldHadFocus = false
                            commitSettleDraft()
                        }
                    }
                    .testTag("settle_delay_input")
            )
            FilledTonalIconButton(
                onClick = {
                    val next = (currentSettleSec + 1).coerceAtMost(maxSettleSec)
                    settleFieldHadFocus = false
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    settleDraft = next.toString()
                    onSelectSettleDelay(next)
                },
                enabled = currentSettleSec < maxSettleSec,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = AmberContainer,
                    contentColor = SignalAmber
                ),
                modifier = Modifier.testTag("settle_delay_plus")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Increase thumbnail settle wait by 1 second",
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Text(
            text = "${minSettleSec}s – ${maxSettleSec}s · 1s steps",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }

    SettingsRowDivider()

    BundleTriggerWordsCard(
        triggerWords = preferences.bundleTriggerWords,
        onAddWord = onAddTriggerWord,
        onRemoveWord = onRemoveTriggerWord,
        onResetDefaults = onResetTriggerWords,
        embedded = true
    )
}

@Composable
internal fun AppearanceSectionContent(
    preferences: UserPreferences,
    onChangeMaxShadeRows: (Int) -> Unit,
    onToggleOverflowLink: (Boolean) -> Unit,
    onToggleCompactGrid: (Boolean) -> Unit,
    onTogglePreferFaces: (Boolean) -> Unit = {},
    onSelectRingerIcon: (String) -> Unit
) {
    val currentRows = preferences.maxShadeExtraRows.coerceIn(2, 12)
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Extra shade rows",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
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
                    style = MaterialTheme.typography.labelMedium,
                    color = SignalAmber,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
        Text(
            text = "Up to $currentRows extra alerts under the cover card.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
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
            Text("2 rows", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("12 rows max", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    SettingsRowDivider()

    SettingsSwitchRow(
        title = "Show overflow link",
        subtitle = "Show \"+N more\" link past $currentRows extra rows.",
        checked = preferences.showNotifOverflowLink,
        onCheckedChange = onToggleOverflowLink,
        switchTestTag = "settings_overflow_link_switch"
    )

    SettingsRowDivider()

    SettingsSwitchRow(
        title = stringResource(R.string.settings_compact_grid_title),
        subtitle = "Use a 3×3 thumbnail grid for 7+ events.",
        checked = preferences.compactGridLargeBundles,
        onCheckedChange = onToggleCompactGrid,
        switchTestTag = "settings_compact_grid_switch"
    )

    SettingsRowDivider()

    SettingsSwitchRow(
        title = stringResource(R.string.settings_prefer_faces_title),
        subtitle = stringResource(R.string.settings_prefer_faces_subtitle),
        checked = preferences.preferFacesForCover,
        onCheckedChange = onTogglePreferFaces,
        switchTestTag = "settings_prefer_faces_switch"
    )

    SettingsRowDivider()

    RingerIconPickerCard(
        selectedKey = preferences.ringerIconKey,
        onSelectIcon = onSelectRingerIcon,
        embedded = true
    )
}

@Composable
internal fun StorageSectionContent(
    preferences: UserPreferences,
    dismissedCount: Int,
    onSelectAutoDeleteDays: (Int) -> Unit,
    onClearDismissed: () -> Unit,
    onOpenSaveThumbnails: () -> Unit,
    onBackupDevices: () -> Unit,
    onRestoreDevices: () -> Unit
) {
    // Auto-delete
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Text(
            text = "Auto-delete",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = if (preferences.autoDeleteDays == 0) {
                "Off — keep bundles until you clear them."
            } else {
                "Delete old bundles after ${preferences.autoDeleteDays} day${if (preferences.autoDeleteDays == 1) "" else "s"}."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState())
        ) {
            AUTO_DELETE_DAY_PRESETS.forEach { days ->
                val label = if (days == 0) "Never" else "${days}d"
                FilterChip(
                    selected = preferences.autoDeleteDays == days,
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
    }

    SettingsRowDivider()

    // Dismissed history
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Text(
            text = "Dismissed history",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium
        )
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

    SettingsRowDivider()

    // Save Thumbnail row — MUST preserve full theft recovery description verbatim
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onOpenSaveThumbnails)
            .padding(16.dp)
            .testTag("settings_save_thumbnail_card")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(InfoSkyContainer)
            ) {
                Icon(
                    imageVector = Icons.Rounded.PhotoLibrary,
                    contentDescription = "Save cached bundle thumbnails",
                    tint = InfoSky,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_save_thumbnail_title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = InfoSky,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.settings_save_thumbnail_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.settings_save_thumbnail_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("settings_save_thumbnail_description")
        )
    }

    SettingsRowDivider()

    // Backup and Restore
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
            .testTag("settings_backup_card")
    ) {
        Text(
            text = stringResource(R.string.settings_backup_title),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = "Device order, rules, and settings (excludes bundles).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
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
                Text("Backup", color = MaterialTheme.colorScheme.onSurface)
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
                Text("Restore", color = MaterialTheme.colorScheme.onSurface)
            }
        }
        Text(
            text = "Location: ${DeviceBackupManager.DISPLAY_PATH}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun AboutSectionContent(
    preferences: UserPreferences,
    onToggleDiagnosticLogging: (Boolean) -> Unit,
    onViewDiagnostics: () -> Unit,
    onCopyDiagnostics: () -> Unit,
    onClearDiagnostics: () -> Unit,
    onOpenDisclaimer: () -> Unit
) {
    // Diagnostics
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_diagnostics_card")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 2.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(AmberContainer)
            ) {
                Icon(
                    imageVector = Icons.Rounded.BugReport,
                    contentDescription = "Diagnostics",
                    tint = SignalAmber,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = stringResource(R.string.settings_diagnostics_title),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
        }

        SettingsSwitchRow(
            title = stringResource(R.string.settings_diagnostics_toggle_title),
            subtitle = "Off by default · latest 500 entries, no images or alert text.",
            checked = preferences.diagnosticLoggingEnabled,
            onCheckedChange = onToggleDiagnosticLogging,
            switchTestTag = "diagnostics_logging_switch"
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
        ) {
            OutlinedButton(
                onClick = onViewDiagnostics,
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
                onClick = onCopyDiagnostics,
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
                onClick = onClearDiagnostics,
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

    SettingsRowDivider()

    // Local Listener Disclaimer
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onOpenDisclaimer)
            .padding(16.dp)
            .testTag("settings_disclaimer_card")
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(EmeraldContainer)
        ) {
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = "Disclaimer information",
                tint = ClearEmerald,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.settings_disclaimer_title),
                style = MaterialTheme.typography.bodyMedium,
                color = ClearEmerald,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Local-only listener notes for personal APKs.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
    }
}
