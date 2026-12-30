package com.gymencasa.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gymencasa.data.DayDraftStore
import com.gymencasa.data.repository.AuthRepository
import com.gymencasa.data.repository.AuthState
import com.gymencasa.data.repository.ExerciseRepository
import com.gymencasa.data.repository.SettingsRepository
import com.gymencasa.data.repository.WorkoutRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class Gate { LOADING, AUTH, ONBOARDING, APP }

@HiltViewModel
class AppViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val settings: SettingsRepository,
    private val exercises: ExerciseRepository,
    private val workouts: WorkoutRepository,
    private val draftStore: DayDraftStore,
) : ViewModel() {

    val darkTheme: StateFlow<Boolean> = settings.darkTheme.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // Settings are read again after each sign-in, so the previous account's screen never flashes.
    @OptIn(ExperimentalCoroutinesApi::class)
    val gate: StateFlow<Gate> = auth.state.distinctUntilChanged().flatMapLatest { a ->
        when (a) {
            AuthState.LOADING -> flowOf(Gate.LOADING)
            AuthState.SIGNED_OUT -> flowOf(Gate.AUTH)
            AuthState.SIGNED_IN -> settings.settings.map { if (it.onboarded) Gate.APP else Gate.ONBOARDING }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, Gate.LOADING)

    init {
        viewModelScope.launch {
            exercises.ensureSeeded()
            exercises.refreshFromRemote()
        }
        viewModelScope.launch {
            auth.noSession.collect { settings.disownLegacyProfile() }
        }
        viewModelScope.launch {
            var last: String? = null
            auth.userIdFlow.filterNotNull().collect { uid ->
                if (last != null && last != uid) draftStore.reset()
                last = uid
            }
        }
        viewModelScope.launch {
            auth.state.distinctUntilChanged().filter { it == AuthState.SIGNED_IN }.collect {
                settings.pullProfile()
                exercises.refreshFromRemote()
                workouts.requestSync()
            }
        }
    }
}
