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
    fun `denied permanently means cannot ask again`() {
        assertEquals(
            PermissionState.Denied(canAskAgain = false),
            PermissionStatusMapper.map(granted = false, shouldShowRationale = false, hasRequestedBefore = true),
        )
    }
}
