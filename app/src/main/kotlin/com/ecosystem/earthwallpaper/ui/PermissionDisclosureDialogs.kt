package com.ecosystem.earthwallpaper.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ecosystem.earthwallpaper.R

/** Shown before `CloudMode.PRO_SATELLITE` is enabled while `proCloudNetworkConsentGranted == false`. */
@Composable
internal fun ProCloudNetworkConsentDialog(
    onAllow: () -> Unit,
    onStayOffline: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onStayOffline,
        title = { Text(text = stringResource(R.string.dialog_consent_title)) },
        text = {
            DisclosureBody {
                DisclosureBlock(
                    title = stringResource(R.string.dialog_consent_why_title),
                    lines = listOf(stringResource(R.string.dialog_consent_why_body)),
                )
                DisclosureBlock(
                    title = stringResource(R.string.dialog_consent_where_title),
                    lines = listOf(
                        stringResource(R.string.dialog_consent_host_matteason),
                        stringResource(R.string.dialog_consent_host_gibs),
                    ),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onAllow) {
                Text(text = stringResource(R.string.dialog_consent_allow))
            }
        },
        dismissButton = {
            TextButton(onClick = onStayOffline) {
                Text(text = stringResource(R.string.dialog_consent_decline))
            }
        },
    )
}

/** Shown before the system `ACCESS_COARSE_LOCATION` prompt; the data never leaves the device. */
@Composable
internal fun LocationRationaleDialog(
    onContinue: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.dialog_location_title)) },
        text = {
            DisclosureBody {
                DisclosureBlock(
                    title = stringResource(R.string.dialog_location_why_title),
                    lines = listOf(stringResource(R.string.dialog_location_why_body)),
                )
                DisclosureBlock(
                    title = stringResource(R.string.dialog_location_where_title),
                    lines = listOf(stringResource(R.string.dialog_location_where_body)),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onContinue) {
                Text(text = stringResource(R.string.dialog_location_continue))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.dialog_cancel))
            }
        },
    )
}

@Composable
internal fun ResetDefaultsConfirmationDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.dialog_reset_title)) },
        text = {
            Text(
                text = stringResource(R.string.dialog_reset_body),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.dialog_reset_confirm),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.dialog_cancel))
            }
        },
    )
}

/** Scrollable so long disclosures stay reachable at `fontScale = 2.0`. */
@Composable
private fun DisclosureBody(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        content()
    }
}

@Composable
private fun DisclosureBlock(title: String, lines: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        lines.forEach { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
