package com.group6.roommate.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatPhotoTest {
    @Test
    fun samplesLargePhotosByPowersOfTwoWithoutGoingBelowTheMaxEdge() {
        assertEquals(1, chatPhotoSampleSize(1200, 900))
        assertEquals(1, chatPhotoSampleSize(3199, 2000))
        assertEquals(2, chatPhotoSampleSize(4000, 3000))
        assertEquals(4, chatPhotoSampleSize(3000, 8000))
    }

    @Test
    fun scalesTheLongestEdgeToTheMaxAndKeepsSmallPhotos() {
        assertEquals(1600 to 1200, chatPhotoTargetSize(4000, 3000))
        assertEquals(900 to 1600, chatPhotoTargetSize(1500, 2667))
        assertEquals(800 to 600, chatPhotoTargetSize(800, 600))
        assertEquals(1600 to 1, chatPhotoTargetSize(20000, 5))
    }

    @Test
    fun previewSizePreservesAspectRatioWithinBoundsAndClampsExtremes() {
        assertPreview(232f, 160f, chatPhotoPreviewSize(0, 0))
        assertPreview(232f, 160f, chatPhotoPreviewSize(-10, 500))
        assertPreview(240f, 135f, chatPhotoPreviewSize(1600, 900))
        assertPreview(240f, 180f, chatPhotoPreviewSize(1600, 1200))
        assertPreview(240f, 240f, chatPhotoPreviewSize(1000, 1000))
        assertPreview(240f, 320f, chatPhotoPreviewSize(1200, 1600))
        assertPreview(180f, 320f, chatPhotoPreviewSize(900, 1600))
        assertPreview(240f, 100f, chatPhotoPreviewSize(4000, 500))
        assertPreview(144f, 320f, chatPhotoPreviewSize(400, 3000))
    }

    @Test
    fun clampPhotoPanResetsAtDefaultZoomAndBoundsWhenZoomed() {
        assertPreview(0f, 0f, clampPhotoPan(120f, -80f, scale = 1f, viewportWidth = 1000f, viewportHeight = 2000f))
        assertPreview(200f, -300f, clampPhotoPan(200f, -300f, scale = 2f, viewportWidth = 1000f, viewportHeight = 2000f))
        assertPreview(500f, -1000f, clampPhotoPan(900f, -1500f, scale = 2f, viewportWidth = 1000f, viewportHeight = 2000f))
    }

    private fun assertPreview(expectedW: Float, expectedH: Float, actual: Pair<Float, Float>) {
        assertEquals(expectedW, actual.first, 0.01f)
        assertEquals(expectedH, actual.second, 0.01f)
    }
}
