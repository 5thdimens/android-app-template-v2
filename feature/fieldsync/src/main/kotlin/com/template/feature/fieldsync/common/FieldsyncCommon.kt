package com.template.feature.fieldsync.common

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.template.core.foundation.error.AppError
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.UiText
import com.template.feature.fieldsync.R
import com.template.feature.fieldsync.SurveysRoute
import com.template.feature.fieldsync.GuidelinesRoute
import com.template.feature.fieldsync.SubmissionDetailRoute
import com.template.feature.fieldsync.NewSurveyRoute
import com.template.uikit.component.NavItem
import com.template.uikit.component.NavigationBar
import com.template.uikit.theme.Icons
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Tab indices shared by the bottom bar and Nav3 tab switching in :app. */
const val TAB_SURVEYS: Int = 0
const val TAB_GUIDELINES: Int = 1

fun tabRoute(index: Int): Any = if (index == TAB_GUIDELINES) GuidelinesRoute else SurveysRoute

@Composable
fun FieldsyncBottomBar(
    selectedIndex: Int,
    onSelectTab: (Int) -> Unit,
    /** Bar-wide freeze while the current tab is mid-operation (save/delete). */
    enabled: Boolean = true,
) {
    NavigationBar(
        items = listOf(
            NavItem(icon = Icons.Clipboard, label = stringResource(R.string.fs_tab_surveys)),
            NavItem(icon = Icons.GuidelinesBook, label = stringResource(R.string.fs_tab_guidelines)),
        ),
        selectedIndex = selectedIndex,
        onSelect = onSelectTab,
        enabled = enabled,
    )
}

/** Routes that keep the tab bar visible (Sign In stands alone pre-auth). */
fun isTabBarRoute(route: Any?): Boolean =
    route is SurveysRoute || route is GuidelinesRoute ||
        route is SubmissionDetailRoute || route is NewSurveyRoute

/** Maps domain/UI-state error keys to localised copy (media-slice pattern). */
@StringRes
fun surveyErrorKeyToRes(key: String?): Int = when (key) {
    "survey_error_invalid_credentials" -> R.string.fs_error_signin_failed
    "survey_error_not_found" -> R.string.fs_detail_not_found
    "survey_error_location" -> R.string.fs_error_location_snackbar
    "survey_error_validation" -> R.string.fs_error_validation
    "survey_error_gps" -> R.string.fs_error_gps
    "survey_error_photo_failed" -> R.string.fs_error_photo_failed
    "survey_error_photo_launch" -> R.string.fs_error_photo_launch
    "survey_error_camera_permission" -> R.string.fs_error_camera_permission
    "location_error_permission_denied" -> R.string.fs_error_location_permission_denied
    "location_error_provider_off" -> R.string.fs_error_location_provider_off
    "location_error_no_fix" -> R.string.fs_error_location_no_fix
    "location_error_timeout" -> R.string.fs_error_location_timeout
    else -> R.string.fs_error_generic
}

/**
 * Error → localisable notification copy (business key, else generic).
 * The location timeout is an `AppError.Network` (no userFacingKey), so it
 * is matched by code here — mirroring the media slice's mapping.
 */
fun AppError.toSurveyUiText(): UiText {
    val key = (this as? AppError.Business)?.userFacingKey
        ?: when (
            (this as? AppError.System)?.code
                ?: (this as? AppError.Network)?.code
        ) {
            "ERR_LOCATION_TIMEOUT" -> "location_error_timeout"
            else -> null
        }
    return UiText.Res(surveyErrorKeyToRes(key))
}

/** User-facing key → notification copy, for failures raised as bare keys. */
fun surveyErrorKeyToUiText(key: String?): UiText = UiText.Res(surveyErrorKeyToRes(key))

internal suspend fun NotificationCenter.confirmClearSurveys(count: Int): Boolean = confirmDialog(
    title = UiText.Res(R.string.fs_clear_confirm_title),
    message = UiText.Res(R.string.fs_clear_confirm_message, count),
    confirmLabel = UiText.Res(R.string.fs_delete),
    dismissLabel = UiText.Res(R.string.fs_cancel),
    destructive = true,
    severity = NotificationSeverity.ERROR,
)

/** List-row timestamp: "Dec 9, 14:22" (UTC, per Breeze voice rules). */
private val LIST_TS: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.US).withZone(ZoneOffset.UTC)

/** Detail timestamp: "2026-12-09 14:22 UTC". */
private val DETAIL_TS: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US).withZone(ZoneOffset.UTC)

fun formatListTimestamp(instant: Instant): String = LIST_TS.format(instant)

fun formatDetailTimestamp(instant: Instant): String = DETAIL_TS.format(instant) + " UTC"

/** Decimal degrees, 4dp: "45.5152 N, -122.6784 W" (design format). */
fun formatCoordinates(latitude: Double, longitude: Double): String {
    val latDir = if (latitude >= 0) "N" else "S"
    val lonDir = if (longitude >= 0) "E" else "W"
    return String.format(
        Locale.US,
        "%.4f %s, %.4f %s",
        kotlin.math.abs(latitude), latDir, kotlin.math.abs(longitude), lonDir,
    )
}

/** Trims trailing zeros for metric attribute values: 74.5 / 28 / 64.2. */
fun formatDecimal(value: Double): String {
    val s = String.format(Locale.US, "%.1f", value)
    return s.removeSuffix(".0")
}
