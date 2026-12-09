package com.template.domain.camera.model

/** Camera lens selection (domain vocabulary, no CameraX types). */
enum class LensFacing { FRONT, BACK }

/** Flash/torch preference for still capture. */
enum class FlashMode { OFF, ON, AUTO }

/** Immutable camera configuration carried through ports and use cases. */
data class CameraConfig(
    val lensFacing: LensFacing = LensFacing.BACK,
    val flashMode: FlashMode = FlashMode.OFF,
) {
    fun flippedLens(): CameraConfig = copy(
        lensFacing = if (lensFacing == LensFacing.BACK) LensFacing.FRONT else LensFacing.BACK,
    )

    fun cycledFlash(): CameraConfig = copy(
        flashMode = when (flashMode) {
            FlashMode.OFF -> FlashMode.ON
            FlashMode.ON -> FlashMode.AUTO
            FlashMode.AUTO -> FlashMode.OFF
        },
    )
}
