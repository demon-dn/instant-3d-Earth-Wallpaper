package com.ecosystem.earthwallpaper.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.ecosystem.earthwallpaper.clouds.ProCloudStatus
import com.ecosystem.earthwallpaper.settings.CloudMode
import com.ecosystem.earthwallpaper.settings.ProCloudSource
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import com.ecosystem.earthwallpaper.ui.theme.SettingsPlateShape
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Composable
internal fun cloudModeLabel(mode: CloudMode): String = when (mode) {
    CloudMode.BASIC_PROCEDURAL -> stringResource(R.string.cloud_mode_basic)
    CloudMode.PRO_SATELLITE -> stringResource(R.string.cloud_mode_pro)
    CloudMode.OFF -> stringResource(R.string.cloud_mode_off)
}

/** Section 3: cloud mode, coverage/speed/shadows, Pro source and the Pro status card. */
@Composable
internal fun CloudSettingsSection(
    config: WallpaperConfig,
    proCloudStatus: ProCloudStatus,
    onSetCloudMode: (CloudMode) -> Unit,
    onCloudCoverageChange: (Float) -> Unit,
    onCloudSpeedChange: (Float) -> Unit,
    onCloudShadowsChange: (Boolean) -> Unit,
    onProCloudSourceChange: (ProCloudSource) -> Unit,
    onRefreshProClouds: () -> Unit,
    onGrantProCloudConsent: () -> Unit,
    onRevokeProCloudConsent: () -> Unit,
) {
    var showConsentDialog by rememberSaveable { mutableStateOf(false) }

    SectionCard(title = stringResource(R.string.section_clouds_title)) {
        Text(
            text = stringResource(R.string.label_cloud_mode),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SegmentedChoiceRow(
            options = CloudMode.entries.toList(),
            selected = config.cloudMode,
            label = { mode -> cloudModeLabel(mode) },
            onSelect = { mode ->
                if (mode == CloudMode.PRO_SATELLITE && !config.proCloudNetworkConsentGranted) {
                    showConsentDialog = true
                } else {
                    onSetCloudMode(mode)
                }
            },
        )
        Text(
            text = when (config.cloudMode) {
                CloudMode.BASIC_PROCEDURAL -> stringResource(R.string.desc_cloud_mode_basic)
                CloudMode.PRO_SATELLITE -> stringResource(R.string.desc_cloud_mode_pro)
                CloudMode.OFF -> stringResource(R.string.desc_cloud_mode_off)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (config.cloudMode != CloudMode.OFF) {
            SettingSlider(
                label = stringResource(R.string.label_cloud_coverage),
                valueText = stringResource(
                    R.string.cloud_coverage_value,
                    (config.cloudCoverage * 100f).roundToInt(),
                ),
                value = config.cloudCoverage,
                valueRange = WallpaperConfig.MIN_CLOUD_COVERAGE..WallpaperConfig.MAX_CLOUD_COVERAGE,
                step = 0.01f,
                onValueChange = onCloudCoverageChange,
            )
            SettingSlider(
                label = stringResource(R.string.label_cloud_speed),
                valueText = stringResource(R.string.cloud_speed_value, config.cloudSpeedMultiplier),
                value = config.cloudSpeedMultiplier,
                valueRange = WallpaperConfig.MIN_CLOUD_SPEED..WallpaperConfig.MAX_CLOUD_SPEED,
                step = 0.1f,
                onValueChange = onCloudSpeedChange,
            )
            SwitchSettingRow(
                title = stringResource(R.string.label_cloud_shadows),
                description = stringResource(R.string.desc_cloud_shadows),
                checked = config.cloudShadowsEnabled,
                onCheckedChange = onCloudShadowsChange,
            )
        }

        if (config.cloudMode == CloudMode.PRO_SATELLITE) {
            ProSourcePicker(
                selected = config.proCloudSource,
                onSelected = onProCloudSourceChange,
            )
            ProCloudStatusCard(
                status = proCloudStatus,
                onRefresh = onRefreshProClouds,
                onRevoke = onRevokeProCloudConsent,
            )
        }
    }

    if (showConsentDialog) {
        ProCloudNetworkConsentDialog(
            onAllow = {
                showConsentDialog = false
                onGrantProCloudConsent()
            },
            onStayOffline = { showConsentDialog = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProSourcePicker(
    selected: ProCloudSource,
    onSelected: (ProCloudSource) -> Unit,
) {
    Text(
        text = stringResource(R.string.label_pro_source),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ProCloudSource.entries.forEach { source ->
            OptionChip(
                selected = selected == source,
                label = when (source) {
                    ProCloudSource.MATTEASON_EUMETSAT -> stringResource(R.string.pro_source_eumetsat)
                    ProCloudSource.NASA_GIBS -> stringResource(R.string.pro_source_gibs)
                },
                onClick = { onSelected(source) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProCloudStatusCard(
    status: ProCloudStatus,
    onRefresh: () -> Unit,
    onRevoke: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val timeFormat = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val statusText: String
    val endpoint: String?
    val dotColor = when (status) {
        is ProCloudStatus.LiveUpdated -> colors.tertiary
        is ProCloudStatus.Updating -> colors.primary
        is ProCloudStatus.FromCache -> colors.secondary
        is ProCloudStatus.FallbackProcedural -> colors.error
        ProCloudStatus.AwaitingNetworkConsent, ProCloudStatus.Disabled -> colors.outline
    }
    when (status) {
        ProCloudStatus.Disabled -> {
            statusText = stringResource(R.string.pro_status_idle)
            endpoint = null
        }
        ProCloudStatus.AwaitingNetworkConsent -> {
            statusText = stringResource(R.string.pro_status_awaiting_consent)
            endpoint = null
        }
        is ProCloudStatus.Updating -> {
            statusText = stringResource(R.string.pro_status_updating)
            endpoint = status.endpointUrl
        }
        is ProCloudStatus.LiveUpdated -> {
            statusText = stringResource(
                R.string.pro_status_live,
                timeFormat.format(Date(status.timestampEpochMs)),
            )
            endpoint = status.endpointUrl
        }
        is ProCloudStatus.FromCache -> {
            statusText = stringResource(
                R.string.pro_status_cache,
                timeFormat.format(Date(status.timestampEpochMs)),
            )
            endpoint = status.endpointUrl
        }
        is ProCloudStatus.FallbackProcedural -> {
            statusText = stringResource(R.string.pro_status_fallback)
            endpoint = status.endpointUrl
        }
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
            Text(
                text = stringResource(R.string.pro_status_title),
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface,
            )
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
            if (!endpoint.isNullOrBlank()) {
                Text(
                    text = stringResource(
                        R.string.pro_status_endpoint,
                        endpoint.removePrefix("https://").substringBefore('/'),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            Text(
                text = stringResource(R.string.pro_cloud_transparency),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Button(
                    onClick = onRefresh,
                    enabled = status !is ProCloudStatus.Updating &&
                        status != ProCloudStatus.AwaitingNetworkConsent,
                ) {
                    Text(text = stringResource(R.string.action_refresh_now), maxLines = 2)
                }
                TextButton(onClick = onRevoke) {
                    Text(
                        text = stringResource(R.string.action_revoke_network),
                        color = colors.error,
                        maxLines = 2,
                    )
                }
            }
        }
    }
}
