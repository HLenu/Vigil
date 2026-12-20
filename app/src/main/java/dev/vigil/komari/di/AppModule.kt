package dev.vigil.komari.di

import androidx.room.Room
import dev.vigil.komari.data.local.VigilDatabase
import dev.vigil.komari.data.local.crypto.CryptoManager
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import dev.vigil.komari.data.remote.KomariAuthService
import dev.vigil.komari.data.remote.KomariRpcService
import dev.vigil.komari.data.remote.KomariTerminalService
import dev.vigil.komari.data.remote.SessionManager
import dev.vigil.komari.data.repository.AlertProcessor
import dev.vigil.komari.data.repository.ArchiveRepository
import dev.vigil.komari.data.repository.BackupCoordinator
import dev.vigil.komari.data.repository.LocalDutyRepositoryImpl
import dev.vigil.komari.data.repository.NodeRepositoryImpl
import dev.vigil.komari.data.repository.PanelRepositoryImpl
import dev.vigil.komari.domain.repository.LocalDutyRepository
import dev.vigil.komari.domain.repository.NodeRepository
import dev.vigil.komari.domain.repository.PanelRepository
import dev.vigil.komari.ui.screen.detail.NodeDetailViewModel
import dev.vigil.komari.ui.screen.duty.DutyViewModel
import dev.vigil.komari.ui.screen.routes.RoutesViewModel
import dev.vigil.komari.ui.screen.terminal.TerminalViewModel
import dev.vigil.komari.ui.screen.traffic.TrafficViewModel
import dev.vigil.komari.ui.screen.onboarding.OnboardingViewModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidApplication
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val appModule = module {
    single { SessionManager() }
    single { CryptoManager() }
    single { UserPreferencesRepository(androidContext()) }

    single {
        HttpClient(OkHttp) {
            // Every authenticated HTTP and WS call supplies its own credentials.
            // Never replay a request body or a session cookie at a redirect target.
            followRedirects = false
            engine {
                config {
                    followRedirects(false)
                    followSslRedirects(false)
                }
            }
            install(ContentNegotiation) {
                json(
                    Json {
                        ignoreUnknownKeys = true
                        isLenient = true
                        prettyPrint = false
                    }
                )
            }
            install(WebSockets)
            install(HttpTimeout) {
                requestTimeoutMillis = 25_000L
                connectTimeoutMillis = 12_000L
                socketTimeoutMillis = 25_000L
            }
        }
    }

    single { KomariAuthService(get()) }
    single { KomariRpcService(get()) }
    single { KomariTerminalService(get()) }

    single {
        Room.databaseBuilder(
            androidContext(),
            VigilDatabase::class.java,
            "vigil_database",
        ).build()
    }
    single { get<VigilDatabase>().archiveDao() }
    single { dev.vigil.komari.ui.widget.WidgetPublisher(androidApplication(), get(), get(), get(), get()) }
    single { AlertProcessor(get(), get(), androidApplication()) }
    single { ArchiveRepository(get(), get(), get(), get()) }
    single { BackupCoordinator(get(), get(), get()) }
    single { get<VigilDatabase>().panelDao() }
    single { get<VigilDatabase>().monitorCacheDao() }
    single { get<VigilDatabase>().dutyDao() }
    single { get<VigilDatabase>().snippetDao() }

    single<PanelRepository> {
        PanelRepositoryImpl(get(), get(), get(), get(), get(), onPanelRemoved = { id -> get<AlertProcessor>().forget(id) })
    }
    single<NodeRepository> { NodeRepositoryImpl(get(), get(), get(), get()) }
    single<LocalDutyRepository> { LocalDutyRepositoryImpl(get(), get()) }

    viewModel { params -> OnboardingViewModel(get(), get(), params.get(0)) }
    viewModel { RoutesViewModel(get()) }
    viewModel { TrafficViewModel(get(), get()) }
    viewModel { DutyViewModel(get(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { params ->
        NodeDetailViewModel(
            nodeUuid = params.get(0),
            isDemo = params.get(1),
            demoScenarioKey = params.get(2),
            focusStartMs = params.get(3),
            focusEndMs = params.get(4),
            panelRepository = get(),
            nodeRepository = get(),
            dutyRepository = get(),
            prefsRepository = get(),
            archiveDao = get(),
        )
    }
    viewModel { params ->
        TerminalViewModel(
            nodeUuid = params.get(0),
            nodeName = params.get(1),
            isDemo = params.get(2),
            openSnippetsInitially = params.get(3),
            panelRepository = get(),
            terminalService = get(),
            snippetDao = get(),
            prefsRepository = get(),
        )
    }
}
