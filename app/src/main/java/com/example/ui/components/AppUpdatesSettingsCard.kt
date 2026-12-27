package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.ClearEmerald
import com.example.ui.theme.InfoSky
import com.example.ui.theme.InfoSkyContainer
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SteelBorder
import com.example.updates.AppReleaseInfo
import com.example.updates.AppUpdateStatus
import java.util.Locale

/**
 * Settings section at the bottom of Settings showing current version/build,
 * manual update check, download progress, and install permission guidance.
 */
@Composable
fun AppUpdatesSettingsCard(
    versionName: String,
    versionCode: Int,
    updateStatus: AppUpdateStatus,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: (AppReleaseInfo) -> Unit,
    onOpenInstallPermissionSettings: () -> Unit,
    onInstallDownloadedUpdate: () -> Unit,
    modifier: Modifier = Modifier,
    embedded: Boolean = false
) {
    val isBusy = updateStatus is AppUpdateStatus.Checking || updateStatus is AppUpdateStatus.Downloading

    val content: @Composable () -> Unit = {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .then(if (embedded) Modifier.testTag("settings_app_updates_card") else Modifier)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(if (embedded) 34.dp else 40.dp)
                        .clip(RoundedCornerShape(if (embedded) 10.dp else 12.dp))
                        .background(InfoSkyContainer)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SystemUpdate,
                        contentDescription = null,
                        tint = InfoSky,
                        modifier = Modifier.size(if (embedded) 18.dp else 22.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_updates_title),
                        style = if (embedded) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Version $versionName (build $versionCode)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("settings_updates_current_version")
                    )
                }
            }

            when (updateStatus) {
                AppUpdateStatus.Idle -> Unit
                AppUpdateStatus.Checking -> {
                    Text(
                        text = stringResource(R.string.settings_updates_checking),
                        style = MaterialTheme.typography.bodySmall,
                        color = InfoSky,
                        modifier = Modifier.testTag("settings_updates_status_text")
                    )
                    LinearProgressIndicator(
                        color = InfoSky,
                        trackColor = SteelBorder,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                is AppUpdateStatus.UpToDate -> {
                    Text(
                        text = stringResource(R.string.settings_updates_up_to_date, updateStatus.currentBuild),
                        style = MaterialTheme.typography.bodySmall,
                        color = ClearEmerald,
                        modifier = Modifier.testTag("settings_updates_status_text")
                    )
                }
                AppUpdateStatus.NoReleaseYet -> {
                    Text(
                        text = stringResource(R.string.settings_updates_no_release),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("settings_updates_status_text")
                    )
                }
                is AppUpdateStatus.UpdateAvailable -> {
                    Text(
                        text = stringResource(R.string.settings_updates_available, updateStatus.release.buildNumber),
                        style = MaterialTheme.typography.bodySmall,
                        color = SignalAmber,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.testTag("settings_updates_status_text")
                    )
                    Button(
                        onClick = { onDownloadUpdate(updateStatus.release) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SignalAmber,
                            contentColor = ObsidianCanvas
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("settings_updates_download_button")
                    ) {
                        Text(
                            text = stringResource(R.string.settings_updates_download_install),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                is AppUpdateStatus.Downloading -> {
                    val progress = if (updateStatus.totalBytes > 0L) {
                        (updateStatus.downloadedBytes.toFloat() / updateStatus.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else null
                    val downloadedMb = String.format(Locale.US, "%.1f", updateStatus.downloadedBytes / 1_048_576.0)
                    val progressLabel = if (progress != null) {
                        val totalMb = String.format(Locale.US, "%.1f", updateStatus.totalBytes / 1_048_576.0)
                        val pct = (progress * 100f).toInt()
                        "Downloading build ${updateStatus.release.buildNumber}… $pct% ($downloadedMb / $totalMb MB)"
                    } else {
                        "Downloading build ${updateStatus.release.buildNumber}… $downloadedMb MB"
                    }
                    Text(
                        text = progressLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = InfoSky,
                        modifier = Modifier.testTag("settings_updates_download_progress_text")
                    )
                    if (progress != null) {
                        LinearProgressIndicator(
                            progress = { progress },
                            color = SignalAmber,
                            trackColor = SteelBorder,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_updates_progress_bar")
                        )
                    } else {
                        LinearProgressIndicator(
                            color = SignalAmber,
                            trackColor = SteelBorder,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_updates_progress_bar")
                        )
                    }
                }
                is AppUpdateStatus.ReadyToInstall -> {
                    Text(
                        text = "Build ${updateStatus.release.buildNumber} downloaded and ready to install.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ClearEmerald,
                        modifier = Modifier.testTag("settings_updates_status_text")
                    )
                    Button(
                        onClick = onInstallDownloadedUpdate,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SignalAmber,
                            contentColor = ObsidianCanvas
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("settings_updates_install_button")
                    ) {
                        Text(
                            text = stringResource(R.string.settings_updates_install_button),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                is AppUpdateStatus.NeedsInstallPermission -> {
                    Text(
                        text = stringResource(R.string.settings_updates_needs_permission),
                        style = MaterialTheme.typography.bodySmall,
                        color = SignalAmber,
                        modifier = Modifier.testTag("settings_updates_permission_guidance")
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = onOpenInstallPermissionSettings,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SignalAmber,
                                contentColor = ObsidianCanvas
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("settings_updates_allow_installs_button")
                        ) {
                            Text(
                                text = stringResource(R.string.settings_updates_allow_installs_button),
                                maxLines = 1
                            )
                        }
                        OutlinedButton(
                            onClick = onInstallDownloadedUpdate,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("settings_updates_install_button")
                        ) {
                            Text(
                                text = stringResource(R.string.settings_updates_install_button),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                        }
                    }
                }
                is AppUpdateStatus.Error -> {
                    Text(
                        text = updateStatus.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = AlertCoral,
                        modifier = Modifier.testTag("settings_updates_status_text")
                    )
                    val retryRelease = updateStatus.failedRelease
                    if (retryRelease != null) {
                        Button(
                            onClick = { onDownloadUpdate(retryRelease) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AmberContainer,
                                contentColor = SignalAmber
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("settings_updates_retry_download_button")
                        ) {
                            Text(text = "Retry download")
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onCheckForUpdates,
                enabled = !isBusy,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("check_for_updates_button")
            ) {
                Text(
                    text = stringResource(R.string.settings_updates_check_button),
                    color = if (isBusy) MaterialTheme.colorScheme.onSurfaceVariant else InfoSky
                )
            }
        }
    }

    if (embedded) {
        Box(modifier = modifier.fillMaxWidth()) {
            content()
        }
    } else {
        Surface(
            color = SlateSurface,
            shape = RoundedCornerShape(20.dp),
            modifier = modifier
                .fillMaxWidth()
                .border(1.dp, InfoSky.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                .testTag("settings_app_updates_card")
        ) {
            content()
        }
    }
}
