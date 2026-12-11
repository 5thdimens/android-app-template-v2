package com.template.feature.media

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.template.core.foundation.result.AppResult
import com.template.core.foundation.result.Result
import com.template.core.notifications.DefaultNotificationCenter
import com.template.domain.media.model.MediaItem
import com.template.domain.media.model.StoredFile
import com.template.domain.media.port.MediaRepositoryPort
import com.template.domain.media.usecase.ImportPickedImageUseCase
import com.template.domain.media.usecase.ObserveMediaLibraryUseCase
import com.template.feature.media.home.MediaHomeScreen
import com.template.feature.media.home.MediaHomeViewModel
import com.template.uikit.theme.Theme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import java.io.InputStream

private class EmptyRepo : MediaRepositoryPort {
    override fun observeLibrary(): Flow<AppResult<List<MediaItem>>> =
        MutableStateFlow(Result.Success(emptyList()))

    override fun observeById(id: String): Flow<AppResult<MediaItem?>> =
        MutableStateFlow(Result.Success(null))

    override suspend fun getById(id: String): AppResult<MediaItem> = Result.Failure(
        com.template.core.foundation.error.AppError.Business(
            code = "ERR_MEDIA_NOT_FOUND",
            message = "missing",
            userFacingKey = "media_error_not_found",
        ),
    )

    override suspend fun registerCaptured(stored: StoredFile): AppResult<MediaItem> = error("unused")
    override suspend fun importPicked(
        openStream: suspend () -> InputStream?,
        mimeType: String?,
    ): AppResult<MediaItem> = error("unused")
    override suspend fun delete(id: String): AppResult<Unit> = error("unused")
    override suspend fun pruneLibrary(maxBytes: Long, maxCount: Int, sacredId: String?): AppResult<Unit> = Result.Success(Unit)
}

class MediaHomeScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun emptyLibrary_showsEmptyStateAndActions() {
        val repo = EmptyRepo()
        val viewModel = MediaHomeViewModel(
            ObserveMediaLibraryUseCase(repo),
            ImportPickedImageUseCase(repo),
            DefaultNotificationCenter(),
        )

        composeRule.setContent {
            Theme {
                MediaHomeScreen(
                    viewModel = viewModel,
                    onOpenCamera = {},
                    onOpenDetail = {},
                )
            }
        }

        composeRule.onNodeWithText("Your photos").assertIsDisplayed()
        composeRule.onNodeWithText("Take photo").assertIsDisplayed()
        composeRule.onNodeWithText("Pick image").assertIsDisplayed()
        composeRule.onNodeWithText("No photos yet").assertIsDisplayed()
    }
}
