package com.group6.roommate.feature.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleSignInErrorTest {
    @Test
    fun userDismissalCancellationsStaySilent() {
        assertFalse(isGoogleSignInFailureCancellation(null))
        assertFalse(isGoogleSignInFailureCancellation(""))
        assertFalse(isGoogleSignInFailureCancellation("activity is cancelled by the user."))
        assertFalse(isGoogleSignInFailureCancellation("User cancelled the selector"))
    }

    @Test
    fun gmsReauthAndOneTapFailuresAreTreatedAsErrors() {
        assertTrue(
            isGoogleSignInFailureCancellation(
                "During get sign-in intent, failure response from one tap: 16: Account reauth failed.",
            ),
        )
        assertTrue(isGoogleSignInFailureCancellation("[16] Account reauth failed."))
        assertTrue(
            isGoogleSignInFailureCancellation(
                "During begin sign in, failure response from one tap: 16: Caller has been temporarily blocked.",
            ),
        )
    }
}
