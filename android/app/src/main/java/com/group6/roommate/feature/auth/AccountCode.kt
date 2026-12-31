package com.group6.roommate.feature.auth

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmTextField

internal const val CODE_LENGTH = 8

/** The server sends one code a minute at most. */
internal const val RESEND_SECONDS = 60

/** Keeps the code from what was typed or pasted, e.g. `abcd-efgh` or the whole email subject. */
internal fun codeOf(text: String): String =
    text.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }.uppercase().take(CODE_LENGTH)

/** Why a code could not be sent or used, as a string resource. */
internal fun codeError(result: ApiResult<*>): Int = when {
    result is ApiResult.NetworkError -> R.string.auth_network_error
    result !is ApiResult.HttpError -> R.string.auth_request_failed
    result.statusCode == 403 -> R.string.auth_account_locked
    result.statusCode == 422 -> R.string.auth_code_rejected
    result.statusCode == 429 -> R.string.auth_code_too_often
    result.statusCode == 503 -> R.string.auth_mail_unavailable
    else -> R.string.auth_request_failed
}

@Composable
internal fun CodeField(code: String, onChange: (String) -> Unit, error: Int?, enabled: Boolean, onDone: (() -> Unit)? = null) {
    RmTextField(
        code, onChange, stringResource(R.string.auth_code),
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        error = error?.let { stringResource(it) }, enabled = enabled,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = if (onDone == null) ImeAction.Next else ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
        placeholder = "ABCDEFGH",
        containerColor = MaterialTheme.colorScheme.surface, grouped = true,
    )
}

@Composable
internal fun ResendButton(waitSeconds: Int, enabled: Boolean, onClick: () -> Unit) {
    RmButton(
        if (waitSeconds > 0) stringResource(R.string.auth_code_resend_in, waitSeconds) else stringResource(R.string.auth_code_resend),
        onClick, variant = RmButtonVariant.Link, enabled = enabled && waitSeconds == 0,
    )
}
