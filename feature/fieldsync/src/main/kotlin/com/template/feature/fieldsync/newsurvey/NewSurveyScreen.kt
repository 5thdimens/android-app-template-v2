package com.template.feature.fieldsync.newsurvey

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.template.core.notifications.LocalNotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.UiText
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.survey.model.ExposureCondition
import com.template.domain.survey.model.Survey
import com.template.domain.survey.model.VegetationType
import com.template.feature.fieldsync.R
import com.template.feature.fieldsync.common.FieldsyncBottomBar
import com.template.feature.fieldsync.common.TAB_SURVEYS
import com.template.feature.fieldsync.common.formatCoordinates
import com.template.uikit.component.Button
import com.template.uikit.component.ButtonVariant
import com.template.uikit.component.Card
import com.template.uikit.component.CardVariant
import com.template.uikit.component.CheckboxTileOption
import com.template.uikit.component.DateField
import com.template.uikit.component.DecimalField
import com.template.uikit.component.Divider
import com.template.uikit.component.ExposedDropdownMenu
import com.template.uikit.component.FormField
import com.template.uikit.component.ImeAction
import com.template.uikit.component.ImageField
import com.template.uikit.component.LoadingState
import com.template.uikit.component.LocationStatusCard
import com.template.uikit.component.LocationUiState
import com.template.uikit.component.PermissionRationaleDialog
import com.template.uikit.component.RadioTileOption
import com.template.uikit.component.Scaffold
import com.template.uikit.component.Text
import com.template.uikit.component.TextAreaField
import com.template.uikit.component.TextColor
import com.template.uikit.component.TextField
import com.template.uikit.component.TextRole
import com.template.uikit.component.TimeField
import com.template.uikit.theme.Icons
import com.template.uikit.theme.ShapeToken
import com.template.uikit.theme.Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun NewSurveyScreen(
    viewModel: NewSurveyViewModel,
    isEdit: Boolean,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val notifier = LocalNotificationCenter.current

    // While a save is in flight, system Back is swallowed (mirrors
    // CameraScreen): popping the entry clears this entry-scoped VM and
    // cancels the save mid-flight with no feedback. The toolbar back
    // and tab bar are disabled by the same flag below.
    BackHandler(enabled = state.isSaving) { }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onScreenResumed()
    }

    var showLocationRationale by rememberSaveable { mutableStateOf(false) }
    var locationLaunchInFlight by remember { mutableStateOf(false) }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        locationLaunchInFlight = false
        val granted = results[AppPermission.LOCATION_FINE.androidName] == true ||
            results[AppPermission.LOCATION_COARSE.androidName] == true
        viewModel.onLocationPermissionResult(granted)
    }

    fun requestLocationPermission() {
        if (locationLaunchInFlight) return
        locationLaunchInFlight = true
        try {
            locationPermissionLauncher.launch(
                arrayOf(
                    AppPermission.LOCATION_FINE.androidName,
                    AppPermission.LOCATION_COARSE.androidName,
                ),
            )
        } catch (t: Exception) {
            locationLaunchInFlight = false
            notifier?.snackbar(
                UiText.Res(R.string.fs_error_generic),
                severity = NotificationSeverity.ERROR,
            )
        }
    }

    fun openAppSettings() {
        try {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                ),
            )
        } catch (t: Exception) {
            notifier?.snackbar(
                UiText.Res(R.string.fs_error_generic),
                severity = NotificationSeverity.ERROR,
            )
        }
    }

    fun onLocationPrimaryAction() {
        val location = state.location
        val denied = location.permission as? PermissionState.Denied
        when {
            denied != null && !denied.canAskAgain -> openAppSettings()
            location.error == SurveyLocationError.PROVIDER_OFF ->
                viewModel.openLocationSettings()
            location.permission is PermissionState.Granted ->
                viewModel.fetchCurrentLocation()
            else -> showLocationRationale = true
        }
    }

    LaunchedEffect(state.savedSurveyId) {
        if (state.savedSurveyId != null) onSaved()
    }
    Scaffold(
        modifier = modifier,
        title = stringResource(if (isEdit) R.string.fs_edit_title else R.string.fs_new_title),
        onBack = onBack,
        backContentDescription = stringResource(R.string.fs_back),
        backEnabled = !state.isSaving,
        bottomBar = {
            FieldsyncBottomBar(
                selectedIndex = TAB_SURVEYS,
                onSelectTab = onSelectTab,
                enabled = !state.isSaving,
            )
        },
    ) { innerPadding ->
        NewSurveyContent(
            state = state,
            onLocationChange = viewModel::onLocationChange,
            onCanopyChange = viewModel::onCanopyChange,
            onVegetationChange = viewModel::onVegetationChange,
            onSoilChange = viewModel::onSoilChange,
            onExposureChange = viewModel::onExposureChange,
            onStandingWaterChange = viewModel::onStandingWaterChange,
            onErosionRiskChange = viewModel::onErosionRiskChange,
            onDateSelected = viewModel::onDateSelected,
            onTimeSelected = viewModel::onTimeSelected,
            onGpsChange = viewModel::onGpsChange,
            onLocationAction = ::onLocationPrimaryAction,
            onNotesChange = viewModel::onNotesChange,
            onPhotoBytesPicked = viewModel::onPhotoBytesPicked,
            onPhotoPickFailed = viewModel::onPhotoPickFailed,
            onPhotoRemoved = viewModel::onPhotoRemoved,
            onPhotoLaunchFailed = viewModel::onPhotoLaunchFailed,
            onCameraPermissionDenied = viewModel::onCameraPermissionDenied,
            onSaveDraft = viewModel::onSaveDraft,
            onQueueSync = viewModel::onQueueSync,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        )
    }

    if (showLocationRationale) {
        PermissionRationaleDialog(
            title = stringResource(R.string.fs_gps_rationale_title),
            message = stringResource(R.string.fs_gps_rationale_message),
            confirmLabel = stringResource(R.string.fs_continue),
            onConfirm = {
                showLocationRationale = false
                requestLocationPermission()
            },
            onDismiss = { showLocationRationale = false },
            dismissLabel = stringResource(R.string.fs_gps_not_now),
        )
    }
}

