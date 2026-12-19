package dev.vigil.komari.data.work

import android.content.Context
import androidx.work.*
import dev.vigil.komari.data.repository.ArchiveRepository
import dev.vigil.komari.domain.repository.NodeRepository
import dev.vigil.komari.domain.repository.PanelRepository
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

class ArchiveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val panels: PanelRepository by inject()
    private val nodes: NodeRepository by inject()
    private val archive: ArchiveRepository by inject()

    override suspend fun doWork(): Result {
        val panel = panels.getActivePanel() ?: return Result.success()
        if (panel.id != inputData.getLong(PANEL, -1) || panel.isDemo) return Result.success()
        val ids = nodes.loadCachedNodes(panel.id).nodes.map { it.uuid }
        return if (archive.sync(panel, ids) || runAttemptCount >= 2) Result.success() else Result.retry()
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
