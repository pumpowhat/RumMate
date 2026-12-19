package com.group6.roommate

import android.app.Application
import com.group6.roommate.feature.notification.PushHub
import com.group6.roommate.feature.notification.PushNotifier
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class RoomMateApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Before any FCM callback: Firebase is configured from Gradle, not google-services resources.
        PushHub.firebaseReady(this)
        PushNotifier.createChannels(this)
    }
}
