package com.template.uikit.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.template.uikit.theme.Icons
import com.template.uikit.theme.ShapeToken
import com.template.uikit.theme.Theme

/**
 * Connectivity display kind — ui-kit vocabulary only. Features map their
 * domain connectivity state (`NetworkState` in `:domain`) onto this enum;
 * `:ui-kit` never imports domain entities.
 */
enum class NetworkStatusKind {
    /** Online over Wi-Fi — banner hidden. */
    ONLINE_WIFI,

    /** Online over cellular — banner hidden. */
    ONLINE_CELLULAR,

    /** Online over ethernet/VPN/other — banner hidden. */
    ONLINE_OTHER,

    /** No default network at all (airplane mode / radios off). */
    OFFLINE,

    /** Network present but internet unvalidated (captive portal / no uplink). */
    NO_INTERNET,

    /** Online but metered — caution before large transfers. */
    METERED,
}

/**
 * Inline connectivity banner: renders only for problem states
 * ([NetworkStatusKind.OFFLINE] error-tinted, `NO_INTERNET`/`METERED`
 * warning-tinted) and renders **nothing** while online, so callers can
 * place it unconditionally above content. [message] is caller-localised
 * copy (ui-kit hardcodes no strings) and optional — online callers
 * legitimately have no message to pass; [actionLabel]/[onAction]
 * optionally attach one action (typically "Open settings" / "Retry").
 */
