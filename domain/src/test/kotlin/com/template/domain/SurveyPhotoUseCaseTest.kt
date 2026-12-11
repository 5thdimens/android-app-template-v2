package com.template.domain

import com.template.core.foundation.result.Result
import com.template.domain.survey.usecase.DeleteSurveyPhotoUseCase
import com.template.domain.survey.usecase.ImportSurveyPhotoUseCase
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class SurveyPhotoUseCaseTest {

    @Test
    fun import_delegates_to_survey_store_and_returns_ref() = runTest {
        val fake = FakeFileStorePort()
        val useCase = ImportSurveyPhotoUseCase(fake)

        val result = useCase(ByteArrayInputStream(byteArrayOf(1, 2, 3)), "image/jpeg")

        assertTrue(result is Result.Success)
        val stored = (result as Result.Success).value
        assertTrue(stored.ref.isNotBlank())
        assertEquals("image/jpeg", stored.mimeType)
    }

    @Test
    fun delete_records_ref_and_blank_is_noop_success() = runTest {
        val fake = FakeFileStorePort()
        val useCase = DeleteSurveyPhotoUseCase(fake)

        assertTrue(useCase("") is Result.Success)
        assertTrue(fake.deletedRefs.isEmpty())

        assertTrue(useCase("/data/files/survey/img_1.jpg") is Result.Success)
        assertEquals(listOf("/data/files/survey/img_1.jpg"), fake.deletedRefs)
    }
}
