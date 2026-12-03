package dev.laxa.mojimichi

import android.app.Application
import dev.laxa.mojimichi.di.androidModule
import dev.laxa.mojimichi.di.commonModule
import dev.laxa.mojimichi.di.editionModules
import dev.laxa.mojimichi.platform.WorkReminders
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class MojimichiApp : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@MojimichiApp)
            modules(listOf(commonModule, androidModule) + editionModules)
        }
        WorkReminders.scheduleDailyBackup(this)
    }
}
