package com.template.core.camera

import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import com.template.core.foundation.result.AppResult
import com.template.domain.camera.model.CameraConfig

/**
 * UI-facing preview binding surface, implemented by [AndroidCameraController].
 *
 * The feature layer depends on this interface (plus the `CameraPreview`
 * composable) instead of the concrete controller class, narrowing the
 * documented deviation from blueprint §1 rule 3 to the preview widget only.
 * All capture *operations* still flow through the domain `CameraPort`.
 */
interface PreviewController {

    /**
     * Binds preview + image capture to [previewView] under [lifecycleOwner].
     * @return the attach generation; pass it back to [detach] so a queued
     * detach from this attach cannot clobber a newer attach.
     */
    fun attach(previewView: PreviewView, lifecycleOwner: LifecycleOwner): Int

    /**
     * Detaches [detachedView] (identity + generation checked): a queued
     * detach for an old preview must never clobber a newer [attach].
     * `null` view / `null` generation detaches whatever is current.
     */
    fun detach(detachedView: PreviewView? = null, generation: Int? = null)

    /**
     * Applies [config] to the bound preview, rebinding if necessary.
     * Mirrors `CameraPort.updateConfig` (same implementation): the preview
     * widget calls this from its config effect as a safety net, while user
     * taps still flow feature → ViewModel → use case → `CameraPort`. The
     * controller identity-guards redundant rebinds, mutates flash mode in
     * place for flash-only changes, and re-applies on resume (see
     * `CameraPreview`) so a transient bind failure is retried.
     */
    suspend fun updateConfig(config: CameraConfig): AppResult<Unit>
}
