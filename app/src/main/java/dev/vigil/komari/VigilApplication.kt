package dev.vigil.komari

import android.app.Application
import dev.vigil.komari.di.appModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class VigilApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@VigilApplication)
            modules(appModule)
        }
    }
}
