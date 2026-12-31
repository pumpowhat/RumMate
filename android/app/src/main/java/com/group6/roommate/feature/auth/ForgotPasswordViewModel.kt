package com.group6.roommate.feature.auth

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class ResetField { Email, Code, Password, Confirmation }

internal data class ForgotPasswordState(
    val email: String = "",
    /** A code was asked for; the second step takes it with the new password. */
    val sent: Boolean = false,
    val code: String = "",
    val password: String = "",
    val confirmation: String = "",
    val busy: Boolean = false,
    /** Seconds until another code can be asked for. */
    val wait: Int = 0,
    val errors: Map<ResetField, Int> = emptyMap(),
    val message: Int? = null,
    /** The password was changed, but signing in with it did not work. */
    val changed: Boolean = false,
) {
    fun emailErrors(): Map<ResetField, Int> = when {
        email.isBlank() -> mapOf(ResetField.Email to R.string.auth_email_required)
        !isEmail(email) -> mapOf(ResetField.Email to R.string.auth_email_invalid)
        else -> emptyMap()
    }

    fun resetErrors(): Map<ResetField, Int> = buildMap {
        if (code.length != CODE_LENGTH) put(ResetField.Code, R.string.auth_code_invalid)
        if (!isNewPassword(password)) put(ResetField.Password, R.string.auth_password_invalid)
        if (password != confirmation) put(ResetField.Confirmation, R.string.auth_confirmation_invalid)
    }
}

@HiltViewModel
internal class ForgotPasswordViewModel @Inject constructor(
    private val auth: AuthRepository,
    /** Android may stop the app while the user reads the email; the step must survive that. */
    private val saved: SavedStateHandle,
) : ViewModel() {
    // KEY_EMAIL is also the argument of RmRoutes.ForgotPassword.
    private val mutable = MutableStateFlow(
        ForgotPasswordState(email = saved[KEY_EMAIL] ?: "", sent = saved[KEY_SENT] ?: false),
    )
    val state: StateFlow<ForgotPasswordState> = mutable.asStateFlow()
    private var waitJob: Job? = null

    fun setEmail(text: String) = edit(ResetField.Email) { it.copy(email = text) }

    fun setCode(text: String) = edit(ResetField.Code) { it.copy(code = codeOf(text)) }

    fun setPassword(text: String) = edit(ResetField.Password, ResetField.Confirmation) { it.copy(password = text) }

    fun setConfirmation(text: String) = edit(ResetField.Confirmation) { it.copy(confirmation = text) }

    private fun edit(vararg fields: ResetField, change: (ForgotPasswordState) -> ForgotPasswordState) = mutable.update {
        change(it).copy(errors = it.errors - fields.toSet(), message = null)
    }

    fun useOtherEmail() {
        saved[KEY_SENT] = false
        mutable.update { ForgotPasswordState(email = it.email, wait = it.wait) }
    }

    fun sendCode() {
        val current = state.value
        if (current.busy || current.wait > 0) return
        val errors = current.emailErrors()
        mutable.update { it.copy(errors = errors, message = null, busy = errors.isEmpty()) }
        if (errors.isNotEmpty()) return
        viewModelScope.launch {
            val result = auth.forgotPassword(current.email)
            if (result is ApiResult.Success) {
                saved[KEY_EMAIL] = current.email
                saved[KEY_SENT] = true
                startWaiting()
                mutable.update { it.copy(busy = false, sent = true) }
            } else {
                mutable.update { it.copy(busy = false, message = codeError(result)) }
            }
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

    /** Sets the password and signs in with it; the signed-in navigation then replaces this screen. */
    fun reset() {
        val current = state.value
        if (current.busy) return
        val errors = current.resetErrors()
        mutable.update { it.copy(errors = errors, message = null, busy = errors.isEmpty()) }
        if (errors.isNotEmpty()) return
        viewModelScope.launch {
            val result = auth.resetPassword(current.email, current.code, current.password)
            when {
                result is ApiResult.Success ->
                    if (auth.login(current.email, current.password) != ApiResult.Success(SignIn.Done)) {
                        saved[KEY_SENT] = false
                        mutable.update { it.copy(busy = false, changed = true) }
                    }
                result is ApiResult.HttpError && result.statusCode == 422 -> mutable.update {
                    it.copy(busy = false, errors = mapOf(ResetField.Code to R.string.auth_code_rejected))
                }
                else -> mutable.update { it.copy(busy = false, message = codeError(result)) }
            }
        }
    }

    private companion object {
        const val KEY_EMAIL = "email"
        const val KEY_SENT = "sent"
    }
}
