package com.ecosystem.earthwallpaper.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ecosystem.earthwallpaper.R
import com.ecosystem.earthwallpaper.satellites.TleSyncStatus
import com.ecosystem.earthwallpaper.settings.OrbitStationSizePreset
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import com.ecosystem.earthwallpaper.ui.theme.SettingsPlateShape
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private const val CELESTRAK_STATIONS_URL =
    "https://celestrak.org/NORAD/elements/gp.php?GROUP=stations&FORMAT=tle"
private const val ORBIT_SPEED_STEP = 0.5f
private const val REALTIME_SPEED_EPSILON = 0.05f
private const val UNREALISTIC_SPEED_THRESHOLD = 1.05f

@Composable
private fun orbitSizeLabel(preset: OrbitStationSizePreset): String = when (preset) {
    OrbitStationSizePreset.SMALL -> stringResource(R.string.orbit_size_small)
    OrbitStationSizePreset.MEDIUM -> stringResource(R.string.orbit_size_medium)
    OrbitStationSizePreset.LARGE -> stringResource(R.string.orbit_size_large)
}

/** Earth-orbit stations (ISS, Tiangong): visibility, speed, size, labels and Celestrak TLE sync. */
@Composable
internal fun OrbitSettingsSection(
    config: WallpaperConfig,
    tleSyncStatus: TleSyncStatus,
    onOrbitShowIssChange: (Boolean) -> Unit,
    onOrbitShowTiangongChange: (Boolean) -> Unit,
    onOrbitSpeedChange: (Float) -> Unit,
    onOrbitStationSizeChange: (OrbitStationSizePreset) -> Unit,
    onOrbitLabelsChange: (Boolean) -> Unit,
    onOrbitTleAutoUpdateChange: (Boolean) -> Unit,
    onRefreshOrbitTleNow: () -> Unit,
    onGrantOrbitTleConsent: () -> Unit,
    onRevokeOrbitTleConsent: () -> Unit,
) {
    val divider = MaterialTheme.colorScheme.outlineVariant
    var showConsentDialog by rememberSaveable { mutableStateOf(false) }

    SectionCard(title = stringResource(R.string.section_orbit_title)) {
        SwitchSettingRow(
            title = stringResource(R.string.label_orbit_show_iss),
            description = stringResource(R.string.desc_orbit_show_iss),
            checked = config.orbitShowIss,
            onCheckedChange = onOrbitShowIssChange,
        )
        HorizontalDivider(color = divider)
        SwitchSettingRow(
            title = stringResource(R.string.label_orbit_show_tiangong),
            description = stringResource(R.string.desc_orbit_show_tiangong),
            checked = config.orbitShowTiangong,
            onCheckedChange = onOrbitShowTiangongChange,
        )

        if (config.hasAnyOrbitalStationEnabled()) {
            HorizontalDivider(color = divider)
            val realtime = abs(config.orbitSpeedMultiplier - 1f) < REALTIME_SPEED_EPSILON
            SettingSlider(
                label = stringResource(R.string.label_orbit_speed),
                valueText = if (realtime) {
                    stringResource(R.string.orbit_speed_realtime_value)
                } else {
                    stringResource(R.string.orbit_speed_value, config.orbitSpeedMultiplier)
                },
                value = config.orbitSpeedMultiplier,
                valueRange = WallpaperConfig.MIN_ORBIT_SPEED..WallpaperConfig.MAX_ORBIT_SPEED,
                step = ORBIT_SPEED_STEP,
                onValueChange = onOrbitSpeedChange,
            )
            if (config.orbitSpeedMultiplier > UNREALISTIC_SPEED_THRESHOLD) {
                OrbitSpeedWarning()
            }

            Text(
                text = stringResource(R.string.label_orbit_station_size),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SegmentedChoiceRow(
                options = OrbitStationSizePreset.entries.toList(),
                selected = config.orbitStationSizePreset,
                label = { preset -> orbitSizeLabel(preset) },
                onSelect = onOrbitStationSizeChange,
            )
            HorizontalDivider(color = divider)
            SwitchSettingRow(
                title = stringResource(R.string.label_orbit_labels),
                description = stringResource(R.string.desc_orbit_labels),
                checked = config.orbitLabelsEnabled,
                onCheckedChange = onOrbitLabelsChange,
            )
            HorizontalDivider(color = divider)
            SwitchSettingRow(
                title = stringResource(R.string.label_orbit_tle_online),
                description = stringResource(R.string.desc_orbit_tle_online),
                checked = config.orbitTleAutoUpdateEnabled && config.orbitTleNetworkConsentGranted,
                onCheckedChange = { enable ->
                    if (enable && !config.orbitTleNetworkConsentGranted) {
                        showConsentDialog = true
                    } else {
                        onOrbitTleAutoUpdateChange(enable)
                    }
                },
            )
            TleSyncStatusCard(
                status = tleSyncStatus,
                consentGranted = config.orbitTleNetworkConsentGranted,
                onRefresh = {
                    if (config.orbitTleNetworkConsentGranted) {
                        onRefreshOrbitTleNow()
                    } else {
                        showConsentDialog = true
                    }
                },
                onRevoke = onRevokeOrbitTleConsent,
            )
        }
    }

    if (showConsentDialog) {
        OrbitTleNetworkConsentDialog(
            onAllow = {
                showConsentDialog = false
                onGrantOrbitTleConsent()
            },
            onStayOffline = { showConsentDialog = false },
        )
    }
}

@Composable
private fun OrbitSpeedWarning() {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        color = colors.tertiaryContainer,
        shape = SettingsPlateShape,
        border = BorderStroke(1.dp, colors.tertiary.copy(alpha = 0.4f)),
    ) {
        Text(
            text = stringResource(R.string.warn_orbit_speed_unrealistic),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onTertiaryContainer,
            modifier = Modifier.padding(12.dp),
        )
    }
}

