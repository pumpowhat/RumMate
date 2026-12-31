package com.group6.roommate.feature.auth

import com.group6.roommate.R
import com.group6.roommate.core.network.ApiResult
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForgotPasswordTest {
    @Test
    fun readsTheCodeHoweverItWasTypedOrPasted() {
        assertEquals("ABCDEFGH", codeOf(" abcd-efgh "))
        assertEquals("AB2DEF9H", codeOf("AB2D-EF9H là mã đặt lại mật khẩu RumMate"))
        assertEquals("ABC", codeOf("abc"))
    }

    @Test
    fun asksForAnEmailThatCanExist() {
        assertEquals(R.string.auth_email_required, ForgotPasswordState(email = " ").emailErrors()[ResetField.Email])
        assertEquals(R.string.auth_email_invalid, ForgotPasswordState(email = "an@").emailErrors()[ResetField.Email])
        assertTrue(ForgotPasswordState(email = " an@example.com ").emailErrors().isEmpty())
    }

    @Test
    fun checksTheNewPasswordLikeTheServer() {
        val valid = ForgotPasswordState(code = "ABCDEFGH", password = "mật khẩu 1", confirmation = "mật khẩu 1")
        assertTrue(valid.resetErrors().isEmpty())
        assertEquals(setOf(ResetField.Code), valid.copy(code = "ABC").resetErrors().keys)
        assertEquals(setOf(ResetField.Confirmation), valid.copy(confirmation = "khác 123").resetErrors().keys)
        assertFalse(isNewPassword("short1"))
        assertFalse(isNewPassword("onlyletters"))
        assertFalse(isNewPassword("12345678"))
    }

    @Test
    fun explainsWhyACodeDidNotWork() {
        assertEquals(R.string.auth_code_rejected, codeError(ApiResult.HttpError(422, null)))
        assertEquals(R.string.auth_code_too_often, codeError(ApiResult.HttpError(429, null)))
        assertEquals(R.string.auth_mail_unavailable, codeError(ApiResult.HttpError(503, null)))
        assertEquals(R.string.auth_account_locked, codeError(ApiResult.HttpError(403, null)))
        assertEquals(R.string.auth_network_error, codeError(ApiResult.NetworkError(IOException())))
    }
}
