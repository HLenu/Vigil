package dev.vigil.komari

import android.app.Application
import android.content.Context
import androidx.room.Room
import dev.vigil.komari.data.local.*
import dev.vigil.komari.data.local.entity.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ArchiveDatabaseTest {
    @Test fun upgradePreservesOldDataAndScopesDeletion() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val file = "upgrade.db"
        context.deleteDatabase(file)
        val schema = File("schemas/dev.vigil.komari.data.local.VigilDatabase/1.json")
        val tables = JSONObject(schema.readText()).getJSONObject("database").getJSONArray("entities")
        context.openOrCreateDatabase(file, Context.MODE_PRIVATE, null).use { old ->
            for (i in 0 until tables.length()) {
                val table = tables.getJSONObject(i)
                val name = table.getString("tableName")
                fun resolve(sql: String) = sql.replace("\${TABLE_NAME}", name)
                old.execSQL(resolve(table.getString("createSql")))
                val indices = table.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) old.execSQL(resolve(indices.getJSONObject(j).getString("createSql")))
            }
            old.execSQL("INSERT INTO node_snapshot_cache (panel_id, nodes_json, updated_at_ms) VALUES (1, '[]', 42)")
            old.version = 1
        }
        val db = Room.databaseBuilder(context, VigilDatabase::class.java, file).allowMainThreadQueries().build()
        try {
            assertEquals(42L, db.monitorCacheDao().getNodeSnapshot(1)?.updatedAtMs)
            val panels = db.panelDao()
            val archive = db.archiveDao()
            val duty = db.dutyDao()
            val panel = PanelEntity(1, "A", "https://a.example", "GUEST", isActive = true)
            panels.upsert(panel)
            panels.upsert(panel.copy(id = 2, displayName = "B", baseUrl = "https://b.example"))
            assertEquals(2L, panels.getActive()?.id)
            assertFalse(panels.setActive(999))
            assertEquals(2L, panels.getActive()?.id)
            for (id in 1L..2L) {
                archive.putSetting(TrafficSetting(id, "same", 50, 1, false))
                archive.putIntervals(listOf(PingIntervalRow(id, "same", 7, 0L, "12=9", 1, false)))
                duty.beginMaintenance(SilenceEntity(id, "same", 5000),
                    DerivedEventEntity("$id:test", id, "same", "node", "SILENCED", "MAINTENANCE", "", "", 1000, 5000))
            }
            panels.upsert(panel)
            assertEquals(1, archive.settings(1).first().size)
            duty.endMaintenance(1, "same", 2000)
            assertEquals(2000L, duty.event(1, "1:test")?.endMs)
            assertEquals(5000L, duty.event(2, "2:test")?.endMs)
            assertNull(duty.event(2, "1:test"))
            panels.deleteById(1)
            assertEquals(2L, panels.getActive()?.id)
            // Results from in-flight requests arriving after removal may not recreate orphaned caches.
            db.monitorCacheDao().upsertNodeSnapshot(NodeSnapshotCacheEntity(1, "[]", 123))
            db.monitorCacheDao().upsertNodeHistory(NodeHistoryCacheEntity(1, "same", 24, "[]", 123))
            duty.togglePin(PinnedNodeEntity(1, "same"))
            assertNull(db.monitorCacheDao().getNodeHistory(1, "same", 24))
            assertEquals(0, duty.isPinned(1, "same"))
            assertTrue(archive.settings(1).first().isEmpty())
            assertNull(db.monitorCacheDao().getNodeSnapshot(1))
            assertTrue(archive.intervals(1, "same", 7, 0).first().isEmpty())
            assertEquals(10, archive.intervals(2, "same", 7, 0).first().single().decode()?.attempts)
            assertEquals(1, duty.observeSilences(2).first().size)
            val snippets = db.snippetDao()
            val sid = snippets.upsert(CommandSnippetEntity(name = "Disk", command = "df -h", category = "sys"))
            assertEquals("df -h", snippets.getAll().single().command)
            snippets.deleteById(sid)
            assertTrue(snippets.getAll().isEmpty())
        } finally {
            db.close()
            context.deleteDatabase(file)
        }
    }
}
