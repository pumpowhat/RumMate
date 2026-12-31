package com.group6.roommate.feature.auth

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.theme.RoomMateTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class EmailCodeState(
    val code: String = "",
    val busy: Boolean = false,
    /** Seconds until another code can be asked for. */
    val wait: Int = 0,
    val sent: Boolean = false,
    val error: Int? = null,
    val done: Boolean = false,
)

/** Takes the code that proves an email belongs to the user, at sign-up or later from the profile. */
internal abstract class EmailCodeViewModel : ViewModel() {
    private val mutable = MutableStateFlow(EmailCodeState())
    val state: StateFlow<EmailCodeState> = mutable.asStateFlow()
    private var waitJob: Job? = null

    protected abstract suspend fun send(): ApiResult<*>

    protected abstract suspend fun confirm(code: String): ApiResult<*>

    /** Runs once the email is verified. False keeps the form locked, because another screen takes over. */
    protected abstract suspend fun onVerified(): Boolean

    fun setCode(text: String) = mutable.update { it.copy(code = codeOf(text), error = null) }

    fun resend() = perform({ send() }) {
        startWaiting()
        mutable.update { it.copy(sent = true, code = "", busy = false) }
    }

    fun verify() {
        val code = state.value.code
        if (code.length != CODE_LENGTH) mutable.update { it.copy(error = R.string.auth_code_invalid) }
        else perform({ confirm(code) }) { finish() }
    }

    private suspend fun finish() {
        val done = onVerified()
        mutable.update { it.copy(done = done, busy = !done) }
    }

    private fun perform(call: suspend () -> ApiResult<*>, onSuccess: suspend () -> Unit) {
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, sent = false, error = null) }
        viewModelScope.launch {
            val result = call()
            when {
                result is ApiResult.Success -> onSuccess()
                // Verified on another phone meanwhile.
                result is ApiResult.HttpError && result.statusCode == 409 -> finish()
                else -> mutable.update { it.copy(error = codeError(result), busy = false) }
            }
        }
    }

    protected fun startWaiting() {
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

/** The code field and its buttons, laid out by the caller's column. */
@Composable
internal fun EmailCodeForm(state: EmailCodeState, model: EmailCodeViewModel, canResend: Boolean = true) {
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surface) {
        CodeField(state.code, model::setCode, state.error, !state.busy, onDone = model::verify)
    }
    if (state.sent) {
        Text(
            stringResource(R.string.auth_code_sent),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = RoomMateTheme.colors.success,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    RmButton(
        stringResource(R.string.auth_verify_email),
        model::verify,
        Modifier.fillMaxWidth(),
        enabled = !state.busy,
        loading = state.busy,
    )
    if (canResend) ResendButton(state.wait, !state.busy, model::resend)
}
