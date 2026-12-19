package com.group6.roommate.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MemberAvatarUrlTest {
    @Test
    fun resolvesRelativeBackendPathAgainstApiBaseUrl() {
        val resolved = resolveAvatarUrl(
            "/api/v1/files/abc/content?expires=123&signature=deadbeef",
            baseUrl = "http://localhost:3000/api/v1/",
        )
        assertEquals("http://localhost:3000/api/v1/files/abc/content?expires=123&signature=deadbeef", resolved)
    }

    @Test
    fun keepsAbsoluteUrlsAndLocalUrisUnchanged() {
        val google = "https://lh3.googleusercontent.com/a/avatar"
        assertEquals(google, resolveAvatarUrl(google, baseUrl = "http://localhost:3000/api/v1/"))
        assertEquals("content://media/picker/1", resolveAvatarUrl("content://media/picker/1", baseUrl = "http://localhost:3000/api/v1/"))
    }

    @Test
    fun returnsNullForNullOrBlankInput() {
        assertNull(resolveAvatarUrl(null, baseUrl = "http://localhost:3000/api/v1/"))
        assertNull(resolveAvatarUrl("   ", baseUrl = "http://localhost:3000/api/v1/"))
    }
}
