package com.template.feature.media.common

import com.template.core.foundation.error.AppError
import com.template.core.notifications.UiText
import com.template.domain.media.port.FileStorePort
import com.template.feature.media.R
import org.junit.Assert.assertEquals
import org.junit.Test

class ErrorMessagesTest {

    @Test
    fun storageFull_hasDedicatedCopy_notTheGenericFileFailure() {
        val error = AppError.System(
            code = FileStorePort.ERR_STORAGE_FULL,
            message = "No space left on device",
            subsystem = AppError.Subsystem.FILES,
        )

        assertEquals(UiText.Res(R.string.media_error_storage_full), error.toUiText())
    }

    @Test
    fun cameraBindFailures_eachCodeHasItsOwnCopy() {
        assertEquals(R.string.camera_no_usable_camera, cameraFailureMessageRes("ERR_CAMERA_UNAVAILABLE"))
        assertEquals(R.string.camera_in_use, cameraFailureMessageRes("ERR_CAMERA_IN_USE"))
        assertEquals(R.string.camera_bind_failed, cameraFailureMessageRes("ERR_CAMERA_BIND_FAILED"))
    }

    @Test
    fun cameraFailure_withoutCode_keepsTheGenericBanner() {
        assertEquals(R.string.camera_unavailable, cameraFailureMessageRes(null))
        assertEquals(R.string.camera_unavailable, cameraFailureMessageRes("ERR_SOMETHING_ELSE"))
    }
}
