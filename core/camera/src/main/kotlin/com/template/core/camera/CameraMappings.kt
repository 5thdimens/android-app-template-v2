package com.template.core.camera

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import com.template.domain.camera.model.CameraConfig
import com.template.domain.camera.model.FlashMode
import com.template.domain.camera.model.LensFacing

/** Pure enum → CameraX constant mappings (unit-testable; constants are inlined ints). */
object CameraMappings {

    fun lensFacingToSelector(lensFacing: LensFacing): Int = when (lensFacing) {
        LensFacing.BACK -> CameraSelector.LENS_FACING_BACK
        LensFacing.FRONT -> CameraSelector.LENS_FACING_FRONT
    }

    fun flashModeToCaptureMode(flashMode: FlashMode): Int = when (flashMode) {
        FlashMode.OFF -> ImageCapture.FLASH_MODE_OFF
        FlashMode.ON -> ImageCapture.FLASH_MODE_ON
        FlashMode.AUTO -> ImageCapture.FLASH_MODE_AUTO
    }

    /**
     * A full unbind/rebind is needed only when nothing is bound yet or the
     * lens changes. Flash-only changes mutate `ImageCapture.flashMode` in
     * place (main-thread confined) without restarting the preview.
     */
    fun needsFullRebind(bound: CameraConfig?, target: CameraConfig): Boolean =
        bound == null || bound.lensFacing != target.lensFacing
}
