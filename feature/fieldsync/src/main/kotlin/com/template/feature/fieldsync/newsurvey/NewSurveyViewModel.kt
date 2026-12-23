package com.template.feature.fieldsync.newsurvey

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.Result
import com.template.domain.location.model.LocationFix
import com.template.domain.location.model.LocationRequest
import com.template.domain.location.usecase.GetCurrentLocationUseCase
import com.template.domain.location.usecase.ObserveLocationUpdatesUseCase
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.usecase.CheckPermissionUseCase
import com.template.domain.permission.usecase.RecordPermissionOutcomeUseCase
import com.template.domain.survey.model.ExposureCondition
import com.template.domain.survey.model.Survey
import com.template.domain.survey.model.SurveyCategory
import com.template.domain.survey.model.SyncStatus
import com.template.domain.survey.model.VegetationType
import com.template.domain.survey.usecase.DeleteSurveyPhotoUseCase
import com.template.domain.survey.usecase.ImportSurveyPhotoUseCase
import com.template.domain.survey.usecase.ObserveSurveyByIdUseCase
import com.template.core.notifications.NotificationCenter
import com.template.core.notifications.NotificationSeverity
import com.template.core.notifications.UiText
import com.template.domain.survey.usecase.SaveSurveyUseCase
import com.template.feature.fieldsync.R
import com.template.feature.fieldsync.common.formatCoordinates
import com.template.feature.fieldsync.common.surveyErrorKeyToUiText
import com.template.feature.fieldsync.common.toSurveyUiText
import com.template.feature.fieldsync.common.formatDecimal
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/** Typed failure categories for the optional current-location autofill. */
enum class SurveyLocationError {
    PERMISSION_DENIED,
    PROVIDER_OFF,
    NO_FIX,
    TIMEOUT,
    UNAVAILABLE,
}

/**
 * Optional GPS autofill state. Kept separate from the editable GPS text
 * field so a failed or slow fix never clobbers what the user typed.
 */
data class SurveyLocationState(
    val permission: PermissionState = PermissionState.NotDetermined,
    val permissionResolved: Boolean = false,
    val isLocating: Boolean = false,
    val fix: LocationFix? = null,
    val error: SurveyLocationError? = null,
)

data class NewSurveyUiState(
    val isLoadingExisting: Boolean = false,
    // Stitch New Survey mock defaults (the form opens prefilled).
    val locationName: String = "",
    val canopyCover: String = "75",
    val vegetationType: VegetationType? = VegetationType.DECIDUOUS_BROADLEAF,
    val soilMoisture: String = "24.5",
    val exposure: ExposureCondition? = ExposureCondition.FULL_SUN,
    val standingWater: Boolean = true,
    val erosionRisk: Boolean = false,
    /** UTC epoch millis at midnight of the collection date. */
    val dateMillis: Long? = DEFAULT_DATE_MILLIS,
    val hour: Int? = 14,
    val minute: Int? = 32,
    /** Free-text GPS field, stitch format ("37.7749 N, 122.4194 W"). */
    val gpsText: String = DEFAULT_GPS_TEXT,
    val notes: String = "",
    /** Private-store ref of the imported photo (null = none attached). */
    val photoRef: String? = null,
    /** Preview model for [photoRef] (private [java.io.File]); VM-held so it survives rotation. */
    val photoModel: Any? = null,
    val isPhotoImporting: Boolean = false,
    /** True once a save was attempted: drives inline required-field errors. */
    val showErrors: Boolean = false,
    val isSaving: Boolean = false,
    val savedSurveyId: String? = null,
    /** Optional "use current location" autofill state for the GPS field. */
    val location: SurveyLocationState = SurveyLocationState(),
) {
    val canopyError: Boolean
        get() = showErrors && parsePercent(canopyCover) == null

    val soilError: Boolean
        get() = showErrors && parsePercent(soilMoisture) == null

    val locationError: Boolean
        get() = showErrors && locationName.isBlank()

    val vegetationError: Boolean
        get() = showErrors && vegetationType == null

    val exposureError: Boolean
        get() = showErrors && exposure == null

    val dateTimeError: Boolean
        get() = showErrors && (dateMillis == null || hour == null || minute == null)

    /** Non-blank GPS text must parse; blank stays allowed (optional fix). */
    val gpsError: Boolean
        get() = showErrors && gpsText.isNotBlank() && parseGps(gpsText) == null

    val notesLength: Int get() = notes.length

    companion object {
        /** 2026-12-09 (stitch form default collection date) at UTC midnight. */
        val DEFAULT_DATE_MILLIS: Long = java.time.Instant.parse("2026-12-09T00:00:00Z").toEpochMilli()

        const val DEFAULT_GPS_TEXT: String = "37.7749 N, 122.4194 W"

        /** Locale-tolerant percent parse: "74.5", "74,5", "74.5 %", 0..100. */
        fun parsePercent(raw: String): Double? {
            val value = raw.trim().removeSuffix("%").trim()
                .replace(',', '.').toDoubleOrNull() ?: return null
            return value.takeIf { it in 0.0..100.0 }
        }

        /**
         * Parses the stitch GPS text ("37.7749 N, 122.4194 W" or signed
         * decimals "37.7749, -122.4194") into latitude/longitude degrees.
         * Returns null when either coordinate cannot be parsed.
         */
        fun parseGps(text: String): Pair<Double, Double>? {
            val parts = text.split(",").map { it.trim() }
            if (parts.size != 2) return null
            val lat = parseCoordinate(parts[0]) ?: return null
            val lng = parseCoordinate(parts[1]) ?: return null
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
            return lat to lng
        }

        private fun parseCoordinate(token: String): Double? {
            val trimmed = token.trim()
            if (trimmed.isEmpty()) return null
            val hemisphere = trimmed.lastOrNull()?.uppercaseChar()
            val numeric = if (hemisphere in listOf('N', 'S', 'E', 'W')) {
                trimmed.dropLast(1).trim()
            } else {
                trimmed
            }
            val value = numeric.replace(',', '.').toDoubleOrNull() ?: return null
            return if (hemisphere in listOf('N', 'S', 'E', 'W')) {
                val magnitude = kotlin.math.abs(value)
                if (hemisphere == 'S' || hemisphere == 'W') -magnitude else magnitude
            } else {
                value
            }
        }
    }
}

