package com.group6.roommate.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.auth.CODE_LENGTH
import com.group6.roommate.feature.auth.CodeField
import com.group6.roommate.feature.auth.RESEND_SECONDS
import com.group6.roommate.feature.auth.ResendButton
import com.group6.roommate.feature.auth.codeError
import com.group6.roommate.feature.auth.codeOf
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.theme.RoomMateTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class VerifyEmailState(
    val code: String = "",
    val busy: Boolean = false,
    /** Seconds until another code can be asked for. */
    val wait: Int = 0,
    val sent: Boolean = false,
    val error: Int? = null,
    val done: Boolean = false,
)

@HiltViewModel
internal class VerifyEmailViewModel @Inject constructor(private val repository: ProfileRepository) : ViewModel() {
    private val mutable = MutableStateFlow(VerifyEmailState())
    val state: StateFlow<VerifyEmailState> = mutable.asStateFlow()
    private var waitJob: Job? = null

    fun setCode(text: String) = mutable.update { it.copy(code = codeOf(text), error = null) }

    fun resend() = perform({ repository.sendVerification() }) {
        startWaiting()
        mutable.update { it.copy(sent = true, code = "") }
    }

    fun verify() {
        val code = state.value.code
        if (code.length != CODE_LENGTH) mutable.update { it.copy(error = R.string.auth_code_invalid) }
        else perform({ repository.verifyEmail(code) }) { mutable.update { it.copy(done = true) } }
    }

    private fun perform(call: suspend () -> ApiResult<*>, onSuccess: () -> Unit) {
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, sent = false, error = null) }
        viewModelScope.launch {
            val result = call()
            when {
                result is ApiResult.Success -> onSuccess()
                // Verified on another phone meanwhile.
                result is ApiResult.HttpError && result.statusCode == 409 -> {
                    repository.load(force = true)
                    mutable.update { it.copy(done = true) }
                }
                else -> mutable.update { it.copy(error = codeError(result)) }
            }
            mutable.update { it.copy(busy = false) }
        }
    }

    private fun startWaiting() {
        waitJob?.cancel()
        mutable.update { it.copy(wait = RESEND_SECONDS) }
        waitJob = viewModelScope.launch {
            while (state.value.wait > 0) {
                delay(1_000)
                mutable.update { it.copy(wait = it.wait - 1) }
            }
        }
    }
}

/** Takes the code sent at sign-up, or a new one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VerifyEmailSheet(email: String, onClose: () -> Unit, model: VerifyEmailViewModel = hiltViewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.done) { if (state.done) onClose() }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                stringResource(R.string.profile_verify_email),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(R.string.profile_verify_note, email),
                color = RoomMateTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surface) {
                CodeField(state.code, model::setCode, state.error, !state.busy, onDone = model::verify)
            }
            if (state.sent) {
                Text(
                    stringResource(R.string.profile_verify_sent),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = RoomMateTheme.colors.success,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            RmButton(
                stringResource(R.string.profile_verify_email),
                model::verify,
                Modifier.fillMaxWidth(),
                loading = state.busy,
            )
            ResendButton(state.wait, !state.busy, model::resend)
        }
    }
}
