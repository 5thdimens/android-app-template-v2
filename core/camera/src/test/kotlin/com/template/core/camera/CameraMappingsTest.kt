package com.template.core.camera

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import com.template.domain.camera.model.FlashMode
import com.template.domain.camera.model.LensFacing
import org.junit.Assert.assertEquals
import org.junit.Test

class CameraMappingsTest {

    @Test
    fun lens_mapping() {
        assertEquals(CameraSelector.LENS_FACING_BACK, CameraMappings.lensFacingToSelector(LensFacing.BACK))
        assertEquals(CameraSelector.LENS_FACING_FRONT, CameraMappings.lensFacingToSelector(LensFacing.FRONT))
    }

    @Test
    fun flash_mapping() {
        assertEquals(ImageCapture.FLASH_MODE_OFF, CameraMappings.flashModeToCaptureMode(FlashMode.OFF))
        assertEquals(ImageCapture.FLASH_MODE_ON, CameraMappings.flashModeToCaptureMode(FlashMode.ON))
        assertEquals(ImageCapture.FLASH_MODE_AUTO, CameraMappings.flashModeToCaptureMode(FlashMode.AUTO))
    }
}
