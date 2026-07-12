package com.example.stemsplit

import android.app.Application

class StemSplitApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Install global crash handler as early as possible
        CrashHandler.install(this)
    }
}
