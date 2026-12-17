package com.group6.roommate.feature.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.core.network.ApiResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class ProfileUiState(
    val loading: Boolean = false,
    val failed: Boolean = false,
    val loggingOut: Boolean = false,
)

@HiltViewModel
internal class ProfileViewModel @Inject constructor(
    private val repository: ProfileRepository,
) : ViewModel() {
    val profile: StateFlow<Profile?> = repository.profile

    private val _state = MutableStateFlow(ProfileUiState())
    val state: StateFlow<ProfileUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load(force: Boolean = false) {
        if (_state.value.loading) return
        _state.update { it.copy(loading = true, failed = false) }
        viewModelScope.launch {
            val result = repository.load(force)
            _state.update { it.copy(loading = false, failed = result !is ApiResult.Success) }
        }
    }

    /** Signing out clears the tokens; RmNavHost then rebuilds the graph on the sign-in screen. */
    fun logout() {
        if (_state.value.loggingOut) return
        _state.update { it.copy(loggingOut = true) }
        viewModelScope.launch { repository.logout() }
    }
}
