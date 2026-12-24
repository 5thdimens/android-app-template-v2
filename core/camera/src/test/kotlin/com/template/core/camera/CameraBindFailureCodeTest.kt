package com.template.core.camera

import androidx.camera.core.CameraUnavailableException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.ExecutionException

class CameraBindFailureCodeTest {

    private fun unavailable(reason: Int) = CameraUnavailableException(reason)

    @Test
    fun inUseReasons_mapToCameraInUse() {
        assertEquals(
            "ERR_CAMERA_IN_USE",
            cameraBindFailureCode(unavailable(CameraUnavailableException.CAMERA_IN_USE)),
        )
        assertEquals(
            "ERR_CAMERA_IN_USE",
            cameraBindFailureCode(unavailable(CameraUnavailableException.CAMERA_MAX_IN_USE)),
        )
    }

    @Test
    fun disabledCamera_mapsToUnavailable() {
        assertEquals(
            "ERR_CAMERA_UNAVAILABLE",
            cameraBindFailureCode(unavailable(CameraUnavailableException.CAMERA_DISABLED)),
        )
    }

    @Test
    fun otherReasons_stayGenericBindFailure() {
        listOf(
            CameraUnavailableException.CAMERA_DISCONNECTED,
            CameraUnavailableException.CAMERA_ERROR,
            CameraUnavailableException.CAMERA_UNAVAILABLE_DO_NOT_DISTURB,
            CameraUnavailableException.CAMERA_UNKNOWN_ERROR,
        ).forEach { reason ->
            assertEquals(
                "ERR_CAMERA_BIND_FAILED",
                cameraBindFailureCode(unavailable(reason)),
            )
        }
    }

    @Test
    fun reasonDeepInTheCauseChain_isRead() {
        // Mirrors the provider-init path: future.get() -> InitializationException ->
        // CameraUnavailableException(reason = CAMERA_ERROR).
        val wrapped = ExecutionException(
            IllegalStateException("init", unavailable(CameraUnavailableException.CAMERA_ERROR)),
        )
        assertEquals("ERR_CAMERA_BIND_FAILED", cameraBindFailureCode(wrapped))

        val inUseWrapped = RuntimeException(
            IllegalStateException("bind", unavailable(CameraUnavailableException.CAMERA_IN_USE)),
        )
        assertEquals("ERR_CAMERA_IN_USE", cameraBindFailureCode(inUseWrapped))
    }

    @Test
    fun plainFailure_isGenericBindFailure() {
        assertEquals("ERR_CAMERA_BIND_FAILED", cameraBindFailureCode(IllegalStateException("bind failed")))
    }

    @Test
    fun cyclicCauseChain_terminatesAsGenericFailure() {
        val cyclic = object : RuntimeException("loop") {
            override val cause: Throwable get() = this
        }
        assertEquals("ERR_CAMERA_BIND_FAILED", cameraBindFailureCode(cyclic))
    }
}
