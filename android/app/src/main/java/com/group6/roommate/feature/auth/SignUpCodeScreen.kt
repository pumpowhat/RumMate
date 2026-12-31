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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.navigation.NavBackButton
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
internal class SignUpCodeViewModel @Inject constructor(private val auth: AuthRepository) : EmailCodeViewModel() {
    private var email = ""
    private var password = ""

    /** [password] is empty after Android stopped the app: it is never written to the saved state. */
    fun start(email: String, password: String) {
        if (email == this.email && password == this.password) return
        this.email = email
        this.password = password
        startWaiting()
    }

    /** Signing in with an unverified account sends it a new code. */
    override suspend fun send(): ApiResult<*> {
        val result = auth.login(email, password)
        return if (result == ApiResult.Success(SignIn.CodePending)) ApiResult.HttpError(429, null) else result
    }

    override suspend fun confirm(code: String): ApiResult<*> = auth.verifyEmail(email, code)

    /** Once signed in, the signed-in navigation replaces this screen. */
    override suspend fun onVerified(): Boolean =
        password.isEmpty() || auth.login(email, password) != ApiResult.Success(SignIn.Done)
}

/** The last step of signing up: the code sent to [email]. */
@Composable
internal fun SignUpCodeScreen(
    email: String,
    password: String,
    onBack: () -> Unit,
    onSignIn: () -> Unit,
    model: SignUpCodeViewModel = hiltViewModel(key = email),
) {
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(email, password) { model.start(email, password) }
    BackHandler { if (!state.busy) onBack() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            NavBackButton(onBack, enabled = !state.busy)
            if (state.done) {
                AuthHeading(R.string.auth_verify_email, stringResource(R.string.auth_verify_sign_in))
                RmButton(stringResource(R.string.nav_login), onSignIn, Modifier.fillMaxWidth())
            } else {
                AuthHeading(R.string.auth_verify_email, stringResource(R.string.auth_verify_subtitle, email))
                EmailCodeForm(state, model, canResend = password.isNotEmpty())
            }
        }
    }
}