private val DATE_FMT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US).withZone(ZoneOffset.UTC)

@Composable
private fun NewSurveyContent(
    state: NewSurveyUiState,
    onLocationChange: (String) -> Unit,
    onCanopyChange: (String) -> Unit,
    onVegetationChange: (VegetationType?) -> Unit,
    onSoilChange: (String) -> Unit,
    onExposureChange: (ExposureCondition) -> Unit,
    onStandingWaterChange: (Boolean) -> Unit,
    onErosionRiskChange: (Boolean) -> Unit,
    onDateSelected: (Long?) -> Unit,
    onTimeSelected: (Int?, Int?) -> Unit,
    onGpsChange: (String) -> Unit,
    onLocationAction: () -> Unit,
    onNotesChange: (String) -> Unit,
    onPhotoBytesPicked: (ByteArray) -> Unit,
    onPhotoPickFailed: () -> Unit,
    onPhotoRemoved: () -> Unit,
    onPhotoLaunchFailed: () -> Unit,
    onCameraPermissionDenied: () -> Unit,
    onSaveDraft: () -> Unit,
    onQueueSync: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = Theme.spacing
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // A save snapshots the form in the VM; editing mid-save would be
    // silently discarded when the success navigation fires. Freeze the
    // whole form for the flight (buttons already disable on this flag).
    val formEnabled = !state.isSaving

    if (state.isLoadingExisting) {
        LoadingState(modifier = modifier)
        return
    }

    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = modifier.fillMaxSize(),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(spacing.md),
            modifier = Modifier
                .widthIn(max = spacing.contentMaxWidth)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.pageMargin, vertical = spacing.sm)
                .padding(bottom = spacing.xl),
        ) {
            Text(
                text = stringResource(R.string.fs_new_subtitle),
                role = TextRole.HEADLINE_MEDIUM,
            )

            // --- Card 1: Site & Ecological Metrics ---
            SectionCard(titleRes = R.string.fs_section_site) {
                FormField(
                    label = stringResource(R.string.fs_field_location),
                    enabled = formEnabled,
                    helperText = if (state.locationError) {
                        stringResource(R.string.fs_error_location_required)
                    } else {
                        stringResource(R.string.fs_field_location_hint)
                    },
                    isError = state.locationError,
                ) {
                    TextField(
                        value = state.locationName,
                        onValueChange = onLocationChange,
                        enabled = formEnabled,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("survey_location_input"),
                        placeholder = stringResource(R.string.fs_field_location_placeholder),
                        placeholderInk3 = true,
                        isError = state.locationError,
                        imeAction = ImeAction.NEXT,
                    )
                }

                FormField(
                    label = stringResource(R.string.fs_field_canopy),
                    enabled = formEnabled,
                    helperText = if (state.canopyError) {
                        stringResource(R.string.fs_error_number)
                    } else {
                        stringResource(R.string.fs_field_canopy_hint)
                    },
                    isError = state.canopyError,
                ) {
                    DecimalField(
                        value = state.canopyCover,
                        onValueChange = onCanopyChange,
                        enabled = formEnabled,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("canopy_cover_input"),
                        isError = state.canopyError,
                    )
                }
                FormField(
                    label = stringResource(R.string.fs_field_vegetation),
                    enabled = formEnabled,
                    helperText = stringResource(R.string.fs_field_vegetation_hint),
                    isError = state.vegetationError,
                ) {
                    ExposedDropdownMenu(
                        options = VegetationType.entries.map { type ->
                            stringResource(
                                when (type) {
                                    VegetationType.DECIDUOUS_BROADLEAF -> R.string.fs_veg_deciduous
                                    VegetationType.CONIFER_EVERGREEN -> R.string.fs_veg_conifer
                                    VegetationType.RIPARIAN_WOODLAND -> R.string.fs_veg_riparian
                                    VegetationType.URBAN_MATRIX_CANOPY -> R.string.fs_veg_urban
                                },
                            )
                        },
                        selectedIndex = VegetationType.entries.indexOf(state.vegetationType),
                        onSelect = { index ->
                            // -1 is the dropdown clear (×) sentinel.
                            onVegetationChange(VegetationType.entries.getOrNull(index))
                        },
                        enabled = formEnabled,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vegetation_dropdown"),
                    )
                }

                FormField(
                    label = stringResource(R.string.fs_field_soil),
                    enabled = formEnabled,
                    helperText = if (state.soilError) {
                        stringResource(R.string.fs_error_number)
                    } else {
                        stringResource(R.string.fs_field_soil_hint)
                    },
                    isError = state.soilError,
                ) {
                    DecimalField(
                        value = state.soilMoisture,
                        onValueChange = onSoilChange,
                        enabled = formEnabled,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("soil_moisture_input"),
                        isError = state.soilError,
                    )
                }
            }

            // --- Card 2: Conditions & Flags ---
            SectionCard(titleRes = null) {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    Text(
                        text = stringResource(R.string.fs_field_exposure),
                        role = TextRole.LABEL_MEDIUM,
                    )
                    RadioTileOption(
                        label = stringResource(R.string.fs_exposure_full_sun),
                        selected = state.exposure == ExposureCondition.FULL_SUN,
                        onClick = { onExposureChange(ExposureCondition.FULL_SUN) },
                        enabled = formEnabled,
                    )
                    RadioTileOption(
                        label = stringResource(R.string.fs_exposure_partial),
                        selected = state.exposure == ExposureCondition.PARTIAL_SHADING,
                        onClick = { onExposureChange(ExposureCondition.PARTIAL_SHADING) },
                        enabled = formEnabled,
                    )
                    RadioTileOption(
                        label = stringResource(R.string.fs_exposure_dense),
                        selected = state.exposure == ExposureCondition.DENSE_CANOPY,
                        onClick = { onExposureChange(ExposureCondition.DENSE_CANOPY) },
                        enabled = formEnabled,
                    )
                }
                if (state.exposureError) FieldErrorText(number = false)

                Divider()

                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    Text(
                        text = stringResource(R.string.fs_section_flags),
                        role = TextRole.LABEL_MEDIUM,
                    )
                    CheckboxTileOption(
                        label = stringResource(R.string.fs_flag_standing_water),
                        checked = state.standingWater,
                        onCheckedChange = onStandingWaterChange,
                        enabled = formEnabled,
                    )
                    CheckboxTileOption(
                        label = stringResource(R.string.fs_flag_erosion),
                        checked = state.erosionRisk,
                        onCheckedChange = onErosionRiskChange,
                        enabled = formEnabled,
                    )
                }
            }

            // --- Card 3: Timestamp & Location ---
            SectionCard(titleRes = R.string.fs_section_stamp) {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
                    DateField(
                        valueMillis = state.dateMillis,
                        onValueChange = onDateSelected,
                        enabled = formEnabled,
                        label = stringResource(R.string.fs_field_date),
                        placeholder = stringResource(R.string.fs_pick_date),
                        isError = state.dateTimeError,
                        formatValue = { millis ->
                            DATE_FMT.format(Instant.ofEpochMilli(millis))
                        },
                        confirmLabel = stringResource(R.string.fs_dialog_ok),
                        dismissLabel = stringResource(R.string.fs_dismiss),
                        testTag = "survey_date_field",
                        modifier = Modifier.weight(1f),
                    )
                    TimeField(
                        hour = state.hour,
                        minute = state.minute,
                        onTimeChange = onTimeSelected,
                        enabled = formEnabled,
                        label = stringResource(R.string.fs_field_time),
                        placeholder = stringResource(R.string.fs_pick_time),
                        isError = state.dateTimeError,
                        confirmLabel = stringResource(R.string.fs_dialog_ok),
                        dismissLabel = stringResource(R.string.fs_dismiss),
                        dialogTitle = stringResource(R.string.fs_time_dialog_title),
                        testTag = "survey_time_field",
                        modifier = Modifier.weight(1f),
                    )
                }
                if (state.dateTimeError) FieldErrorText(number = false)

                FormField(
                    label = stringResource(R.string.fs_field_gps),
                    enabled = formEnabled,
                    helperText = if (state.gpsError) {
                        stringResource(R.string.fs_error_gps)
                    } else {
                        stringResource(R.string.fs_gps_hint)
                    },
                    isError = state.gpsError,
                ) {
                    TextField(
                        value = state.gpsText,
                        onValueChange = onGpsChange,
                        enabled = formEnabled,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("survey_gps_input"),
                        tabularNums = true,
                        leadingIcon = Icons.Location,
                    )
                }
                GpsLocationCard(
                    location = state.location,
                    enabled = formEnabled,
                    onAction = onLocationAction,
                )
            }

            // --- Card 4: Media & Field Notes ---
            SectionCard(titleRes = R.string.fs_section_media) {
                FormField(
                    label = stringResource(R.string.fs_attach_title),
                    enabled = formEnabled && !state.isPhotoImporting,
                    optionalLabel = stringResource(R.string.fs_attach_optional),
                ) {
                    ImageField(
                        model = state.photoModel,
                        enabled = !state.isPhotoImporting && formEnabled,
                        onLaunchError = onPhotoLaunchFailed,
                        onCameraPermissionDenied = onCameraPermissionDenied,
                        onImagePicked = { picked ->
                            // Bytes are copied into private storage by the
                            // ViewModel immediately; the picker Uri/Bitmap
                            // themselves are never retained as state.
                            scope.launch {
                                val bytes = withContext(Dispatchers.IO) {
                                    when (picked) {
                                        is Bitmap -> picked.toJpegBytes()
                                        is Uri -> readUriBytesCapped(
                                            context.contentResolver,
                                            picked,
                                        )
                                        else -> null
                                    }
                                }
                                if (bytes != null) {
                                    onPhotoBytesPicked(bytes)
                                } else {
                                    onPhotoPickFailed()
                                }
                            }
                        },
                        onRemove = onPhotoRemoved,
                        emptyTitle = stringResource(R.string.fs_attach_hint),
                        emptySubtitle = stringResource(R.string.fs_attach_types),
                        attachedTitle = stringResource(R.string.fs_photo_attached_title),
                        attachedSubtitle = stringResource(R.string.fs_photo_attached_subtitle),
                        takePhotoLabel = stringResource(R.string.fs_take_photo),
                        chooseFileLabel = stringResource(R.string.fs_choose_file),
                        removeLabel = stringResource(R.string.fs_remove_photo_short),
                        previewContentDescription = stringResource(R.string.fs_photo_attached),
                    )
                }

                FormField(
                    label = stringResource(R.string.fs_field_notes),
                    enabled = formEnabled,
                    optionalLabel = stringResource(R.string.fs_attach_optional),
                    helperText = stringResource(R.string.fs_notes_hint),
                ) {
                    TextAreaField(
                        value = state.notes,
                        onValueChange = onNotesChange,
                        enabled = formEnabled,
                        maxLength = Survey.MAX_NOTES_LENGTH,
                        placeholder = stringResource(R.string.fs_notes_mock_placeholder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("technician_notes_input"),
                    )
                }
            }

            // --- Action bar (scrolls with the form, per stitch) ---
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.md),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = spacing.xs),
            ) {
                Button(
                    text = stringResource(R.string.fs_save_draft),
                    onClick = onSaveDraft,
                    variant = ButtonVariant.SURFACE,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("save_draft_button"),
                    enabled = !state.isSaving && !state.isPhotoImporting,
                )
                Button(
                    text = stringResource(R.string.fs_queue_sync),
                    onClick = onQueueSync,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("queue_sync_button"),
                    enabled = !state.isSaving && !state.isPhotoImporting,
                )
            }
        }
    }
}