@Composable
fun NetworkStatusBanner(
    status: NetworkStatusKind,
    message: String? = null,
    modifier: Modifier = Modifier,
    iconContentDescription: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionEnabled: Boolean = true,
) {
    val isProblem = status == NetworkStatusKind.OFFLINE ||
        status == NetworkStatusKind.NO_INTERNET ||
        status == NetworkStatusKind.METERED
    if (!isProblem) return
    val errorTinted = status == NetworkStatusKind.OFFLINE
    Surface(
        modifier = modifier.padding(horizontal = Theme.spacing.md, vertical = Theme.spacing.sm),
        color = if (errorTinted) SurfaceColor.ERROR_CONTAINER else SurfaceColor.WARNING_CONTAINER,
        shape = ShapeToken.SMALL,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Theme.spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Theme.spacing.sm),
        ) {
            Icon(
                // OFFLINE and NO_INTERNET both mean "no usable internet":
                // the off glyph, not a healthy-signal glyph.
                icon = if (status == NetworkStatusKind.OFFLINE ||
                    status == NetworkStatusKind.NO_INTERNET
                ) Icons.WifiOff else Icons.Wifi,
                contentDescription = iconContentDescription,
                tint = if (errorTinted) IconTint.ON_ERROR_CONTAINER else IconTint.ON_WARNING_CONTAINER,
                modifier = Modifier.size(Theme.spacing.iconMd),
            )
            if (message != null) {
                Text(
                    text = message,
                    role = TextRole.BODY_MEDIUM,
                    color = if (errorTinted) {
                        TextColor.ON_ERROR_CONTAINER
                    } else {
                        TextColor.ON_WARNING_CONTAINER
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            if (actionLabel != null && onAction != null) {
                Button(
                    text = actionLabel,
                    onClick = onAction,
                    variant = ButtonVariant.TEXT,
                    enabled = actionEnabled,
                    minHeight = Theme.spacing.tileSm,
                )
            }
        }
    }
}

/**
 * Location/GPS display state — ui-kit vocabulary only. Features map the
 * domain location fix + permission/provider state onto this sealed model;
 * coordinate/accuracy strings arrive pre-formatted (formatting is a
 * feature locale concern, never this module's).
 */
sealed interface LocationUiState {
    /** A fix is available; [coordinateText] is pre-formatted. */
    data class Available(
        val coordinateText: String,
        val accuracyText: String? = null,
    ) : LocationUiState

    /** Location services are turned off device-wide (open Settings). */
    data object ProviderOff : LocationUiState

    /** Runtime permission missing (feature owns the request launcher). */
    data object PermissionDenied : LocationUiState

    /** Permission + provider fine, but no fix yet. */
    data object NoFix : LocationUiState

    /** A one-shot fix is in flight. */
    data object Loading : LocationUiState
}

/**
 * GPS status card: glyph + title + state line (+ optional accuracy tail),
 * with up to two caller-labelled actions (typically "Get current location"
 * and "Open settings"). The widget owns only presentation — the primary
 * action's meaning per state is the caller's decision (request permission
 * when denied, open Settings when off, fetch a fix when available).
 * Actions are disabled while [LocationUiState.Loading]. For the
 * text-less states (ProviderOff/PermissionDenied/NoFix) [supportingText]
 * carries the explanation — without it the card shows glyph + title only.
 */
@Composable
fun LocationStatusCard(
    title: String,
    state: LocationUiState,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    iconContentDescription: String? = null,
    primaryActionLabel: String? = null,
    onPrimaryAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    actionsEnabled: Boolean = true,
) {
    val (icon, stateText) = when (state) {
        is LocationUiState.Available -> Icons.GpsFixed to state.coordinateText
        LocationUiState.ProviderOff -> Icons.LocationOff to null
        LocationUiState.PermissionDenied -> Icons.LocationOff to null
        LocationUiState.NoFix -> Icons.Location to null
        LocationUiState.Loading -> Icons.MyLocation to null
    }
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Theme.spacing.md),
            verticalArrangement = Arrangement.spacedBy(Theme.spacing.sm),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Theme.spacing.sm),
            ) {
                Icon(
                    icon = icon,
                    contentDescription = iconContentDescription,
                    modifier = Modifier.size(Theme.spacing.xl),
                )
                Text(text = title, role = TextRole.TITLE_MEDIUM)
            }
            if (stateText != null) {
                Text(text = stateText, role = TextRole.BODY_LARGE)
            }
            if (state is LocationUiState.Loading) {
                // Reuse the design-system spinner at inline size.
                CircularProgressIndicator(modifier = Modifier.size(Theme.spacing.xl))
            }
            val accuracy = (state as? LocationUiState.Available)?.accuracyText
            if (accuracy != null) {
                Text(
                    text = accuracy,
                    role = TextRole.BODY_SMALL,
                    color = TextColor.ON_SURFACE_VARIANT,
                )
            }
            if (supportingText != null) {
                Text(
                    text = supportingText,
                    role = TextRole.BODY_SMALL,
                    color = TextColor.ON_SURFACE_VARIANT,
                )
            }
            // While a fix is loading the actions would double-fetch:
            // freeze them regardless of the caller's actionsEnabled.
            val effectiveActionsEnabled = actionsEnabled && state !is LocationUiState.Loading
            if (primaryActionLabel != null && onPrimaryAction != null) {
                Button(
                    text = primaryActionLabel,
                    onClick = onPrimaryAction,
                    variant = ButtonVariant.FILLED_TONAL,
                    enabled = effectiveActionsEnabled,
                )
            }
            if (secondaryActionLabel != null && onSecondaryAction != null) {
                Button(
                    text = secondaryActionLabel,
                    onClick = onSecondaryAction,
                    variant = ButtonVariant.TEXT,
                    enabled = effectiveActionsEnabled,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ConnectivityPreview() {
    Theme {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Theme.spacing.md),
            verticalArrangement = Arrangement.spacedBy(Theme.spacing.sm),
        ) {
            NetworkStatusBanner(
                status = NetworkStatusKind.OFFLINE,
                message = "You're offline. Changes save on this device.",
                actionLabel = "Settings",
                onAction = {},
            )
            NetworkStatusBanner(
                status = NetworkStatusKind.METERED,
                message = "Metered connection — sync may use data.",
            )
            // Online renders nothing (by design).
            NetworkStatusBanner(status = NetworkStatusKind.ONLINE_WIFI, message = "Online")
            LocationStatusCard(
                title = "GPS location",
                state = LocationUiState.Available(
                    coordinateText = "37.7749 N, 122.4194 W",
                    accuracyText = "Accuracy ±8 m",
                ),
                primaryActionLabel = "Update location",
                onPrimaryAction = {},
                secondaryActionLabel = "Open settings",
                onSecondaryAction = {},
            )
            LocationStatusCard(
                title = "GPS location",
                state = LocationUiState.ProviderOff,
                supportingText = "Turn on location services to tag photos and surveys.",
                primaryActionLabel = "Open settings",
                onPrimaryAction = {},
            )
            LocationStatusCard(
                title = "GPS location",
                state = LocationUiState.Loading,
            )
        }
    }
}
