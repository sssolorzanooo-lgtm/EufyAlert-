package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.CachedThumbnailItem
import com.example.data.ThumbnailExportManager
import com.example.ui.theme.ClearEmerald
import com.example.ui.theme.ElevatedContainer
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.GraphiteContainer
import com.example.ui.theme.InfoSky
import com.example.ui.theme.InfoSkyContainer
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SteelBorder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveThumbnailSheet(
    thumbnails: List<CachedThumbnailItem>,
    isLoading: Boolean,
    isSaving: Boolean,
    selectedEventIds: Set<String>,
    savedEventIds: Set<String>,
    onToggleSelect: (String) -> Unit,
    onSaveSelected: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var expandedEventId by remember { mutableStateOf<String?>(null) }
    val selectedCount = thumbnails.count { it.eventId in selectedEventIds }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SlateSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 280.dp, max = 640.dp)
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .testTag("save_thumbnail_sheet")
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
                        contentDescription = null,
                        tint = InfoSky,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.save_thumbnail_dialog_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = ThumbnailExportManager.DISPLAY_FOLDER,
                        style = MaterialTheme.typography.labelSmall,
                        color = InfoSky,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("save_thumbnail_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = stringResource(R.string.save_thumbnail_dialog_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(14.dp))

            when {
                isLoading -> {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                    ) {
                        CircularProgressIndicator(
                            color = SignalAmber,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }

                thumbnails.isEmpty() -> {
                    Surface(
                        color = GraphiteContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, SteelBorder, RoundedCornerShape(16.dp))
                            .testTag("save_thumbnail_empty_state")
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = stringResource(R.string.save_thumbnail_empty_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.save_thumbnail_empty_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                else -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp)
                    ) {
                        Text(
                            text = "${thumbnails.size} cached ${if (thumbnails.size == 1) "picture" else "pictures"}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onSaveSelected,
                            enabled = !isSaving && selectedCount > 0,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SignalAmber,
                                contentColor = ObsidianCanvas
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("save_selected_thumbnails_button")
                        ) {
                            if (isSaving) {
                                CircularProgressIndicator(
                                    color = ObsidianCanvas,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.SaveAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.save_thumbnail_save_selected, selectedCount),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(thumbnails, key = { it.eventId }) { item ->
                            val isSelected = item.eventId in selectedEventIds
                            val isSaved = item.eventId in savedEventIds
                            val isExpanded = expandedEventId == item.eventId
                            CachedThumbnailRow(
                                item = item,
                                isSelected = isSelected,
                                isSaved = isSaved,
                                isExpanded = isExpanded,
                                isSaving = isSaving,
                                onToggleSelect = { onToggleSelect(item.eventId) },
                                onToggleExpand = {
                                    expandedEventId = if (isExpanded) null else item.eventId
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CachedThumbnailRow(
    item: CachedThumbnailItem,
    isSelected: Boolean,
    isSaved: Boolean,
    isExpanded: Boolean,
    isSaving: Boolean,
    onToggleSelect: () -> Unit,
    onToggleExpand: () -> Unit
) {
    val timeText = remember(item.capturedAtMillis) {
        SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(item.capturedAtMillis))
    }

    val borderColor = when {
        isSelected -> SignalAmber.copy(alpha = 0.75f)
        isSaved -> ClearEmerald.copy(alpha = 0.45f)
        else -> SteelBorder
    }

    Surface(
        color = GraphiteContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(16.dp)
            )
            .testTag("cached_thumbnail_card_${item.eventId}")
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                // Dark letterboxed preview preserves the exact original aspect ratio without cropping.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .width(92.dp)
                        .height(58.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ObsidianCanvas)
                        .border(1.dp, ElevatedContainer, RoundedCornerShape(10.dp))
                        .clickable(onClick = onToggleExpand)
                        .testTag("thumbnail_preview_${item.eventId}")
                ) {
                    CameraThumbnail(
                        imageRef = item.imageRef,
                        contentDescription = "${item.deviceLabel} thumbnail preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onToggleExpand)
                ) {
                    Text(
                        text = item.deviceLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$timeText · ${item.appName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        Surface(
                            color = InfoSkyContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = item.dimensionLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = InfoSky,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (isSaved) {
                            Surface(
                                color = EmeraldContainer,
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.testTag("thumbnail_saved_badge_${item.eventId}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = ClearEmerald,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = stringResource(R.string.save_thumbnail_saved_label),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ClearEmerald
                                    )
                                }
                            }
                        } else if (item.isDismissed) {
                            Text(
                                text = "Dismissed",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelect() },
                    enabled = !isSaving,
                    colors = CheckboxDefaults.colors(
                        checkedColor = SignalAmber,
                        checkmarkColor = ObsidianCanvas,
                        uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant
                    ),
                    modifier = Modifier.testTag("thumbnail_checkbox_${item.eventId}")
                )
            }

            AnimatedVisibility(visible = isExpanded) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(ObsidianCanvas)
                        .border(1.dp, ElevatedContainer, RoundedCornerShape(12.dp))
                        .clickable(onClick = onToggleExpand)
                        .testTag("thumbnail_expanded_preview_${item.eventId}")
                ) {
                    CameraThumbnail(
                        imageRef = item.imageRef,
                        contentDescription = "${item.deviceLabel} full aspect ratio preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(item.aspectRatioValue)
                    )
                }
            }
        }
    }
}
