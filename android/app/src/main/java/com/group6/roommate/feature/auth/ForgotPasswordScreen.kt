package com.group6.roommate.feature.auth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.group6.roommate.R
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.navigation.NavBackButton
import com.group6.roommate.ui.theme.RoomMateTheme

/** Asks for the email, then for the code sent to it and a new password. */
@Composable
internal fun ForgotPasswordScreen(onBack: () -> Unit, model: ForgotPasswordViewModel = hiltViewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    BackHandler(enabled = state.busy) {}
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            NavBackButton(onBack, enabled = !state.busy)
            when {
                state.changed -> {
                    AuthHeading(R.string.auth_forgot_title, stringResource(R.string.auth_reset_sign_in))
                    RmButton(stringResource(R.string.nav_login), onBack, Modifier.fillMaxWidth())
                }
                state.sent -> ResetStep(state, model)
                else -> EmailStep(state, model)
            }
        }
    }
}

@Composable
private fun EmailStep(state: ForgotPasswordState, model: ForgotPasswordViewModel) {
    val focus = LocalFocusManager.current
    val send = {
        focus.clearFocus()
        model.sendCode()
    }
    AuthHeading(R.string.auth_forgot_title, stringResource(R.string.auth_forgot_subtitle))
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surface) {
        RmTextField(
            state.email, model::setEmail, stringResource(R.string.auth_email),
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            error = state.errors[ResetField.Email]?.let { stringResource(it) }, enabled = !state.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            placeholder = stringResource(R.string.auth_email_placeholder),
            containerColor = MaterialTheme.colorScheme.surface, grouped = true,
        )
    }
    ErrorMessage(state.message)
    RmButton(
        if (state.wait > 0) stringResource(R.string.auth_code_resend_in, state.wait) else stringResource(R.string.auth_forgot_send),
        send, Modifier.fillMaxWidth(), enabled = !state.busy && state.wait == 0, loading = state.busy,
    )
}

@Composable
private fun ResetStep(state: ForgotPasswordState, model: ForgotPasswordViewModel) {
    val focus = LocalFocusManager.current
    var visible by remember { mutableStateOf(false) }
    val submit = {
        focus.clearFocus()
        model.reset()
    }
    val enabled = !state.busy
    AuthHeading(R.string.auth_reset_title, stringResource(R.string.auth_reset_subtitle, state.email.trim()))
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth()) {
            CodeField(state.code, model::setCode, state.errors[ResetField.Code], enabled)
            AuthFieldDivider()
            RmTextField(
                state.password, model::setPassword, stringResource(R.string.auth_reset_password),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                error = state.errors[ResetField.Password]?.let { stringResource(it) }, password = true, enabled = enabled,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                placeholder = stringResource(R.string.auth_password_hint),
                containerColor = MaterialTheme.colorScheme.surface, passwordVisible = visible, grouped = true,
                trailingContent = {
                    RmButton(
                        stringResource(if (visible) R.string.auth_hide_password else R.string.auth_show_password),
                        { visible = !visible }, variant = RmButtonVariant.Link, enabled = enabled,
                    )
                },
            )
            AuthFieldDivider()
            RmTextField(
                state.confirmation, model::setConfirmation, stringResource(R.string.auth_confirmation),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                error = state.errors[ResetField.Confirmation]?.let { stringResource(it) }, password = true, enabled = enabled,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                containerColor = MaterialTheme.colorScheme.surface, passwordVisible = visible, grouped = true,
            )
        }
    }
    ErrorMessage(state.message)
    RmButton(stringResource(R.string.auth_reset_submit), submit, Modifier.fillMaxWidth(), enabled = enabled, loading = state.busy)
    ResendButton(state.wait, enabled, model::sendCode)
    RmButton(stringResource(R.string.auth_reset_other_email), model::useOtherEmail, variant = RmButtonVariant.Link, enabled = enabled)
}

@Composable
internal fun AuthHeading(title: Int, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.displaySmall)
        Text(subtitle, color = RoomMateTheme.colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ErrorMessage(message: Int?) {
    if (message == null) return
    Text(
        stringResource(message), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
    )
}
