package com.group6.roommate.feature.auth

import android.content.Context
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.group6.roommate.BuildConfig
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.ui.components.RmButton
import com.group6.roommate.ui.components.RmButtonVariant
import com.group6.roommate.ui.components.RmTextField
import com.group6.roommate.ui.navigation.NavBackButton
import com.group6.roommate.ui.theme.RoomMateTheme
import com.group6.roommate.ui.theme.pressScale
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private enum class AuthAction { Email, Google }
private enum class AuthField { Name, Email, Password, Confirmation }
private val passwordPattern = Regex("(?s)^(?=.*\\p{L})(?=.*\\p{Nd}).*$")
private val emailPattern = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

internal fun isEmail(text: String) = text.trim().let { it.length <= 254 && emailPattern.matches(it) }

/** The server's rules for a password somebody chooses. */
internal fun isNewPassword(text: String) =
    Character.codePointCount(text, 0, text.length) in 8..1024 && passwordPattern.matches(text)

@Composable
internal fun AuthScreen(
    auth: AuthRepository,
    register: Boolean,
    onBack: () -> Unit,
    onForgot: (email: String) -> Unit = {},
    onSwitch: () -> Unit,
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<AuthAction?>(null) }
    var errors by remember { mutableStateOf(emptyMap<AuthField, Int>()) }
    var message by remember { mutableStateOf<Int?>(null) }
    var retry by remember { mutableStateOf<AuthAction?>(null) }
    // The account that must enter its emailed code. Saved, because Android may stop the app
    // while the user reads the email.
    var unverified by rememberSaveable { mutableStateOf<String?>(null) }

    fun edit(vararg fields: AuthField) {
        errors = errors - fields.toSet()
        message = null
        retry = null
    }

    fun submit(action: AuthAction) {
        if (busy != null) return
        message = null
        retry = null
        errors = if (action == AuthAction.Email) buildMap {
            val displayName = name.trim()
            if (register && (displayName.isEmpty() || Character.codePointCount(displayName, 0, displayName.length) > 100 || '\u0000' in displayName)) {
                put(AuthField.Name, R.string.auth_name_invalid)
            }
            if (email.isBlank()) put(AuthField.Email, R.string.auth_email_required)
            else if (register && !isEmail(email)) {
                put(AuthField.Email, R.string.auth_email_invalid)
            }
            when {
                password.isEmpty() -> put(AuthField.Password, R.string.auth_password_required)
                register && !isNewPassword(password) -> put(AuthField.Password, R.string.auth_password_invalid)
            }
            if (register && password != confirmation) put(AuthField.Confirmation, R.string.auth_confirmation_invalid)
        } else emptyMap()
        if (errors.isNotEmpty()) return

        focus.clearFocus()
        busy = action
        scope.launch {
            var signedIn = false
            try {
                val result = if (action == AuthAction.Google) {
                    if (BuildConfig.GOOGLE_WEB_CLIENT_ID.isEmpty()) {
                        message = R.string.auth_google_unavailable
                        return@launch
                    }
                    val idToken = googleIdToken(context)
                    if (idToken == null) {
                        message = R.string.auth_google_no_account
                        retry = action
                        return@launch
                    }
                    auth.google(idToken)
                } else if (register) {
                    auth.register(email, password, name)
                } else {
                    auth.login(email, password)
                }
                when (result) {
                    is ApiResult.Success -> {
                        signedIn = result.value == SignIn.Done
                        if (!signedIn) unverified = email.trim()
                    }
                    is ApiResult.NetworkError -> {
                        message = R.string.auth_network_error
                        retry = action
                    }
                    is ApiResult.HttpError -> {
                        if (result.statusCode == 400 && action == AuthAction.Email) {
                            errors = result.validationErrors().filterKeys { register || it != AuthField.Name }
                        }
                        if (register && action == AuthAction.Email && result.statusCode == 409) {
                            errors = mapOf(AuthField.Email to R.string.auth_email_exists)
                        }
                        if (errors.isEmpty()) message = when {
                            result.statusCode == 403 -> R.string.auth_account_locked
                            action == AuthAction.Google && result.statusCode == 503 -> R.string.auth_google_unavailable
                            result.statusCode == 503 -> R.string.auth_mail_unavailable
                            action == AuthAction.Google && result.statusCode == 409 -> R.string.auth_google_conflict
                            action == AuthAction.Email && !register && result.statusCode == 401 -> R.string.auth_bad_credentials
                            else -> R.string.auth_request_failed
                        }
                    }
                }
            } catch (error: GetCredentialCancellationException) {
                if (BuildConfig.DEBUG) {
                    Log.w("RoomMateAuth", "Google sign-in cancelled: ${error.errorMessage}")
                }
                if (isGoogleSignInFailureCancellation(error.errorMessage)) {
                    message = R.string.auth_google_failed
                    retry = action
                }
            } catch (error: GetCredentialException) {
                if (BuildConfig.DEBUG) {
                    Log.w("RoomMateAuth", "Google sign-in failed (${error.type}): ${error.errorMessage}")
                }
                message = R.string.auth_google_failed
                retry = action
            } catch (error: GoogleIdTokenParsingException) {
                if (BuildConfig.DEBUG) {
                    Log.w("RoomMateAuth", "Google ID token parsing failed: ${error.message}")
                }
                message = R.string.auth_google_failed
                retry = action
            } finally {
                // Keep the form locked after success until the signed-in navigation replaces it.
                if (!signedIn) busy = null
            }
        }
    }

    unverified?.let { address ->
        SignUpCodeScreen(
            address, password,
            onBack = { unverified = null },
            onSignIn = {
                unverified = null
                if (register) onSwitch()
            },
        )
        return
    }

    val title = if (register) R.string.nav_register else R.string.nav_login
    val enabled = busy == null
    val colors = MaterialTheme.colorScheme
    val secondary = RoomMateTheme.colors.textSecondary
    BackHandler(enabled = !enabled) {}
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                NavBackButton(onBack, enabled = enabled)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(title), style = MaterialTheme.typography.displaySmall)
                    Text(
                        stringResource(if (register) R.string.auth_register_subtitle else R.string.auth_login_subtitle),
                        color = secondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                Surface(shape = MaterialTheme.shapes.small, color = colors.surface) {
                    Column(Modifier.fillMaxWidth()) {
                        if (register) {
                            RmTextField(
                                name, {
                                    name = it
                                    edit(AuthField.Name)
                                }, stringResource(R.string.auth_display_name),
                                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                error = errors[AuthField.Name]?.let { stringResource(it) }, enabled = enabled,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                containerColor = colors.surface, grouped = true,
                            )
                            AuthFieldDivider()
                        }
                        RmTextField(
                            email, {
                                email = it
                                edit(AuthField.Email)
                            }, stringResource(R.string.auth_email),
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            error = errors[AuthField.Email]?.let { stringResource(it) }, enabled = enabled,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                            placeholder = stringResource(R.string.auth_email_placeholder), containerColor = colors.surface, grouped = true,
                        )
                        AuthFieldDivider()
                        RmTextField(
                            password, {
                                password = it
                                edit(AuthField.Password, AuthField.Confirmation)
                            },
                            stringResource(R.string.auth_password), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            error = errors[AuthField.Password]?.let { stringResource(it) }, password = true, enabled = enabled,
                            keyboardOptions = KeyboardOptions(imeAction = if (register) ImeAction.Next else ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { submit(AuthAction.Email) }),
                            placeholder = if (register) stringResource(R.string.auth_password_hint) else null,
                            containerColor = colors.surface, passwordVisible = passwordVisible, grouped = true,
                            trailingContent = {
                                RmButton(
                                    stringResource(if (passwordVisible) R.string.auth_hide_password else R.string.auth_show_password),
                                    { passwordVisible = !passwordVisible }, variant = RmButtonVariant.Link, enabled = enabled,
                                )
                            },
                        )
                        if (register) {
                            AuthFieldDivider()
                            RmTextField(
                                confirmation, {
                                    confirmation = it
                                    edit(AuthField.Confirmation)
                                },
                                stringResource(R.string.auth_confirmation), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                error = errors[AuthField.Confirmation]?.let { stringResource(it) }, password = true,
                                enabled = enabled, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { submit(AuthAction.Email) }),
                                containerColor = colors.surface, passwordVisible = passwordVisible, grouped = true,
                            )
                        }
                    }
                }
                if (!register) {
                    RmButton(
                        stringResource(R.string.auth_forgot_password),
                        { onForgot(email.trim()) },
                        Modifier.align(Alignment.End), variant = RmButtonVariant.Link, enabled = enabled,
                    )
                }
                message?.let { status ->
                    Text(
                        stringResource(status), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = colors.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                retry?.let { action ->
                    RmButton(stringResource(R.string.auth_retry), { submit(action) }, variant = RmButtonVariant.Link, enabled = enabled)
                }
                RmButton(
                    stringResource(when {
                        register && busy == AuthAction.Email -> R.string.auth_register_loading
                        register -> R.string.auth_create_account
                        busy == AuthAction.Email -> R.string.auth_login_loading
                        else -> title
                    }),
                    { submit(AuthAction.Email) }, Modifier.fillMaxWidth(), enabled = enabled, loading = busy == AuthAction.Email,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HorizontalDivider(Modifier.weight(1f), color = RoomMateTheme.colors.separator)
                    Text(stringResource(R.string.auth_or), color = secondary, style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider(Modifier.weight(1f), color = RoomMateTheme.colors.separator)
                }
                val googleInteractions = remember { MutableInteractionSource() }
                Button(
                    onClick = { submit(AuthAction.Google) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).pressScale(googleInteractions),
                    enabled = enabled && busy != AuthAction.Google,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, RoomMateTheme.colors.separator),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.surface,
                        contentColor = colors.onSurface,
                        disabledContainerColor = colors.surface,
                        disabledContentColor = colors.onSurface.copy(alpha = if (busy == AuthAction.Google) 1f else 0.38f),
                    ),
                    interactionSource = googleInteractions,
                ) {
                    if (busy == AuthAction.Google) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.size(8.dp))
                    } else {
                        Image(
                            painterResource(R.drawable.google_sign_in_logo), contentDescription = null,
                            modifier = Modifier.size(22.dp).background(Color.White, CircleShape).padding(2.dp),
                        )
                        Spacer(Modifier.size(10.dp))
                    }
                    Text(
                        stringResource(R.string.auth_continue_google),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(if (register) R.string.auth_existing_account else R.string.auth_no_account),
                        Modifier.weight(1f, fill = false), color = secondary, style = MaterialTheme.typography.bodyMedium,
                    )
                    RmButton(
                        stringResource(if (register) R.string.nav_login else R.string.nav_register), onSwitch,
                        variant = RmButtonVariant.Link, enabled = enabled,
                    )
                }
            }
        }
    }
}

@Composable
internal fun AuthFieldDivider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = RoomMateTheme.colors.separator)

private fun ApiResult.HttpError.validationErrors(): Map<AuthField, Int> =
    (error?.details as? JsonArray).orEmpty().mapNotNull { detail ->
        when (((detail as? JsonObject)?.get("field") as? JsonPrimitive)?.content) {
            "displayName" -> AuthField.Name to R.string.auth_name_invalid
            "email" -> AuthField.Email to R.string.auth_email_invalid
            "password" -> AuthField.Password to R.string.auth_password_rejected
            else -> null
        }
    }.toMap()

internal fun isGoogleSignInFailureCancellation(errorMessage: CharSequence?): Boolean {
    val text = errorMessage?.toString() ?: return false
    return text.contains("reauth failed", ignoreCase = true) ||
        text.contains("failure response from one tap", ignoreCase = true)
}

private suspend fun googleIdToken(context: Context): String? {
    val option = GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_WEB_CLIENT_ID).build()
    val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
    val credential = try {
        CredentialManager.create(context).getCredential(context, request).credential
    } catch (_: NoCredentialException) {
        return null
    }
    if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        return GoogleIdTokenCredential.createFrom(credential.data).idToken
    }
    return null
}
