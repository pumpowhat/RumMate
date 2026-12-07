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
}
