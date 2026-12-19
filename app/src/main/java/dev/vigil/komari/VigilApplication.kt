package dev.vigil.komari

import android.app.Application
import dev.vigil.komari.data.work.observeSchedule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import dev.vigil.komari.di.appModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class VigilApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val app = startKoin {
            androidContext(this@VigilApplication)
            modules(appModule)
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).observeSchedule(this, app.koin.get(), app.koin.get())
    }
}