@Composable
private fun GpsLocationCard(
    location: SurveyLocationState,
    enabled: Boolean,
    onAction: () -> Unit,
) {
    val permission = location.permission
    val permanentDenial = permission is PermissionState.Denied && !permission.canAskAgain
    val uiState: LocationUiState = when {
        location.isLocating -> LocationUiState.Loading
        permanentDenial -> LocationUiState.PermissionDenied
        location.error == SurveyLocationError.PROVIDER_OFF -> LocationUiState.ProviderOff
        permission is PermissionState.Denied -> LocationUiState.PermissionDenied
        location.error == SurveyLocationError.PERMISSION_DENIED -> LocationUiState.PermissionDenied
        location.fix != null -> LocationUiState.Available(
            coordinateText = formatCoordinates(location.fix.latitude, location.fix.longitude),
            accuracyText = location.fix.accuracyMeters?.takeIf { it.isFinite() && it >= 0f }
                ?.let { accuracy ->
                    stringResource(R.string.fs_gps_card_accuracy, accuracy.roundToInt())
                },
        )
        else -> LocationUiState.NoFix
    }
    val supportingText = when {
        location.isLocating -> stringResource(R.string.fs_gps_card_idle)
        permanentDenial -> stringResource(R.string.fs_gps_card_denied_permanent)
        location.error == SurveyLocationError.PROVIDER_OFF ->
            stringResource(R.string.fs_gps_card_provider_off)
        permission is PermissionState.Denied || location.error == SurveyLocationError.PERMISSION_DENIED ->
            stringResource(R.string.fs_gps_card_denied_retry)
        location.fix != null -> null
        location.error != null -> stringResource(R.string.fs_gps_card_retry_error)
        else -> stringResource(R.string.fs_gps_card_idle)
    }
    val actionLabel = when {
        permanentDenial || location.error == SurveyLocationError.PROVIDER_OFF ->
            stringResource(R.string.fs_gps_open_settings)
        location.fix != null -> stringResource(R.string.fs_gps_update)
        else -> stringResource(R.string.fs_gps_use_current)
    }
    LocationStatusCard(
        title = stringResource(R.string.fs_gps_card_title),
        state = uiState,
        supportingText = supportingText,
        iconContentDescription = null,
        primaryActionLabel = actionLabel,
        onPrimaryAction = onAction,
        actionsEnabled = enabled,
        modifier = Modifier.testTag("survey_location_card"),
    )
}

