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
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import com.group6.roommate.feature.auth.EmailCodeForm
import com.group6.roommate.feature.auth.EmailCodeViewModel
import com.group6.roommate.ui.theme.RoomMateTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
internal class VerifyEmailViewModel @Inject constructor(private val repository: ProfileRepository) : EmailCodeViewModel() {
    override suspend fun send(): ApiResult<*> = repository.sendVerification()

    override suspend fun confirm(code: String): ApiResult<*> = repository.verifyEmail(code)

    override suspend fun onVerified(): Boolean {
        // Verified on another phone: this one has not reloaded the profile yet.
        if (repository.profile.value?.emailVerified != true) repository.load(force = true)
        return true
    }
}

/** For accounts from before sign-up asked for a code. */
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
                stringResource(R.string.auth_verify_email),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(R.string.profile_verify_note, email),
                color = RoomMateTheme.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
            EmailCodeForm(state, model)
        }
    }
}
