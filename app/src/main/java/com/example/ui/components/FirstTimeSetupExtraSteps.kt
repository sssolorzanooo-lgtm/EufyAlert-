package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AppIconKey
import com.example.data.AppRuleEntity
import com.example.data.CameraPriorityEntity
import com.example.data.ThumbnailPriority
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.ElevatedContainer
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SteelBorder
import java.util.UUID

@Composable
internal fun SetupAppRulesStep(
    rules: List<AppRuleEntity>,
    onToggleRule: (AppRuleEntity) -> Unit,
    onSaveRule: (AppRuleEntity) -> Unit,
    onDeleteRule: (String, String) -> Unit
) {
    var showAppPicker by remember { mutableStateOf(false) }
    var draftRule by remember { mutableStateOf<AppRuleEntity?>(null) }

    if (showAppPicker) {
        InstalledAppPickerDialog(
            onDismiss = { showAppPicker = false },
            onSelect = { picked ->
                val suggested = suggestIconKeyForPackage(picked.packageName, picked.label)
                    ?: AppIconKey.GOOGLE_HOME
                draftRule = AppRuleEntity(
                    id = "rule_${UUID.randomUUID().toString().take(8)}",
                    appName = picked.label,
                    packageName = picked.packageName,
                    iconKey = suggested,
                    accentHex = 0xFF14C8F8L,
                    enabled = true,
                    windowSeconds = 60,
                    minEventsToBundle = 2,
                    thumbnailPriority = ThumbnailPriority.PRIORITY_ORDER,
                    autoNotify = true
                )
                showAppPicker = false
            }
        )
    }

    draftRule?.let { pending ->
        SetupQuickAddRuleDialog(
            initialRule = pending,
            onDismiss = { draftRule = null },
            onConfirm = { updated ->
                onSaveRule(updated)
                draftRule = null
            }
        )
    }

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
                imageVector = Icons.Rounded.Tune,
                contentDescription = null,
                tint = SignalAmber,
                modifier = Modifier.size(28.dp)
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "App Rules",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Enable the apps you want bundled, or pick your own installed app to add.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }

    Spacer(modifier = Modifier.height(14.dp))

    if (rules.isEmpty()) {
        Surface(
            color = ElevatedContainer,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, SteelBorder, RoundedCornerShape(12.dp))
        ) {
            Text(
                text = "No app rules yet. Pick an app below to get started.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(14.dp)
            )
        }
    } else {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            rules.forEach { rule ->
                Surface(
                    color = ElevatedContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (rule.enabled) SignalAmber.copy(alpha = 0.45f) else SteelBorder,
                            RoundedCornerShape(12.dp)
                        )
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                    ) {
                        AppIconBadge(
                            iconKey = rule.iconKey,
                            accentColor = Color(rule.accentHex),
                            size = 32.dp,
                            showBorder = false
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rule.appName,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (rule.packageName.isNotBlank()) {
                                Text(
                                    text = rule.packageName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (rule.id !in setOf("rule_eufy", "rule_ring", "rule_arlo")) {
                            IconButton(
                                onClick = { onDeleteRule(rule.id, rule.appName) },
                                modifier = Modifier.testTag("setup_popup_delete_rule_${rule.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete ${rule.appName}",
                                    tint = AlertCoral,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Switch(
                            checked = rule.enabled,
                            onCheckedChange = { onToggleRule(rule) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = ObsidianCanvas,
                                checkedTrackColor = SignalAmber
                            ),
                            modifier = Modifier.testTag("setup_popup_rule_toggle_${rule.id}")
                        )
                    }
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedButton(
            onClick = { showAppPicker = true },
            border = BorderStroke(1.dp, SignalAmber.copy(alpha = 0.6f)),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("setup_popup_pick_app_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Apps,
                contentDescription = null,
                tint = SignalAmber,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Select App",
                style = MaterialTheme.typography.labelLarge,
                color = SignalAmber,
                maxLines = 1
            )
        }

        OutlinedButton(
            onClick = {
                draftRule = AppRuleEntity(
                    id = "rule_${UUID.randomUUID().toString().take(8)}",
                    appName = "",
                    packageName = "",
                    iconKey = AppIconKey.GOOGLE_HOME,
                    accentHex = 0xFF14C8F8L,
                    enabled = true,
                    windowSeconds = 60,
                    minEventsToBundle = 2,
                    thumbnailPriority = ThumbnailPriority.PRIORITY_ORDER,
                    autoNotify = true
                )
            },
            border = BorderStroke(1.dp, SteelBorder),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("setup_popup_add_custom_app_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Edit,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Add Custom",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SetupQuickAddRuleDialog(
    initialRule: AppRuleEntity,
    onDismiss: () -> Unit,
    onConfirm: (AppRuleEntity) -> Unit
) {
    var appName by remember { mutableStateOf(initialRule.appName) }
    var packageName by remember { mutableStateOf(initialRule.packageName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateSurface,
        title = {
            Text(
                text = "Add App Rule",
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = appName,
                    onValueChange = { appName = it },
                    label = { Text("App Name") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SignalAmber,
                        focusedLabelColor = SignalAmber,
                        unfocusedBorderColor = SteelBorder
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("setup_add_rule_name_input")
                )
                OutlinedTextField(
                    value = packageName,
                    onValueChange = { packageName = it },
                    label = { Text("Package Name") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SignalAmber,
                        focusedLabelColor = SignalAmber,
                        unfocusedBorderColor = SteelBorder
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("setup_add_rule_package_input")
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedName = appName.trim().ifBlank { "Camera App" }
                    val trimmedPkg = packageName.trim()
                    val iconKey = suggestIconKeyForPackage(trimmedPkg, trimmedName) ?: initialRule.iconKey
                    onConfirm(
                        initialRule.copy(
                            appName = trimmedName,
                            packageName = trimmedPkg,
                            iconKey = iconKey,
                            enabled = true,
                            autoNotify = true
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = SignalAmber,
                    contentColor = ObsidianCanvas
                ),
                modifier = Modifier.testTag("setup_add_rule_confirm_button")
            ) {
                Text("Add Rule", fontWeight = FontWeight.SemiBold)
            }
        }
    )
}

@Composable
internal fun SetupDeviceOrderStep(
    cameraPriorities: List<CameraPriorityEntity>,
    onAddCameraTitle: (String) -> Unit,
    onMoveCameraTitle: (String, Boolean) -> Unit,
    onDeleteCameraTitle: (CameraPriorityEntity) -> Unit
) {
    var newDeviceTitle by remember { mutableStateOf("") }
    val sorted = remember(cameraPriorities) { cameraPriorities.sortedBy { it.sortOrder } }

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
                imageVector = Icons.Rounded.FormatListNumbered,
                contentDescription = null,
                tint = SignalAmber,
                modifier = Modifier.size(28.dp)
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "Device Order",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Higher items win the bundle cover thumbnail. Add, remove, or reorder devices below.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }

    Spacer(modifier = Modifier.height(14.dp))

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            value = newDeviceTitle,
            onValueChange = { newDeviceTitle = it },
            placeholder = { Text("Add device name") },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = SignalAmber,
                focusedLabelColor = SignalAmber,
                unfocusedBorderColor = SteelBorder
            ),
            modifier = Modifier
                .weight(1f)
                .testTag("setup_popup_device_input")
        )
        Button(
            onClick = {
                val cleaned = newDeviceTitle.trim()
                if (cleaned.isNotEmpty()) {
                    onAddCameraTitle(cleaned)
                    newDeviceTitle = ""
                }
            },
            enabled = newDeviceTitle.isNotBlank(),
            colors = ButtonDefaults.buttonColors(
                containerColor = SignalAmber,
                contentColor = ObsidianCanvas
            ),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier
                .height(48.dp)
                .testTag("setup_popup_add_device_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "Add device",
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text("Add", style = MaterialTheme.typography.labelLarge)
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    if (sorted.isEmpty()) {
        Surface(
            color = ElevatedContainer,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, SteelBorder, RoundedCornerShape(12.dp))
        ) {
            Text(
                text = "No devices yet. Add device titles above to prioritize cover thumbnails.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(14.dp)
            )
        }
    } else {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            sorted.forEachIndexed { index, device ->
                Surface(
                    color = ElevatedContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, SteelBorder, RoundedCornerShape(12.dp))
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(AmberContainer)
                        ) {
                            Text(
                                text = "${index + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = SignalAmber
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = device.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { onMoveCameraTitle(device.id, true) },
                            enabled = index > 0,
                            modifier = Modifier.testTag("setup_popup_move_up_${device.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowUpward,
                                contentDescription = "Move ${device.title} up",
                                tint = if (index > 0) MaterialTheme.colorScheme.onSurface else SteelBorder,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { onMoveCameraTitle(device.id, false) },
                            enabled = index < sorted.lastIndex,
                            modifier = Modifier.testTag("setup_popup_move_down_${device.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowDownward,
                                contentDescription = "Move ${device.title} down",
                                tint = if (index < sorted.lastIndex) MaterialTheme.colorScheme.onSurface else SteelBorder,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { onDeleteCameraTitle(device) },
                            modifier = Modifier.testTag("setup_popup_remove_device_${device.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Remove ${device.title}",
                                tint = AlertCoral,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
