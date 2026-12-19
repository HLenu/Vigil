package dev.vigil.komari.data.work

import android.content.Context
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import androidx.work.*
import dev.vigil.komari.data.repository.ArchiveRepository
import dev.vigil.komari.domain.repository.NodeRepository
import dev.vigil.komari.domain.repository.PanelRepository
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

class ArchiveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val panels: PanelRepository by inject()
    private val prefs: UserPreferencesRepository by inject()
    private val nodes: NodeRepository by inject()
    private val archive: ArchiveRepository by inject()

    override suspend fun doWork(): Result {
        val panel = scheduledPanel(inputData.getLong(PANEL, -1), panels, prefs, false) ?: return Result.success()
        val snapshot = nodes.loadCachedNodes(panel.id).nodes
        return if (archive.sync(panel, snapshot) || runAttemptCount >= 2) Result.success() else Result.retry()
    }

    companion object {
        private const val PANEL = "panel"
        private fun name(id: Long) = "archive-$id"
        fun schedule(context: Context, id: Long) {
            val work = PeriodicWorkRequestBuilder<ArchiveWorker>(6, TimeUnit.HOURS)
                .setInputData(workDataOf(PANEL to id))
                .setInitialDelay(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(name(id), ExistingPeriodicWorkPolicy.KEEP, work)
        }
        fun cancel(context: Context, id: Long) {
            WorkManager.getInstance(context).cancelUniqueWork(name(id))
        }
    }
}