@Composable
private fun SectionCard(titleRes: Int?, content: @Composable ColumnScope.() -> Unit) {
    val spacing = Theme.spacing
    Card(
        variant = CardVariant.OUTLINED,
        shape = ShapeToken.LARGE,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(spacing.lg),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            if (titleRes != null) {
                Text(text = stringResource(titleRes), role = TextRole.TITLE_MEDIUM)
            }
            content()
        }
    }
}

private fun Bitmap.toJpegBytes(): ByteArray = ByteArrayOutputStream().use { out ->
    compress(Bitmap.CompressFormat.JPEG, 90, out)
    out.toByteArray()
}

/** Reads a picked Uri fully, refusing empty/oversized streams (25 MiB cap). */
private fun readUriBytesCapped(resolver: ContentResolver, uri: Uri): ByteArray? {
    val stream = resolver.openInputStream(uri) ?: return null
    return stream.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            total += read
            if (total > 25L * 1024 * 1024) return null
            out.write(buffer, 0, read)
        }
        out.toByteArray().takeIf { it.isNotEmpty() }
    }
}

@Composable
private fun FieldErrorText(number: Boolean) {
    Text(
        text = stringResource(
            if (number) R.string.fs_error_number else R.string.fs_error_required,
        ),
        role = TextRole.BODY_SMALL,
        color = TextColor.ERROR,
    )
}


@Preview(showBackground = true, widthDp = 390, heightDp = 900)
@Composable
private fun NewSurveyPreview() {
    Theme {
        NewSurveyContent(
            state = NewSurveyUiState(locationName = "Canopy Density Transect 4A"),
            onLocationChange = {},
            onCanopyChange = {},
            onVegetationChange = {},
            onSoilChange = {},
            onExposureChange = {},
            onStandingWaterChange = {},
            onErosionRiskChange = {},
            onDateSelected = {},
            onTimeSelected = { _, _ -> },
            onGpsChange = {},
            onLocationAction = {},
            onNotesChange = {},
            onPhotoBytesPicked = {},
            onPhotoPickFailed = {},
            onPhotoRemoved = {},
            onPhotoLaunchFailed = {},
            onCameraPermissionDenied = {},
            onSaveDraft = {},
            onQueueSync = {},
        )
    }
}
