package com.gymencasa.data.repository

import com.gymencasa.data.remote.SupabaseProvider
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.auth.user.UserInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

enum class AuthState { LOADING, SIGNED_OUT, SIGNED_IN }

/** Only a missing or revoked session signs the user out; not being able to renew it (no network) does not. */
internal fun authStateOf(status: SessionStatus, hasAccount: Boolean): AuthState = when {
    status is SessionStatus.Authenticated -> AuthState.SIGNED_IN
    status is SessionStatus.NotAuthenticated -> AuthState.SIGNED_OUT
    hasAccount -> AuthState.SIGNED_IN
    status is SessionStatus.Initializing -> AuthState.LOADING
    else -> AuthState.SIGNED_OUT
}

sealed interface SessionCheck {
    data class Ready(val userId: String) : SessionCheck
    data object SignedOut : SessionCheck
    data object Unreachable : SessionCheck
}

@Singleton
class AuthRepository @Inject constructor(
    private val supabase: SupabaseProvider,
) {
    /** Local-only mode: used when Supabase is not configured in this build. */
    private val localMode = MutableStateFlow(false)

    val isConfigured: Boolean get() = supabase.isConfigured

    /** User of the last known session, so the app keeps working while it cannot be refreshed. */
    @Volatile private var storedUser: UserInfo? = null

    /**
     * The account in use. A session lasts one hour and needs the network to be renewed; offline (or while the app is
     * in the background) the library stops reporting it, but it is still stored on the phone and the account is still open.
     */
    private suspend fun Auth.accountOf(status: SessionStatus): UserInfo? = when (status) {
        is SessionStatus.Authenticated -> status.session.user
        is SessionStatus.NotAuthenticated -> null
        else -> sessionManager.loadSessionOrNull()?.user
    }.also { storedUser = it }

    val state: Flow<AuthState> = run {
        val auth = supabase.client?.auth
        val remote: Flow<AuthState> = auth?.sessionStatus?.map { authStateOf(it, hasAccount = auth.accountOf(it) != null) }
            ?: flowOf(AuthState.SIGNED_OUT)
        combine(remote, localMode) { r, local -> if (local) AuthState.SIGNED_IN else r }
    }

    /** Signed-in account (also offline), or null when signed out / in local-only mode. */
    val userIdFlow: Flow<String?> = run {
        val auth = supabase.client?.auth
        (auth?.sessionStatus?.map { auth.accountOf(it)?.id } ?: flowOf(null)).distinctUntilChanged()
    }

    /** Emits the account every time the server can be used again: after signing in and when the session is renewed. */
    val onlineUserId: Flow<String> =
        (supabase.client?.auth?.sessionStatus?.map { (it as? SessionStatus.Authenticated)?.session?.user?.id } ?: flowOf(null))
            .distinctUntilChanged()
            .filterNotNull()

    /** Emits when there is really no session (not when an expired one just cannot be refreshed offline). */
    val noSession: Flow<Unit> =
        (supabase.client?.auth?.sessionStatus ?: emptyFlow()).filterIsInstance<SessionStatus.NotAuthenticated>().map { }

    private val user: UserInfo?
        get() = supabase.client?.auth?.let { auth ->
            if (auth.sessionStatus.value is SessionStatus.NotAuthenticated) null else auth.currentUserOrNull() ?: storedUser
        }

    val userId: String? get() = user?.id

    val email: String? get() = user?.email

    /** Makes sure there is a session the server accepts, renewing it if needed (background sync). */
    suspend fun ensureSession(): SessionCheck {
        val auth = supabase.client?.auth ?: return SessionCheck.SignedOut
        suspend fun settled(timeoutMs: Long) = withTimeoutOrNull(timeoutMs) {
            auth.sessionStatus.first { it is SessionStatus.Authenticated || it is SessionStatus.NotAuthenticated }
        }
        val status = settled(3_000) ?: run {
            // In the background the library stops renewing the session: start it again.
            auth.loadFromStorage()
            settled(30_000)
        }
        return when (status) {
            is SessionStatus.Authenticated -> status.session.user?.id?.let(SessionCheck::Ready) ?: SessionCheck.Unreachable
            is SessionStatus.NotAuthenticated -> SessionCheck.SignedOut
            else -> SessionCheck.Unreachable
        }
    }

    suspend fun signIn(email: String, password: String) {
        val client = supabase.client ?: error("Supabase no configurado")
        client.auth.signInWith(Email) {
            this.email = email.trim()
            this.password = password
        }
    }

    suspend fun signUp(email: String, password: String) {
        val client = supabase.client ?: error("Supabase no configurado")
        client.auth.signUpWith(Email) {
            this.email = email.trim()
            this.password = password
        }
        // With email confirmation disabled the user is signed in right away; otherwise sign in explicitly.
        if (client.auth.currentUserOrNull() == null) signIn(email, password)
    }

    fun useLocalMode() {
        localMode.value = true
    }

    suspend fun signOut() {
        localMode.value = false
        val auth = supabase.client?.auth ?: return
        // Offline the server cannot be told, but this phone must still forget the session.
        runCatching { auth.signOut() }.onFailure { auth.clearSession() }
    }
}