private fun formatTleDate(epochMillis: Long, pattern: String): String =
    if (epochMillis <= 0L) "—" else SimpleDateFormat(pattern, Locale.getDefault()).format(Date(epochMillis))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TleSyncStatusCard(
    status: TleSyncStatus,
    consentGranted: Boolean,
    onRefresh: () -> Unit,
    onRevoke: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dateTimePattern = "dd.MM.yyyy HH:mm"
    val datePattern = "dd.MM.yyyy"
    val stale = when (status) {
        is TleSyncStatus.Cached -> status.isStaleOver7Days
        is TleSyncStatus.BundledOffline -> status.isStaleOver7Days
        is TleSyncStatus.FallbackBundled -> status.isStaleOver7Days
        TleSyncStatus.Syncing, TleSyncStatus.Unavailable -> false
    }
    val dotColor = when (status) {
        is TleSyncStatus.Cached -> colors.tertiary
        TleSyncStatus.Syncing -> colors.primary
        is TleSyncStatus.BundledOffline -> colors.outline
        is TleSyncStatus.FallbackBundled, TleSyncStatus.Unavailable -> colors.error
    }
    val statusText = when (status) {
        is TleSyncStatus.Cached -> stringResource(
            R.string.orbit_tle_status_updated,
            formatTleDate(status.updatedAtMillis, dateTimePattern),
        )
        is TleSyncStatus.BundledOffline -> stringResource(
            R.string.orbit_tle_status_bundled_offline,
            formatTleDate(status.tleEpochMillis, datePattern),
        )
        is TleSyncStatus.FallbackBundled -> stringResource(
            R.string.orbit_tle_status_network_fallback,
            formatTleDate(status.tleEpochMillis, datePattern),
        )
        TleSyncStatus.Syncing -> stringResource(R.string.orbit_tle_status_syncing)
        TleSyncStatus.Unavailable -> stringResource(R.string.orbit_tle_status_unavailable)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colors.surfaceContainerHigh,
        shape = SettingsPlateShape,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(dotColor, CircleShape),
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (status is TleSyncStatus.Cached) {
                Text(
                    text = stringResource(R.string.orbit_tle_status_cached_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            if (stale) {
                Text(
                    text = stringResource(R.string.orbit_tle_status_stale_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.tertiary,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Button(
                    onClick = onRefresh,
                    enabled = status !is TleSyncStatus.Syncing,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(text = stringResource(R.string.action_orbit_tle_refresh_now), maxLines = 2)
                }
                if (consentGranted) {
                    TextButton(
                        onClick = onRevoke,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.action_orbit_tle_revoke_consent),
                            color = colors.error,
                            maxLines = 2,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OrbitTleNetworkConsentDialog(
    onAllow: () -> Unit,
    onStayOffline: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onStayOffline,
        title = { Text(text = stringResource(R.string.dialog_orbit_consent_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.dialog_orbit_consent_why_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.dialog_orbit_consent_why_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.dialog_orbit_consent_where_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.dialog_orbit_consent_host_celestrak),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = CELESTRAK_STATIONS_URL,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onAllow, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(text = stringResource(R.string.dialog_orbit_consent_allow))
            }
        },
        dismissButton = {
            TextButton(onClick = onStayOffline, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(text = stringResource(R.string.dialog_orbit_consent_decline))
            }
        },
    )
}