/**
 * New/Edit survey form (UDF). Owns only form state + validation; GPS is
 * the stitch free-text coordinate field, parsed on save.
 */
class NewSurveyViewModel(
    private val surveyId: String,
    private val observeSurveyById: ObserveSurveyByIdUseCase,
    private val saveSurvey: SaveSurveyUseCase,
    private val importSurveyPhoto: ImportSurveyPhotoUseCase,
    private val deleteSurveyPhoto: DeleteSurveyPhotoUseCase,
    private val notifier: NotificationCenter,
    private val checkPermission: CheckPermissionUseCase,
    private val recordPermissionOutcome: RecordPermissionOutcomeUseCase,
    private val getCurrentLocation: GetCurrentLocationUseCase,
    private val observeLocationUpdates: ObserveLocationUpdatesUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(NewSurveyUiState())
    val state: StateFlow<NewSurveyUiState> = _state.asStateFlow()

    private var saveInFlight = false
    private var existingPopulated = false
    private var existing: Survey? = null
    private var locationRefreshInFlight = false

    init {
        if (surveyId.isNotBlank()) {
            _state.update { it.copy(isLoadingExisting = true) }
            viewModelScope.launch {
                observeSurveyById(surveyId).collect { result ->
                    val loaded = (result as? Result.Success)?.value
                    if (loaded != null && !existingPopulated) {
                        existingPopulated = true
                        existing = loaded
                        _state.update { it.copy(isLoadingExisting = false) }
                        populateFrom(loaded)
                    }
                }
            }
        }
        onScreenResumed()
    }

    /**
     * Refreshes location permission + provider state. Call on resume:
     * the user may have granted permission or enabled location services
     * in system Settings while the form was stopped.
     */
    fun onScreenResumed() {
        if (locationRefreshInFlight) return
        locationRefreshInFlight = true
        viewModelScope.launch {
            try {
                val permission = (checkPermission(AppPermission.LOCATION_FINE) as? Result.Success)?.value
                val providerEnabled = if (permission is PermissionState.Granted) {
                    getCurrentLocation.isEnabled()
                } else {
                    null
                }
                _state.update { state ->
                    val resolvedError = when {
                        permission == null -> state.location.error
                        permission is PermissionState.Denied && !permission.canAskAgain ->
                            SurveyLocationError.PERMISSION_DENIED
                        permission is PermissionState.Granted && providerEnabled == false ->
                            SurveyLocationError.PROVIDER_OFF
                        permission is PermissionState.Granted && providerEnabled == true -> null
                        else -> null
                    }
                    state.copy(
                        location = state.location.copy(
                            permission = permission ?: state.location.permission,
                            permissionResolved = true,
                            error = if (state.location.isLocating) state.location.error else resolvedError,
                        ),
                    )
                }
            } finally {
                locationRefreshInFlight = false
            }
        }
    }

    /** Result of the system location permission dialog. */
    fun onLocationPermissionResult(granted: Boolean) {
        viewModelScope.launch {
            when (val result = recordPermissionOutcome(AppPermission.LOCATION_FINE, granted)) {
                is Result.Success -> {
                    _state.update { state ->
                        state.copy(
                            location = state.location.copy(
                                permission = result.value,
                                permissionResolved = true,
                                error = if (granted) null else SurveyLocationError.PERMISSION_DENIED,
                            ),
                        )
                    }
                    if (granted) {
                        fetchCurrentLocation()
                    } else {
                        showError("location_error_permission_denied")
                    }
                }
                is Result.Failure -> {
                    _state.update { state ->
                        state.copy(
                            location = state.location.copy(
                                permissionResolved = true,
                                error = SurveyLocationError.PERMISSION_DENIED,
                            ),
                        )
                    }
                    showError("location_error_permission_denied")
                }
            }
        }
    }

    /**
     * Fetches a one-shot high-accuracy fix and fills the editable GPS field
     * with the same hemisphere/decimal format the parser understands.
     * Double taps are ignored while a request is in flight; failures keep
     * whatever the user already typed.
     */
    fun fetchCurrentLocation() {
        if (_state.value.location.isLocating) return
        _state.update { state ->
            state.copy(
                location = state.location.copy(
                    isLocating = true,
                    error = null,
                ),
            )
        }
        viewModelScope.launch {
            when (val result = getCurrentLocation(LocationRequest.HIGH_ACCURACY)) {
                is Result.Success -> {
                    val fix = result.value
                    _state.update { state ->
                        state.copy(
                            gpsText = formatCoordinates(fix.latitude, fix.longitude),
                            location = state.location.copy(
                                permission = PermissionState.Granted,
                                permissionResolved = true,
                                isLocating = false,
                                fix = fix,
                                error = null,
                            ),
                        )
                    }
                }
                is Result.Failure -> {
                    val kind = locationErrorKind(result.error)
                    _state.update { state ->
                        state.copy(
                            location = state.location.copy(
                                isLocating = false,
                                error = kind,
                                permission = if (kind == SurveyLocationError.PERMISSION_DENIED) {
                                    PermissionState.Denied(canAskAgain = true)
                                } else {
                                    state.location.permission
                                },
                            ),
                        )
                    }
                    showError(locationErrorKey(kind))
                }
            }
        }
    }

    /** Deep-links to system location settings (provider off recovery). */
    fun openLocationSettings() {
        observeLocationUpdates.openLocationSettings()
    }

    private fun locationErrorKind(error: AppError): SurveyLocationError = when {
        error is AppError.Business && error.userFacingKey == "location_error_permission_denied" ->
            SurveyLocationError.PERMISSION_DENIED
        error is AppError.Business && error.userFacingKey == "location_error_provider_off" ->
            SurveyLocationError.PROVIDER_OFF
        error is AppError.Network && error.code == "ERR_LOCATION_TIMEOUT" ->
            SurveyLocationError.TIMEOUT
        else -> SurveyLocationError.UNAVAILABLE
    }

    private fun locationErrorKey(kind: SurveyLocationError): String = when (kind) {
        SurveyLocationError.PERMISSION_DENIED -> "location_error_permission_denied"
        SurveyLocationError.PROVIDER_OFF -> "location_error_provider_off"
        SurveyLocationError.TIMEOUT -> "location_error_timeout"
        SurveyLocationError.NO_FIX, SurveyLocationError.UNAVAILABLE -> "location_error_no_fix"
    }

    fun onLocationChange(value: String) {
        _state.update { it.copy(locationName = value) }
    }

    fun onCanopyChange(value: String) {
        _state.update { it.copy(canopyCover = value) }
    }

    fun onVegetationChange(value: VegetationType?) {
        _state.update { it.copy(vegetationType = value) }
    }

    fun onSoilChange(value: String) {
        _state.update { it.copy(soilMoisture = value) }
    }

    fun onExposureChange(value: ExposureCondition) {
        _state.update { it.copy(exposure = value) }
    }

    fun onStandingWaterChange(value: Boolean) {
        _state.update { it.copy(standingWater = value) }
    }

    fun onErosionRiskChange(value: Boolean) {
        _state.update { it.copy(erosionRisk = value) }
    }

    fun onDateSelected(millis: Long?) {
        // Null is a real clear (DateField clear glyph / picker clear).
        _state.update { it.copy(dateMillis = millis) }
    }

    // Nullable pair: (null, null) is the TimeField clear (×) action.
    fun onTimeSelected(hour: Int?, minute: Int?) {
        _state.update { it.copy(hour = hour, minute = minute) }
    }

    fun onGpsChange(value: String) {
        _state.update { it.copy(gpsText = value) }
    }

    fun onNotesChange(value: String) {
        _state.update { it.copy(notes = value.take(Survey.MAX_NOTES_LENGTH)) }
    }

    /**
     * Imports already-read photo bytes into private storage. The picker
     * Uri is never retained: the screen resolves it to bytes first, the
     * file store validates/caps, and only the private ref is kept. A
     * replaced photo's previous file is deleted after a successful import.
     */
    fun onPhotoBytesPicked(bytes: ByteArray) {
        if (bytes.isEmpty() || _state.value.isPhotoImporting) return
        _state.update { it.copy(isPhotoImporting = true) }
        viewModelScope.launch {
            when (val result = importSurveyPhoto(java.io.ByteArrayInputStream(bytes), "image/jpeg")) {
                is Result.Success -> {
                    val stored = result.value
                    val previousRef = _state.value.photoRef
                    _state.update {
                        it.copy(
                            isPhotoImporting = false,
                            photoRef = stored.ref,
                            photoModel = java.io.File(stored.ref),
                        )
                    }
                    if (previousRef != null && previousRef != stored.ref) {
                        deleteSurveyPhoto(previousRef)
                    }
                }
                is Result.Failure -> {
                    _state.update { it.copy(isPhotoImporting = false) }
                    showError("survey_error_photo_failed")
                }
            }
        }
    }

    /** Removes the attached photo (state cleared immediately, file deleted). */
    fun onPhotoRemoved() {
        val ref = _state.value.photoRef ?: return
        _state.update { it.copy(photoRef = null, photoModel = null) }
        viewModelScope.launch {
            if (deleteSurveyPhoto(ref) is Result.Failure) {
                showError("survey_error_photo_failed")
            }
        }
    }

    /** Picked bytes could not be read (oversized/unreadable stream). */
    fun onPhotoPickFailed() {
        showError("survey_error_photo_failed")
    }

    /** Picker/camera could not start (no activity): surface it, don't swallow. */
    fun onPhotoLaunchFailed() {
        showError("survey_error_photo_launch")
    }

    fun onSaveDraft() = save(queueSync = false)

    fun onQueueSync() = save(queueSync = true)

    private fun showError(key: String) {
        notifier.snackbar(
            surveyErrorKeyToUiText(key),
            severity = NotificationSeverity.ERROR,
        )
    }

    private fun gpsTextFor(survey: Survey): String {
        val lat = survey.latitude
        val lng = survey.longitude
        return if (lat != null && lng != null) formatCoordinates(lat, lng) else ""
    }

    private fun populateFrom(survey: Survey) {
        val dateTime = survey.collectedAt.atOffset(ZoneOffset.UTC)
        _state.update {
            it.copy(
                locationName = survey.locationName,
                canopyCover = survey.canopyCoverPct?.let { formatDecimal(it) } ?: "",
                vegetationType = survey.vegetationType,
                soilMoisture = survey.soilMoisturePct?.let { formatDecimal(it) } ?: "",
                exposure = survey.exposure,
                standingWater = survey.standingWater,
                erosionRisk = survey.erosionRisk,
                dateMillis = dateTime.toLocalDate()
                    .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
                hour = dateTime.hour,
                minute = dateTime.minute,
                gpsText = gpsTextFor(survey),
                notes = survey.notes,
                photoRef = survey.photoRef,
                photoModel = survey.photoRef?.let { java.io.File(it) },
            )
        }
    }

    private fun save(queueSync: Boolean) {
        if (saveInFlight || _state.value.isSaving) return
        val current = _state.value.copy(showErrors = true)
        _state.value = current
        val canopy = NewSurveyUiState.parsePercent(current.canopyCover)
        val soil = NewSurveyUiState.parsePercent(current.soilMoisture)
        val gpsInvalid = current.gpsText.isNotBlank() && NewSurveyUiState.parseGps(current.gpsText) == null
        if (
            current.locationName.isBlank() || canopy == null || soil == null ||
            current.vegetationType == null || current.exposure == null ||
            current.dateMillis == null || current.hour == null || current.minute == null ||
            gpsInvalid || current.isPhotoImporting
        ) {
            showError(
                when {
                    current.locationName.isBlank() -> "survey_error_location"
                    gpsInvalid -> "survey_error_gps"
                    else -> "survey_error_validation"
                },
            )
            return
        }
        val survey = buildSurvey(current, canopy, soil, queueSync)
        saveInFlight = true
        viewModelScope.launch {
            try {
                _state.update { it.copy(isSaving = true) }
                when (val result = saveSurvey(survey)) {
                    is Result.Success -> {
                        // Toast first: it renders on the list screen after
                        // the savedSurveyId effect navigates there.
                        notifier.toast(
                            UiText.Res(R.string.fs_saved_toast),
                            severity = NotificationSeverity.SUCCESS,
                        )
                        _state.update {
                            it.copy(isSaving = false, savedSurveyId = survey.id)
                        }
                    }
                    is Result.Failure -> {
                        _state.update { it.copy(isSaving = false) }
                        notifier.snackbar(
                            result.error.toSurveyUiText(),
                            severity = NotificationSeverity.ERROR,
                        )
                    }
                }
            } finally {
                saveInFlight = false
            }
        }
    }

    private fun buildSurvey(
        form: NewSurveyUiState,
        canopy: Double,
        soil: Double,
        queueSync: Boolean,
    ): Survey {
        val date = Instant.ofEpochMilli(form.dateMillis!!)
            .atOffset(ZoneOffset.UTC).toLocalDate()
        val collectedAt = date.atTime(form.hour!!, form.minute!!)
            .toInstant(ZoneOffset.UTC)
        val vegetation = form.vegetationType!!
        val (latitude, longitude) = NewSurveyUiState.parseGps(form.gpsText) ?: (null to null)
        return Survey(
            id = existing?.id ?: ("sv-" + UUID.randomUUID().toString().take(8)),
            locationName = form.locationName.trim(),
            category = when (vegetation) {
                VegetationType.RIPARIAN_WOODLAND -> SurveyCategory.HYDROLOGY
                VegetationType.URBAN_MATRIX_CANOPY -> SurveyCategory.URBAN_MATRIX
                else -> SurveyCategory.FLORA
            },
            sector = existing?.sector ?: Survey.DEFAULT_SECTOR,
            collectedAt = collectedAt,
            syncStatus = if (queueSync) SyncStatus.PENDING else SyncStatus.DRAFT,
            pendingCount = 1,
            metricSummary = "${form.soilMoisture.trim()} VWC",
            latitude = latitude,
            longitude = longitude,
            elevationM = existing?.elevationM ?: 64.2,
            canopyCoverPct = canopy,
            vegetationType = vegetation,
            soilMoisturePct = soil,
            exposure = form.exposure,
            standingWater = form.standingWater,
            erosionRisk = form.erosionRisk,
            speciesId = existing?.speciesId ?: when (vegetation) {
                VegetationType.CONIFER_EVERGREEN -> "Pseudotsuga menziesii"
                VegetationType.RIPARIAN_WOODLAND -> "Alnus rubra"
                VegetationType.URBAN_MATRIX_CANOPY -> "Acer macrophyllum"
                VegetationType.DECIDUOUS_BROADLEAF -> "Quercus garryana"
            },
            dbhCm = existing?.dbhCm ?: 42.0,
            collector = existing?.collector ?: "Elena Vance",
            notes = form.notes.trim(),
            observations = existing?.observations ?: listOf(
                "Sub-canopy light meter reading stable at 1,450 lux",
                "Soil moisture probe registered ${form.soilMoisture.trim()} volumetric water content",
                if (form.standingWater) {
                    "Standing water indicator logged; sample vial tagged for lab check"
                } else {
                    "Field log archived under standard Grid Sector 4 protocol"
                },
            ),
            photoLabel = existing?.photoLabel?.takeIf { form.photoRef == existing?.photoRef },
            photoRef = form.photoRef,
        )
    }

}
