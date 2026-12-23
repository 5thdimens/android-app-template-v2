package com.template.domain

import com.template.core.foundation.result.Result
import com.template.domain.permission.model.AppPermission
import com.template.domain.permission.model.PermissionState
import com.template.domain.permission.port.PermissionPort
import com.template.domain.permission.usecase.CheckPermissionUseCase
import com.template.domain.permission.usecase.RecordPermissionOutcomeUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class RecordingPermissionPort(
    var state: PermissionState = PermissionState.NotDetermined,
) : PermissionPort {
    var throwOnCheck = false
    var throwOnRecord = false
    val recorded = mutableListOf<Pair<AppPermission, Boolean>>()
    private val flow = MutableStateFlow(state)

    override suspend fun check(permission: AppPermission): PermissionState {
        if (throwOnCheck) throw IllegalStateException("check failed")
        return state
    }

    override fun observe(permission: AppPermission): Flow<PermissionState> = flow

    override suspend fun recordRequestOutcome(permission: AppPermission, granted: Boolean) {
        if (throwOnRecord) throw IllegalStateException("record failed")
        recorded += permission to granted
        state = if (granted) PermissionState.Granted else PermissionState.Denied(canAskAgain = true)
        flow.value = state
    }
}

class PermissionUseCasesTest {

    @Test
    fun checkPermission_returnsPortState_andContainsFailures() = runTest {
        val port = RecordingPermissionPort(PermissionState.Granted)
        val useCase = CheckPermissionUseCase(port)
        assertEquals(
            PermissionState.Granted,
            (useCase(AppPermission.LOCATION_FINE) as Result.Success).value,
        )

        port.throwOnCheck = true
        val failure = useCase(AppPermission.CAMERA) as Result.Failure
        assertEquals("ERR_PERMISSION_CHECK_FAILED", failure.error.code)
    }

    @Test
    fun recordPermissionOutcome_persistsAndReturnsRefreshedState() = runTest {
        val port = RecordingPermissionPort()
        val useCase = RecordPermissionOutcomeUseCase(port)

        val denied = (useCase(AppPermission.LOCATION_FINE, granted = false) as Result.Success).value
        assertEquals(PermissionState.Denied(canAskAgain = true), denied)
        assertEquals(listOf(AppPermission.LOCATION_FINE to false), port.recorded)

        val granted = (useCase(AppPermission.LOCATION_FINE, granted = true) as Result.Success).value
        assertTrue(granted is PermissionState.Granted)
        assertEquals(AppPermission.LOCATION_FINE to true, port.recorded.last())
    }

    @Test
    fun recordPermissionOutcome_containsPortFailures() = runTest {
        val port = RecordingPermissionPort().apply { throwOnRecord = true }
        val result = RecordPermissionOutcomeUseCase(port)(AppPermission.LOCATION_FINE, true)
        val failure = result as Result.Failure
        assertEquals("ERR_PERMISSION_RECORD_FAILED", failure.error.code)
    }
}
