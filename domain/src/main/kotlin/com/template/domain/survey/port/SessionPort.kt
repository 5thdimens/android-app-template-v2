package com.template.domain.survey.port

import com.template.core.foundation.result.AppResult
import kotlinx.coroutines.flow.Flow

/**
 * Local session gate for FieldSync (the Sign In screen).
 *
 * MVP contract: a purely local, in-memory session — no network exists in
 * this template yet. Implementations validate credential shape and flip
 * [observeSignedIn] to true on success; presentation validation (inline
 * field errors) happens in the feature ViewModel before this is called.
 */
interface SessionPort {

    fun observeSignedIn(): Flow<Boolean>

    /** Signed-in account email for display ("Signed in as …"); blank when signed out. */
    fun observeEmail(): Flow<String>

    suspend fun signIn(email: String, password: String): AppResult<Unit>

    /** Clears the local session (alerts-sheet Sign Out). Always succeeds locally. */
    suspend fun signOut(): AppResult<Unit>
}
