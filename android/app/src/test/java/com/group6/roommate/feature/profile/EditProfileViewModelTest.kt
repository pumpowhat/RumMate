package com.group6.roommate.feature.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditProfileViewModelTest {
    @Test
    fun validateDisplayNameChecksBlankAndMaxLength() {
        assertEquals(DisplayNameError.Blank, validateDisplayName(""))
        assertEquals(DisplayNameError.Blank, validateDisplayName("   \t\n "))
        assertNull(validateDisplayName("a"))
        assertNull(validateDisplayName("  ${"a".repeat(50)}  "))
        assertEquals(DisplayNameError.TooLong, validateDisplayName("a".repeat(51)))
    }

    @Test
    fun canSaveRequiresValidChangeAndIdleState() {
        val initial = EditProfileUiState(
            initialized = true,
            initialDisplayName = "Nhật",
            displayName = "Nhật",
        )
        assertFalse(initial.hasChanges)
        assertFalse(initial.canSave)

        // Whitespace around same name is not a change
        val paddedSame = initial.copy(displayName = "  Nhật  ")
        assertFalse(paddedSame.hasChanges)
        assertFalse(paddedSame.canSave)

        // Blank or > 50 chars disables Save
        val blank = initial.copy(displayName = "   ")
        assertEquals(DisplayNameError.Blank, blank.displayNameError)
        assertFalse(blank.canSave)

        val tooLong = initial.copy(displayName = "a".repeat(51))
        assertEquals(DisplayNameError.TooLong, tooLong.displayNameError)
        assertFalse(tooLong.canSave)

        // Changed valid name enables Save
        val renamed = initial.copy(displayName = "Hoàng Nhật")
        assertTrue(renamed.hasChanges)
        assertTrue(renamed.canSave)

        // Uploading or saving locks Save
        assertFalse(renamed.copy(uploadingAvatar = true).canSave)
        assertFalse(renamed.copy(saving = true).canSave)

        // Avatar change alone enables Save
        val newAvatar = initial.copy(uploadedAvatarFileId = "file-1", previewUri = "content://avatar")
        assertTrue(newAvatar.hasChanges)
        assertTrue(newAvatar.canSave)
    }
}
