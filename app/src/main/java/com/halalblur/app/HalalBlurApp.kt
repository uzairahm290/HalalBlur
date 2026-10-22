package com.halalblur.app

import android.app.Application
import com.halalblur.app.settings.SettingsStore

class HalalBlurApp : Application() {
    override fun onCreate() {
        super.onCreate()
        SettingsStore.init(this)
    }
}
