package com.gymencasa.data

import com.gymencasa.data.repository.AuthState
import com.gymencasa.data.repository.authStateOf
import io.github.jan.supabase.auth.status.RefreshFailureCause
import io.github.jan.supabase.auth.status.SessionStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class AuthStateTest {
    private val offline = SessionStatus.RefreshFailure(RefreshFailureCause.NetworkError(Exception("no network")))

    @Test fun expiredSessionOfflineKeepsTheAccountOpen() =
        assertEquals(AuthState.SIGNED_IN, authStateOf(offline, hasAccount = true))

    @Test fun openingTheAppDoesNotWaitForTheNetwork() =
        assertEquals(AuthState.SIGNED_IN, authStateOf(SessionStatus.Initializing, hasAccount = true))

    @Test fun signedOutOrRevokedAlwaysAsksToSignIn() =
        assertEquals(AuthState.SIGNED_OUT, authStateOf(SessionStatus.NotAuthenticated(true), hasAccount = true))

    @Test fun withoutStoredAccountNothingIsAssumed() {
        assertEquals(AuthState.LOADING, authStateOf(SessionStatus.Initializing, hasAccount = false))
        assertEquals(AuthState.SIGNED_OUT, authStateOf(offline, hasAccount = false))
    }
}
