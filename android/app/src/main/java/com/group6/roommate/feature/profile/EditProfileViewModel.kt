package com.group6.roommate.feature.profile

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.core.network.ApiResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal const val DisplayNameMaxLength = 50

internal enum class DisplayNameError { Blank, TooLong }

internal enum class AvatarUploadError { InvalidOrTooLarge, Failed }

internal sealed interface EditProfileEvent {
    data object Saved : EditProfileEvent
}

internal fun validateDisplayName(value: String): DisplayNameError? {
    val trimmed = value.trim()
    return when {
        trimmed.isEmpty() -> DisplayNameError.Blank
        trimmed.length > DisplayNameMaxLength -> DisplayNameError.TooLong
        else -> null
    }
}

internal data class EditProfileUiState(
    val initialized: Boolean = false,
    val initialDisplayName: String = "",
    val initialAvatarUrl: String? = null,
    val displayName: String = "",
    val previewUri: String? = null,
    val uploadedAvatarFileId: String? = null,
    val uploadingAvatar: Boolean = false,
    val uploadError: AvatarUploadError? = null,
    val saving: Boolean = false,
    val saveError: Boolean = false,
) {
    val trimmedName: String get() = displayName.trim()
    val displayNameError: DisplayNameError? get() = if (initialized) validateDisplayName(displayName) else null
    val hasChanges: Boolean
        get() = initialized && (trimmedName != initialDisplayName.trim() || uploadedAvatarFileId != null)
    val canSave: Boolean
        get() = hasChanges && displayNameError == null && !uploadingAvatar && !saving
}

@HiltViewModel
internal class EditProfileViewModel @Inject constructor(
    private val repository: ProfileRepository,
    private val savedState: SavedStateHandle,
) : ViewModel() {
    private val _state = MutableStateFlow(restoreInitialState())
    val state: StateFlow<EditProfileUiState> = _state.asStateFlow()

    private val _events = Channel<EditProfileEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        val current = repository.profile.value
        if (current != null) {
            seedFromProfile(current)
        } else {
            viewModelScope.launch {
                val result = repository.load()
                val loaded = (result as? ApiResult.Success)?.value ?: repository.profile.value
                if (loaded != null) seedFromProfile(loaded)
            }
        }
    }

    private fun restoreInitialState(): EditProfileUiState = EditProfileUiState(
        displayName = savedState[KeyDisplayName] ?: "",
        previewUri = savedState[KeyPreviewUri],
        uploadedAvatarFileId = savedState[KeyAvatarFileId],
    )

    private fun seedFromProfile(profile: Profile) {
        _state.update { current ->
            val restoredName = savedState.get<String>(KeyDisplayName)
            val name = restoredName ?: if (current.initialized) current.displayName else profile.displayName
            current.copy(
                initialized = true,
                initialDisplayName = profile.displayName,
                initialAvatarUrl = profile.avatarUrl,
                displayName = name,
            )
        }
    }

    fun onDisplayNameChange(value: String) {
        savedState[KeyDisplayName] = value
        _state.update {
            it.copy(
                initialized = true,
                displayName = value,
                saveError = false,
            )
        }
    }

    fun onAvatarReadFailed() {
        _state.update {
            it.copy(
                uploadingAvatar = false,
                uploadError = AvatarUploadError.InvalidOrTooLarge,
                saveError = false,
            )
        }
    }

    fun onAvatarSelected(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        previewUri: String,
    ) {
        if (_state.value.uploadingAvatar || _state.value.saving) return
        _state.update {
            it.copy(
                uploadingAvatar = true,
                uploadError = null,
                saveError = false,
            )
        }
        viewModelScope.launch {
            when (val result = repository.uploadAvatar(bytes, fileName, mimeType)) {
                is ApiResult.Success -> {
                    val uploaded = result.value
                    if (uploaded != null) {
                        savedState[KeyPreviewUri] = previewUri
                        savedState[KeyAvatarFileId] = uploaded.id
                        _state.update {
                            it.copy(
                                uploadingAvatar = false,
                                uploadError = null,
                                previewUri = previewUri,
                                uploadedAvatarFileId = uploaded.id,
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                uploadingAvatar = false,
                                uploadError = AvatarUploadError.Failed,
                            )
                        }
                    }
                }
                is ApiResult.HttpError -> {
                    val error = if (result.statusCode == 400) {
                        AvatarUploadError.InvalidOrTooLarge
                    } else {
                        AvatarUploadError.Failed
                    }
                    _state.update {
                        it.copy(uploadingAvatar = false, uploadError = error)
                    }
                }
                is ApiResult.NetworkError -> {
                    _state.update {
                        it.copy(
                            uploadingAvatar = false,
                            uploadError = AvatarUploadError.Failed,
                        )
                    }
                }
            }
        }
    }

    fun save() {
        val current = _state.value
        if (!current.canSave) return
        _state.update { it.copy(saving = true, saveError = false) }
        val nameToSend = current.trimmedName
        val avatarIdToSend = current.uploadedAvatarFileId
        viewModelScope.launch {
            when (repository.updateProfile(displayName = nameToSend, avatarFileId = avatarIdToSend)) {
                is ApiResult.Success -> {
                    _state.update { it.copy(saving = false, saveError = false) }
                    _events.send(EditProfileEvent.Saved)
                }
                is ApiResult.HttpError, is ApiResult.NetworkError -> {
                    _state.update { it.copy(saving = false, saveError = true) }
                }
            }
        }
    }

    private companion object {
        const val KeyDisplayName = "edit_profile_display_name"
        const val KeyPreviewUri = "edit_profile_preview_uri"
        const val KeyAvatarFileId = "edit_profile_avatar_file_id"
    }
}
