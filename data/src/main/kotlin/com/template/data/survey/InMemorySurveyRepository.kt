package com.template.data.survey

import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.domain.survey.model.ExposureCondition
import com.template.domain.survey.model.Survey
import com.template.domain.survey.model.SurveyCategory
import com.template.domain.survey.model.SyncStatus
import com.template.domain.survey.model.VegetationType
import com.template.domain.survey.port.SurveyRepositoryPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.time.Instant

/**
 * In-memory [SurveyRepositoryPort] for the FieldSync MVP slice.
 *
 * There is no server/Room schema for surveys in this template yet, so the
 * single source of truth is a [MutableStateFlow] seeded by
 * [downloadTemplates] with the records shown in the Stitch designs
 * (Surveys list + Submission Detail). The port contract is the seam a
 * Room + outbox implementation plugs into later without feature changes.
 *
 * Thread-safety: StateFlow updates via `update` are atomic; reads never
 * block. Lists are always stored newest-first.
 */
class InMemorySurveyRepository : SurveyRepositoryPort {

    private val surveys = MutableStateFlow<List<Survey>>(emptyList())
    private val templatesDownloaded = MutableStateFlow(false)

    override fun observeSurveys(): Flow<AppResult<List<Survey>>> =
        surveys.map { Result.Success(it) }

    override fun observeSurveyById(id: String): Flow<AppResult<Survey?>> =
        surveys.map { list -> Result.Success(list.firstOrNull { it.id == id }) }

    override fun observeTemplatesDownloaded(): Flow<Boolean> = templatesDownloaded

    override suspend fun downloadTemplates(): AppResult<Unit> {
        if (!templatesDownloaded.value) {
            surveys.value = seedSurveys()
            templatesDownloaded.value = true
        }
        return Result.Success(Unit)
    }

    override suspend fun saveSurvey(survey: Survey): AppResult<Unit> {
        surveys.update { current ->
            val replaced = current.filterNot { it.id == survey.id } + survey
            replaced.sortedByDescending { it.collectedAt }
        }
        // Saving implies templates exist (the form is only reachable after
        // download), keep the gate consistent for direct port callers.
        templatesDownloaded.value = true
        return Result.Success(Unit)
    }

    override suspend fun deleteSurvey(id: String): AppResult<Unit> {
        surveys.update { current -> current.filterNot { it.id == id } }
        return Result.Success(Unit)
    }

    override suspend fun syncAllPending(): AppResult<Unit> {
        surveys.update { current ->
            current.map { survey ->
                if (survey.syncStatus == SyncStatus.PENDING) survey.copy(syncStatus = SyncStatus.SYNCED)
                else survey
            }
        }
        return Result.Success(Unit)
    }

    override suspend fun clearAllSurveys(): AppResult<Unit> {
        surveys.value = emptyList()
        templatesDownloaded.value = false
        return Result.Success(Unit)
    }

