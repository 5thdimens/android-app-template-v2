package com.template.domain.survey.model

import java.time.Instant

/** Ecological category of a survey (Breeze/FieldSync list filters + tiles). */
enum class SurveyCategory {
    FLORA, HYDROLOGY, FAUNA, URBAN_MATRIX,
}

/** Offline sync lifecycle of a survey record. */
enum class SyncStatus {
    /** Acknowledged by the (future) server. */
    SYNCED,

    /** Queued for transmission ("Queue Sync" in the form). */
    PENDING,

    /** Saved locally as a draft, not yet queued. */
    DRAFT,
}

/** Primary vegetation classification (New Survey form radio list). */
enum class VegetationType {
    DECIDUOUS_BROADLEAF, CONIFER_EVERGREEN, RIPARIAN_WOODLAND, URBAN_MATRIX_CANOPY,
}

/** Light exposure condition (New Survey form radio list). */
enum class ExposureCondition {
    FULL_SUN, PARTIAL_SHADING, DENSE_CANOPY,
}

/**
 * One ecological field survey submission (FieldSync, Stitch project
 * 9404398787114819956). Pure domain model — no Android/UI types; category
 * and enum labels are localised by the feature layer.
 *
 * Invariants mirror [com.template.domain.media.model.MediaItem]: identity
 * and required text must be non-blank and unpadded so corrupt stored rows
 * can be quarantined by callers instead of reaching the UI.
 */
data class Survey(
    val id: String,
    val locationName: String,
    val category: SurveyCategory,
    /** e.g. "Grid Sector 4, Phase 2". */
    val sector: String,
    val collectedAt: Instant,
    val syncStatus: SyncStatus,
    /** Short metric tail shown in list rows, e.g. "3.4ha", "45.2% VWC", "15 spp". */
    val metricSummary: String,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val elevationM: Double? = null,
    val canopyCoverPct: Double? = null,
    val vegetationType: VegetationType? = null,
    val soilMoisturePct: Double? = null,
    val exposure: ExposureCondition? = null,
    val standingWater: Boolean = false,
    val erosionRisk: Boolean = false,
    val speciesId: String? = null,
    val dbhCm: Double? = null,
    val collector: String? = null,
    val notes: String = "",
    /** Bullet observations shown on the detail screen. */
    val observations: List<String> = emptyList(),
    /** Queued-submission tail shown on the pending pill (e.g. "12 pending"). */
    val pendingCount: Int = 0,
    /** Opaque attachment reference/display label (never a raw file path contract). */
    val photoLabel: String? = null,
    /**
     * Private-store reference of the attached site photo (an internal
     * `filesDir` path owned by the file store; never a `content://` Uri
     * and never user-accessible). Null when no photo is attached.
     */
    val photoRef: String? = null,
    /** Whether the detail screen shows the site hero photo header. */
    val hasHeroPhoto: Boolean = false,
) {
    init {
        require(id.isNotBlank() && id.trim() == id) { "Survey id must not be blank or padded" }
        require(locationName.isNotBlank() && locationName.trim() == locationName) {
            "Survey locationName must not be blank or padded"
        }
        require(sector.isNotBlank() && sector.trim() == sector) {
            "Survey sector must not be blank or padded"
        }
        require(metricSummary.isNotBlank() && metricSummary.trim() == metricSummary) {
            "Survey metricSummary must not be blank or padded"
        }
        require(!collectedAt.isBefore(Instant.EPOCH)) { "Survey collectedAt must not precede the epoch" }
        require(latitude == null || latitude in -90.0..90.0) { "Survey latitude out of range: $latitude" }
        require(longitude == null || longitude in -180.0..180.0) { "Survey longitude out of range: $longitude" }
        require(canopyCoverPct == null || canopyCoverPct in 0.0..100.0) {
            "Survey canopyCoverPct out of range: $canopyCoverPct"
        }
        require(soilMoisturePct == null || soilMoisturePct in 0.0..100.0) {
            "Survey soilMoisturePct out of range: $soilMoisturePct"
        }
        // Elevation may be negative (below sea level) but never non-finite
        // ("NaN" parses as a Double from text input); DBH is a diameter.
        require(elevationM == null || elevationM.isFinite()) {
            "Survey elevationM must be finite: $elevationM"
        }
        require(dbhCm == null || (dbhCm.isFinite() && dbhCm >= 0.0)) {
            "Survey dbhCm must be finite and non-negative: $dbhCm"
        }
        require(notes.length <= MAX_NOTES_LENGTH) { "Survey notes exceed $MAX_NOTES_LENGTH chars" }
        require(pendingCount >= 0) { "Survey pendingCount must not be negative: $pendingCount" }
        require(photoRef == null || (photoRef.isNotBlank() && photoRef.trim() == photoRef)) {
            "Survey photoRef must not be blank or padded"
        }
        require(observations.all { it.isNotBlank() && it.trim() == it }) {
            "Survey observations must not be blank or padded"
        }
    }

    companion object {
        /** Matches the New Survey form counter (48/280 in the design). */
        const val MAX_NOTES_LENGTH: Int = 280

        /** Sector all seeded/created FieldSync records belong to (design copy). */
        const val DEFAULT_SECTOR: String = "Grid Sector 4, Phase 2"
    }
}
