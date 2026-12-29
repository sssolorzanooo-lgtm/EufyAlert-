package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppRuleEntity
import com.example.data.CameraPriorityEntity
import com.example.data.FaceScanStatus
import com.example.data.FaceScorer
import com.example.data.ThumbnailPriority
import com.example.ui.SimulateLabState
import com.example.ui.SimulatePhotoItem
import com.example.ui.components.AppIconBadge
import com.example.ui.components.CameraThumbnail
import com.example.ui.components.formatWindowDuration
import com.example.ui.evaluateSimulateLab
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.ClearEmerald
import com.example.ui.theme.ElevatedContainer
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SteelBorder

@Composable
fun SimulateScreen(
    rules: List<AppRuleEntity>,
    cameraPriorities: List<CameraPriorityEntity>,
    selectedRuleId: String,
    isSimulationRunning: Boolean,
    labState: SimulateLabState = SimulateLabState(),
    simulatedBundlesCount: Int = 0,
    onSelectRule: (String) -> Unit,
    onSelectCameraTitle: (String) -> Unit = {},
    onToggleComparePreferFaces: (Boolean) -> Unit = {},
    onAddPhotos: (List<Uri>) -> Unit = {},
    onMovePhoto: (String, Boolean) -> Unit = { _, _ -> },
    onRemovePhoto: (String) -> Unit = {},
    onClearDraft: () -> Unit = {},
    onSaveAsSimulatedBundle: () -> Unit = {},
    onClearSimulatedBundles: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onAddPhotos(uris)
        }
    }

    val selectedRule = rules.firstOrNull { it.id == selectedRuleId } ?: rules.firstOrNull()
    val cameraTitles = remember(cameraPriorities, labState.selectedCameraTitle) {
        val sorted = cameraPriorities.sortedBy { it.sortOrder }.map { it.title }
        val base = if (sorted.isNotEmpty()) sorted else listOf("Doorbell", "Walkway", "Patio")
        if (labState.selectedCameraTitle in base) base else listOf(labState.selectedCameraTitle) + base
    }
    val selection = remember(labState, cameraPriorities, selectedRule?.thumbnailPriority) {
        evaluateSimulateLab(
            lab = labState,
            orderedPriorities = cameraPriorities,
            mode = selectedRule?.thumbnailPriority ?: ThumbnailPriority.PRIORITY_ORDER
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxSize()
            .testTag("simulate_screen")
    ) {
        item(key = "sim_header") {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.simulate_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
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
                            text = stringResource(R.string.badge_simulated),
                            style = MaterialTheme.typography.labelSmall,
                            color = SignalAmber,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.simulate_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (rules.isNotEmpty()) {
            item(key = "rule_picker") {
                Column {
                    Text(
                        text = "TARGET APP RULE",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        rules.forEach { rule ->
                            val selected = rule.id == selectedRule?.id
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectRule(rule.id) },
                                label = {
                                    Text(
                                        text = "${rule.appName} · ${formatWindowDuration(rule.windowSeconds)}",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                },
                                leadingIcon = {
                                    AppIconBadge(
                                        iconKey = rule.iconKey,
                                        accentColor = Color(rule.accentHex),
                                        size = 22.dp,
                                        showBorder = false
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AmberContainer,
                                    selectedLabelColor = SignalAmber,
                                    containerColor = SlateSurface,
                                    labelColor = MaterialTheme.colorScheme.onSurface
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = SteelBorder,
                                    selectedBorderColor = SignalAmber.copy(alpha = 0.65f)
                                ),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("sim_rule_chip_${rule.id}")
                            )
                        }
                    }
                }
            }
        }

        item(key = "camera_picker") {
            Column {
                Text(
                    text = "BURST CAMERA (ONE CAMERA)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    cameraTitles.forEach { title ->
                        val selected = title == labState.selectedCameraTitle
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectCameraTitle(title) },
                            label = {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AmberContainer,
                                selectedLabelColor = SignalAmber,
                                containerColor = SlateSurface,
                                labelColor = MaterialTheme.colorScheme.onSurface
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = SteelBorder,
                                selectedBorderColor = SignalAmber.copy(alpha = 0.65f)
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("sim_camera_chip_$title")
                        )
                    }
                }
            }
        }

        item(key = "compare_toggle_card") {
            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SteelBorder, RoundedCornerShape(16.dp))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Face,
                                contentDescription = null,
                                tint = SignalAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.simulate_compare_title),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.simulate_compare_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = labState.comparePreferFaces,
                        onCheckedChange = onToggleComparePreferFaces,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianCanvas,
                            checkedTrackColor = SignalAmber
                        ),
                        modifier = Modifier.testTag("simulate_compare_prefer_faces_switch")
                    )
                }
            }
        }

        item(key = "custom_photo_burst") {
            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SignalAmber.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(AmberContainer)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AddPhotoAlternate,
                                contentDescription = null,
                                tint = SignalAmber,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.simulate_custom_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Offline · Never opens or dismisses real notifications",
                                style = MaterialTheme.typography.labelSmall,
                                color = ClearEmerald
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.simulate_custom_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            enabled = !isSimulationRunning && !labState.isCopying,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SignalAmber,
                                contentColor = ObsidianCanvas
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("pick_custom_photos_button")
                        ) {
                            if (labState.isCopying) {
                                CircularProgressIndicator(
                                    color = ObsidianCanvas,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.AddPhotoAlternate,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(
                                    if (labState.items.isEmpty()) R.string.simulate_pick_photos
                                    else R.string.simulate_add_more_photos
                                ),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                        if (labState.items.isNotEmpty()) {
                            OutlinedButton(
                                onClick = onClearDraft,
                                border = BorderStroke(1.dp, SteelBorder),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("simulate_clear_draft_button")
                            ) {
                                Text(
                                    text = "Clear list",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        if (labState.items.isNotEmpty()) {
            item(key = "results_header") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "${labState.selectedCameraTitle.uppercase()} · ${labState.items.size} PHOTO${if (labState.items.size == 1) "" else "S"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (labState.comparePreferFaces) "Faces: ON" else "Faces: OFF",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (labState.comparePreferFaces) ClearEmerald else SignalAmber,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("simulate_compare_mode_label")
                    )
                }
            }

            itemsIndexed(
                items = labState.items,
                key = { _, item -> item.id }
            ) { index, item ->
                val isCover = selection?.bestEventId == item.id
                val reason = selection?.eventReasons?.get(item.id) ?: ""
                SimulatePhotoResultCard(
                    orderNumber = index + 1,
                    item = item,
                    isCover = isCover,
                    reason = reason,
                    canMoveUp = index > 0,
                    canMoveDown = index < labState.items.lastIndex,
                    onMoveUp = { onMovePhoto(item.id, true) },
                    onMoveDown = { onMovePhoto(item.id, false) },
                    onRemove = { onRemovePhoto(item.id) }
                )
            }

            item(key = "save_bundle_action") {
                Button(
                    onClick = onSaveAsSimulatedBundle,
                    enabled = !labState.isSavingBundle && labState.items.none { it.isScanning },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AmberContainer,
                        contentColor = SignalAmber
                    ),
                    border = BorderStroke(1.dp, SignalAmber.copy(alpha = 0.55f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("simulate_save_bundle_button")
                ) {
                    Text(
                        text = stringResource(R.string.simulate_save_bundle),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }

        item(key = "clear_simulated_bundles") {
            OutlinedButton(
                onClick = onClearSimulatedBundles,
                enabled = simulatedBundlesCount > 0,
                border = BorderStroke(
                    1.dp,
                    if (simulatedBundlesCount > 0) AlertCoral.copy(alpha = 0.55f) else SteelBorder
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("simulate_clear_simulated_bundles_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteSweep,
                    contentDescription = null,
                    tint = if (simulatedBundlesCount > 0) AlertCoral else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (simulatedBundlesCount > 0) {
                        "Clear simulated ($simulatedBundlesCount)"
                    } else {
                        "Clear simulated (0)"
                    },
                    color = if (simulatedBundlesCount > 0) AlertCoral else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item(key = "sim_bottom_spacer") {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SimulatePhotoResultCard(
    orderNumber: Int,
    item: SimulatePhotoItem,
    isCover: Boolean,
    reason: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit
) {
    val scan = item.scanResult
    val borderColor = if (isCover) ClearEmerald else SteelBorder
    val faceStatusText = when {
        item.isScanning -> "Scanning…"
        scan == null || scan.status == FaceScanStatus.UNSCANNED -> "Not scanned"
        scan.status == FaceScanStatus.FAILED -> "Scan failed"
        scan.faceFound -> if (scan.faceCount > 1) "Face found (${scan.faceCount})" else "Face found"
        else -> "No face"
    }
    val scoreText = when {
        item.isScanning -> "Score: —"
        scan?.status == FaceScanStatus.FAILED -> "Score: —"
        scan?.faceFound == true -> "Score: ${FaceScorer.formatScore(scan.bestScore)}"
        else -> "Score: 0"
    }
    val statusColor = when {
        item.isScanning -> SignalAmber
        scan?.status == FaceScanStatus.FAILED -> AlertCoral
        scan?.faceFound == true -> ClearEmerald
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = SlateSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(if (isCover) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(16.dp))
            .testTag("sim_photo_card_${item.id}")
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier
                        .width(96.dp)
                        .height(64.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, borderColor, RoundedCornerShape(10.dp))
                ) {
                    CameraThumbnail(
                        imageRef = item.imageRef,
                        contentDescription = "Simulated photo $orderNumber",
                        modifier = Modifier.fillMaxSize()
                    )
                    Surface(
                        color = ObsidianCanvas.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(bottomEnd = 6.dp),
                        modifier = Modifier.align(Alignment.TopStart)
                    ) {
                        Text(
                            text = "#$orderNumber",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                    if (isCover) {
                        Surface(
                            color = ClearEmerald,
                            shape = RoundedCornerShape(topStart = 6.dp),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .testTag("sim_photo_cover_badge_${item.id}")
                        ) {
                            Text(
                                text = "COVER",
                                style = MaterialTheme.typography.labelSmall,
                                color = ObsidianCanvas,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = if (scan?.faceFound == true) EmeraldContainer else ElevatedContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = faceStatusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = statusColor,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .testTag("sim_photo_face_${item.id}")
                            )
                        }
                        Text(
                            text = scoreText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.testTag("sim_photo_score_${item.id}")
                        )
                    }
                    if (reason.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isCover) ClearEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("sim_photo_reason_${item.id}")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(
                    onClick = onMoveUp,
                    enabled = canMoveUp,
                    modifier = Modifier.testTag("sim_photo_up_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowUpward,
                        contentDescription = "Move photo $orderNumber earlier",
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onMoveDown,
                    enabled = canMoveDown,
                    modifier = Modifier.testTag("sim_photo_down_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowDownward,
                        contentDescription = "Move photo $orderNumber later",
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.testTag("sim_photo_remove_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Remove photo $orderNumber",
                        tint = AlertCoral,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