    companion object {
        /**
         * The five seed records from the stitch1 app's
         * `SurveyRepository.seedSectorTemplates`, newest first (verbatim
         * values: the first record is PENDING with a 12-tail for the
         * list pill, exactly as the source app seeds it).
         */
        fun seedSurveys(): List<Survey> = listOf(
            Survey(
                id = "sv-104",
                locationName = "Canopy Density Transect 4A",
                category = SurveyCategory.FLORA,
                sector = Survey.DEFAULT_SECTOR,
                collectedAt = Instant.parse("2026-12-09T14:22:00Z"),
                syncStatus = SyncStatus.PENDING,
                pendingCount = 12,
                metricSummary = "3.4ha",
                latitude = 45.5152,
                longitude = -122.6784,
                elevationM = 64.2,
                canopyCoverPct = 74.5,
                vegetationType = VegetationType.DECIDUOUS_BROADLEAF,
                soilMoisturePct = 28.0,
                exposure = ExposureCondition.PARTIAL_SHADING,
                standingWater = true,
                erosionRisk = false,
                speciesId = "Pseudotsuga menziesii",
                dbhCm = 48.2,
                collector = "Elena Vance",
                notes = "Canopy density reading taken at established sampling point B-4 " +
                    "under overcast skies. Specimen shows robust health with no visible " +
                    "signs of pathogen stress or drought damage in the lower branches.",
                observations = listOf(
                    "Sub-canopy light meter reading stable at 1,450 lux",
                    "Soil moisture probe registered 28% volumetric water content",
                    "Leaf litter sample bagged and tagged for lab analysis",
                ),
            ),
            Survey(
                id = "sv-103",
                locationName = "Soil Moisture Core #12",
                category = SurveyCategory.HYDROLOGY,
                sector = Survey.DEFAULT_SECTOR,
                collectedAt = Instant.parse("2026-12-09T11:05:00Z"),
                syncStatus = SyncStatus.SYNCED,
                metricSummary = "45.2% VWC",
                latitude = 45.5161,
                longitude = -122.6791,
                elevationM = 58.7,
                canopyCoverPct = 61.0,
                vegetationType = VegetationType.RIPARIAN_WOODLAND,
                soilMoisturePct = 45.2,
                exposure = ExposureCondition.PARTIAL_SHADING,
                standingWater = true,
                erosionRisk = true,
                speciesId = "Alnus rubra",
                dbhCm = 31.4,
                collector = "Elena Vance",
                notes = "Core sample extracted at 30cm depth along riparian terrace. " +
                    "Saturated clay-loam horizon with high organic matter content and " +
                    "minimal root compaction.",
                observations = listOf(
                    "Diffuse riparian light meter reading at 1,820 lux",
                    "Soil moisture probe registered 45.2% volumetric water content",
                    "Core cylinder #12 sealed for gravimetric lab calibration",
                ),
            ),
            Survey(
                id = "sv-102",
                locationName = "Avian Point Count Station 9",
                category = SurveyCategory.FAUNA,
                sector = Survey.DEFAULT_SECTOR,
                collectedAt = Instant.parse("2026-12-08T16:40:00Z"),
                syncStatus = SyncStatus.SYNCED,
                metricSummary = "15 spp",
                latitude = 45.5138,
                longitude = -122.6812,
                elevationM = 71.5,
                canopyCoverPct = 82.0,
                vegetationType = VegetationType.CONIFER_EVERGREEN,
                soilMoisturePct = 24.5,
                exposure = ExposureCondition.DENSE_CANOPY,
                standingWater = false,
                erosionRisk = false,
                speciesId = "Thuja plicata",
                dbhCm = 56.0,
                collector = "Elena Vance",
                notes = "Ten-minute acoustic and visual survey completed at Station 9 " +
                    "perimeter. Recorded 15 distinct passerine species with active " +
                    "foraging in mid-story crowns.",
                observations = listOf(
                    "Sub-canopy light meter reading at 920 lux",
                    "Surface duff probe registered 24.5% volumetric water content",
                    "Acoustic bio-logger SD card #09 backed up to field tablet",
                ),
            ),
            Survey(
                id = "sv-101",
                locationName = "Impervious Surface Audit 4B",
                category = SurveyCategory.URBAN_MATRIX,
                sector = Survey.DEFAULT_SECTOR,
                collectedAt = Instant.parse("2026-12-08T09:15:00Z"),
                syncStatus = SyncStatus.SYNCED,
                metricSummary = "18 records",
                latitude = 45.5180,
                longitude = -122.6750,
                elevationM = 49.1,
                canopyCoverPct = 38.5,
                vegetationType = VegetationType.URBAN_MATRIX_CANOPY,
                soilMoisturePct = 19.2,
                exposure = ExposureCondition.FULL_SUN,
                standingWater = false,
                erosionRisk = false,
                speciesId = "Acer macrophyllum",
                dbhCm = 39.8,
                collector = "Elena Vance",
                notes = "Mapped 18 street-tree basin polygons and permeable paver strips " +
                    "along Sector 4B corridor. Stormwater bioswales are clear of sediment " +
                    "blockage.",
                observations = listOf(
                    "Open-sky pyranometer reading at 4,210 lux",
                    "Bioswale inlet probe registered 19.2% volumetric water content",
                    "Runoff turbidity vial #4B tagged for municipal audit",
                ),
            ),
            Survey(
                id = "sv-100",
                locationName = "Canopy Density Transect 3B",
                category = SurveyCategory.FLORA,
                sector = "Grid Sector 4, Phase 1",
                collectedAt = Instant.parse("2026-12-07T13:50:00Z"),
                syncStatus = SyncStatus.SYNCED,
                metricSummary = "2.8ha",
                latitude = 45.5119,
                longitude = -122.6835,
                elevationM = 68.9,
                canopyCoverPct = 79.0,
                vegetationType = VegetationType.DECIDUOUS_BROADLEAF,
                soilMoisturePct = 26.4,
                exposure = ExposureCondition.DENSE_CANOPY,
                standingWater = false,
                erosionRisk = false,
                speciesId = "Pseudotsuga menziesii",
                dbhCm = 51.6,
                collector = "Elena Vance",
                notes = "Phase 1 follow-up transect showing steady fern understory " +
                    "regeneration. Boundary stakes remain intact with zero windthrow " +
                    "disturbance.",
                observations = listOf(
                    "Sub-canopy light meter reading steady at 1,120 lux",
                    "Soil moisture probe registered 26.4% volumetric water content",
                    "Foliar chlorophyll swab #3B archived in cold pack",
                ),
            ),
        )

        /** Server-side total shown in the design header ("142 submissions"). */
        const val DESIGN_TOTAL_SUBMISSIONS: Int = 142

    }
}
