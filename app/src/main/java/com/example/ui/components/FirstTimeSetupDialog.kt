package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.AppRuleEntity
import com.example.data.CameraPriorityEntity
import com.example.notifications.NotificationAccessHelper
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.ClearEmerald
import com.example.ui.theme.CoralContainer
import com.example.ui.theme.ElevatedContainer
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SteelBorder

private const val TOTAL_SETUP_STEPS = 4

@Composable
fun FirstTimeSetupDialog(
    hasNotificationPermission: Boolean,
    hasNotificationAccess: Boolean,
    rules: List<AppRuleEntity>,
    cameraPriorities: List<CameraPriorityEntity>,
    activeRulesCount: Int,
    cameraOrderPreview: String,
    onPermissionResult: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onOpenAppNotificationSettings: () -> Unit,
    onEditDeviceOrder: () -> Unit,
    onEditAppRules: () -> Unit,
    onToggleRule: (AppRuleEntity) -> Unit,
    onSaveRule: (AppRuleEntity) -> Unit,
    onDeleteRule: (String, String) -> Unit,
    onAddCameraTitle: (String) -> Unit,
    onMoveCameraTitle: (String, Boolean) -> Unit,
    onDeleteCameraTitle: (CameraPriorityEntity) -> Unit,
    onRestoreFromFile: () -> Unit,
    onFinishSetup: () -> Unit,
    isIgnoringBatteryOptimizations: Boolean = false,
    hasPromptedBatteryOptimization: Boolean = false,
    onRequestBatteryOptimization: () -> Unit = {},
    onDismissBatteryOptimizationPrompt: () -> Unit = {}
) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    var showRestrictedGuide by remember { mutableStateOf(false) }
    var showBatteryOptExplainDialog by rememberSaveable { mutableStateOf(false) }
    var hasAutoShownBatteryPrompt by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        onPermissionResult()
    }

    LaunchedEffect(
        step,
        hasNotificationAccess,
        isIgnoringBatteryOptimizations,
        hasPromptedBatteryOptimization
    ) {
        if (
            step == 0 &&
            hasNotificationAccess &&
            !isIgnoringBatteryOptimizations &&
            !hasPromptedBatteryOptimization &&
            !hasAutoShownBatteryPrompt
        ) {
            hasAutoShownBatteryPrompt = true
            showBatteryOptExplainDialog = true
        } else if (isIgnoringBatteryOptimizations) {
            showBatteryOptExplainDialog = false
        }
    }

    if (showRestrictedGuide) {
        RestrictedSettingsGuideDialog(
            onOpenAppInfo = { NotificationAccessHelper.openAppInfoSettings(context) },
            onOpenNotificationAccess = onOpenNotificationAccess,
            onDismiss = { showRestrictedGuide = false }
        )
    }

    if (showBatteryOptExplainDialog) {
        AlertDialog(
            onDismissRequest = {
                showBatteryOptExplainDialog = false
                onDismissBatteryOptimizationPrompt()
            },
            containerColor = SlateSurface,
            title = {
                Text(
                    text = stringResource(R.string.battery_opt_dialog_title),
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.battery_opt_explanation),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBatteryOptExplainDialog = false
                        onRequestBatteryOptimization()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SignalAmber,
                        contentColor = ObsidianCanvas
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("battery_optimization_continue_button")
                ) {
                    Text(stringResource(R.string.battery_opt_continue))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showBatteryOptExplainDialog = false
                        onDismissBatteryOptimizationPrompt()
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("battery_optimization_not_now_button")
                ) {
                    Text(
                        text = stringResource(R.string.battery_opt_not_now),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            modifier = Modifier.testTag("battery_optimization_explain_dialog")
        )
    }

    Dialog(
        onDismissRequest = {
            if (step > 0) step = (step - 1).coerceAtLeast(0)
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = step > 0,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler(enabled = step > 0) {
            step = (step - 1).coerceAtLeast(0)
        }

        Surface(
            color = SlateSurface,
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .border(1.dp, SteelBorder, RoundedCornerShape(24.dp))
                .testTag("first_time_setup_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                // Step indicator dots
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    repeat(TOTAL_SETUP_STEPS) { idx ->
                        val active = idx == step
                        Box(
                            modifier = Modifier
                                .height(6.dp)
                                .width(if (active) 24.dp else 8.dp)
                                .clip(CircleShape)
                                .background(if (active) SignalAmber else SteelBorder)
                        )
                        if (idx < TOTAL_SETUP_STEPS - 1) Spacer(modifier = Modifier.width(6.dp))
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                when (step) {
                    0 -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(AmberContainer)
                                .border(1.dp, SignalAmber.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = SignalAmber,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Welcome to EufyAlert",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Finish the quick setup below so incoming alerts fold into a single summary.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    SetupPopupStepRow(
                        icon = if (hasNotificationPermission) Icons.Rounded.CheckCircle else Icons.Rounded.NotificationsOff,
                        title = "System Notifications",
                        subtitle = if (hasNotificationPermission) {
                            "Enabled — ready to post summaries"
                        } else {
                            "Disabled — allow EufyAlert to post alerts"
                        },
                        isComplete = hasNotificationPermission,
                        useStatusColors = true,
                        actionLabel = if (hasNotificationPermission) "Manage" else "Allow",
                        onAction = {
                            val needsRuntime = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) != PackageManager.PERMISSION_GRANTED
                            if (needsRuntime) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                onOpenAppNotificationSettings()
                            }
                        },
                        modifier = Modifier.testTag("setup_popup_system_notifications")
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    SetupPopupStepRow(
                        icon = if (hasNotificationAccess) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                        title = "Notification Access",
                        subtitle = if (hasNotificationAccess) {
                            "Enabled — reads enabled app alerts"
                        } else {
                            "Disabled — grant access to read alerts"
                        },
                        isComplete = hasNotificationAccess,
                        useStatusColors = true,
                        actionLabel = if (hasNotificationAccess) "Manage" else "Allow",
                        onAction = onOpenNotificationAccess,
                        inlineHelpLabel = stringResource(R.string.restricted_guide_link),
                        inlineHelpTestTag = "setup_popup_restricted_help_button",
                        onInlineHelpClick = { showRestrictedGuide = true },
                        modifier = Modifier.testTag("setup_popup_notification_access")
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    Button(
                        onClick = { step = 1 },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SignalAmber,
                            contentColor = ObsidianCanvas
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("setup_popup_next_button")
                    ) {
                        Text(
                            text = "Next",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    }
                    1 -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(AmberContainer)
                                .border(1.dp, SignalAmber.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.UploadFile,
                                contentDescription = null,
                                tint = SignalAmber,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Restore from Backup",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Already have a EufyAlert backup file? Select it to restore your device order, rules, and settings.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    OutlinedButton(
                        onClick = onRestoreFromFile,
                        border = BorderStroke(1.dp, SignalAmber.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("setup_popup_restore_file_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.UploadFile,
                            contentDescription = null,
                            tint = SignalAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Restore Using a File",
                            style = MaterialTheme.typography.labelLarge,
                            color = SignalAmber
                        )
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = { step = 2 },
                            border = BorderStroke(1.dp, SteelBorder),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("setup_popup_skip_button")
                        ) {
                            Text(
                                text = "Skip",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Button(
                            onClick = { step = 2 },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SignalAmber,
                                contentColor = ObsidianCanvas
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("setup_popup_restore_next_button")
                        ) {
                            Text(
                                text = "Next",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    }
                    2 -> {
                        SetupAppRulesStep(
                            rules = rules,
                            onToggleRule = onToggleRule,
                            onSaveRule = onSaveRule,
                            onDeleteRule = onDeleteRule
                        )

                        Spacer(modifier = Modifier.height(18.dp))

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = { step = 1 },
                                border = BorderStroke(1.dp, SteelBorder),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("setup_popup_rules_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Back",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            Button(
                                onClick = { step = 3 },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SignalAmber,
                                    contentColor = ObsidianCanvas
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("setup_popup_rules_next_button")
                            ) {
                                Text(
                                    text = "Next",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    else -> {
                        SetupDeviceOrderStep(
                            cameraPriorities = cameraPriorities,
                            onAddCameraTitle = onAddCameraTitle,
                            onMoveCameraTitle = onMoveCameraTitle,
                            onDeleteCameraTitle = onDeleteCameraTitle
                        )

                        Spacer(modifier = Modifier.height(18.dp))

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = { step = 2 },
                                border = BorderStroke(1.dp, SteelBorder),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("setup_popup_device_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Back",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            Button(
                                onClick = onFinishSetup,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SignalAmber,
                                    contentColor = ObsidianCanvas
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("setup_popup_finish_button")
                            ) {
                                Text(
                                    text = "Finish",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupPopupStepRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isComplete: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    useStatusColors: Boolean = false,
    inlineHelpLabel: String? = null,
    inlineHelpTestTag: String? = null,
    onInlineHelpClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val bgColor = when {
        useStatusColors && isComplete -> EmeraldContainer.copy(alpha = 0.65f)
        useStatusColors && !isComplete -> CoralContainer.copy(alpha = 0.72f)
        else -> ElevatedContainer
    }
    val borderColor = when {
        isComplete -> ClearEmerald.copy(alpha = if (useStatusColors) 0.55f else 0.25f)
        useStatusColors -> AlertCoral.copy(alpha = 0.6f)
        else -> SteelBorder
    }
    val accentColor = when {
        isComplete -> ClearEmerald
        useStatusColors -> AlertCoral
        else -> SignalAmber
    }
    val subtitleColor = when {
        useStatusColors && isComplete -> ClearEmerald
        useStatusColors && !isComplete -> AlertCoral
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (inlineHelpLabel != null && onInlineHelpClick != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .semantics(mergeDescendants = true) {}
                            .clickable(role = Role.Button, onClick = onInlineHelpClick)
                            .then(
                                if (inlineHelpTestTag != null) {
                                    Modifier.testTag(inlineHelpTestTag)
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = subtitleColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                                contentDescription = null,
                                tint = SignalAmber,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = inlineHelpLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = SignalAmber,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                } else {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = subtitleColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(
                onClick = onAction,
                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.55f)),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.height(48.dp)
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = accentColor
                )
            }
        }
    }
}
