package io.github.mopedg.nasdrop.android

import android.app.Application
import io.github.mopedg.nasdrop.ui.AppState
import kotlinx.coroutines.MainScope

class NasDropApplication : Application() {
    lateinit var state: AppState
        private set

    override fun onCreate() {
        super.onCreate()
        state = AppState(AndroidServices(this), MainScope())
    }
}
