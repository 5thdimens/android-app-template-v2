package com.template.core.permissions

import com.template.domain.permission.model.PermissionState
import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionStatusMapperTest {

    @Test
    fun `granted wins over every other signal`() {
        assertEquals(
            PermissionState.Granted,
            PermissionStatusMapper.map(granted = true, shouldShowRationale = false, hasRequestedBefore = false),
        )
        assertEquals(
            PermissionState.Granted,
            PermissionStatusMapper.map(granted = true, shouldShowRationale = true, hasRequestedBefore = true),
        )
    }

    @Test
    fun `never asked and no rationale means not determined`() {
        assertEquals(
            PermissionState.NotDetermined,
            PermissionStatusMapper.map(granted = false, shouldShowRationale = false, hasRequestedBefore = false),
        )
    }

    @Test
    fun `denied once with rationale means can ask again`() {
        assertEquals(
            PermissionState.Denied(canAskAgain = true),
            PermissionStatusMapper.map(granted = false, shouldShowRationale = true, hasRequestedBefore = true),
        )
    }

    @Test
    fun `full rationale matrix`() {
        // Granted wins in every combination.
        for (rationale in listOf(false, true)) {
            for (requested in listOf(false, true)) {
                assertEquals(
                    PermissionState.Granted,
                    PermissionStatusMapper.map(
                        granted = true,
                        shouldShowRationale = rationale,
                        hasRequestedBefore = requested,
                    ),
                )
            }
        }
        // (denied, rationale=false, requested=false): grant-then-revoke
        // after the port clears its flag on grant -> askable again.
        assertEquals(
            PermissionState.NotDetermined,
            PermissionStatusMapper.map(granted = false, shouldShowRationale = false, hasRequestedBefore = false),
        )
        // (denied, rationale=true, requested=false): platform rationale can
        // only be true after a prior ask -> askable.
        assertEquals(
            PermissionState.Denied(canAskAgain = true),
            PermissionStatusMapper.map(granted = false, shouldShowRationale = true, hasRequestedBefore = false),
        )
        assertEquals(
            PermissionState.Denied(canAskAgain = true),
            PermissionStatusMapper.map(granted = false, shouldShowRationale = true, hasRequestedBefore = true),
        )
        assertEquals(
            PermissionState.Denied(canAskAgain = false),
            PermissionStatusMapper.map(granted = false, shouldShowRationale = false, hasRequestedBefore = true),
        )
    }

    @Test
    fun `unknown rationale with prior ask is optimistically askable`() {
        // Process-restart case: port constructed after the Activity resumed,
        // rationale never observed yet, but a prior denial was recorded.
        // Must be askable (self-corrects after next dialog/resume), never a
        // fabricated permanent denial.
        assertEquals(
            PermissionState.Denied(canAskAgain = true),
            PermissionStatusMapper.map(granted = false, shouldShowRationale = null, hasRequestedBefore = true),
        )
    }

    @Test
    fun `unknown rationale without prior ask is not determined`() {
        assertEquals(
            PermissionState.NotDetermined,
            PermissionStatusMapper.map(granted = false, shouldShowRationale = null, hasRequestedBefore = false),
        )
    }

    @Test
    fun `unknown rationale does not affect granted`() {
        assertEquals(
            PermissionState.Granted,
            PermissionStatusMapper.map(granted = true, shouldShowRationale = null, hasRequestedBefore = true),
        )
    }

    @Test
    fun `denied permanently means cannot ask again`() {
        assertEquals(
            PermissionState.Denied(canAskAgain = false),
            PermissionStatusMapper.map(granted = false, shouldShowRationale = false, hasRequestedBefore = true),
        )
    }
}
