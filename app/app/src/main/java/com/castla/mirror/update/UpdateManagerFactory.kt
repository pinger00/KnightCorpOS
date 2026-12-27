package com.castla.mirror.update

object UpdateManagerFactory {
    // PREX is maintained separately: never replace this fork with an upstream APK.
    fun create(): UpdateManager = object : UpdateManager {
        override val currentVersion: String get() = com.castla.mirror.BuildConfig.VERSION_NAME
        override fun checkForUpdate(activity: androidx.activity.ComponentActivity) = Unit
    }
}
