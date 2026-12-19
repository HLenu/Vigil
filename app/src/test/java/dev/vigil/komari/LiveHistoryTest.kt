package dev.vigil.komari

import dev.vigil.komari.domain.model.*
import dev.vigil.komari.ui.screen.detail.LiveHistory
import dev.vigil.komari.ui.screen.detail.buildAlignedSeriesWithGaps
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class LiveHistoryTest {
    private val now = Instant.parse("2026-12-20T01:00:00Z").toEpochMilli()
    private val sample = DemoFixtures.nodesFor(DemoScenario.SINGLE_NODE, now).first()
        .copy(updatedAt = Instant.ofEpochMilli(now).toString(), isOnline = true, hasStatus = true,
            connectionsTcp = 17, connectionsUdp = 4, process = 120)

    @Test fun rejectsDuplicatesAndMissingAndOfflineSamples() {
        val history = LiveHistory(emptyList())
        assertNull(history.append(sample.copy(hasStatus = false), now))
        assertNull(history.append(sample.copy(isOnline = false), now))
        assertNull(history.append(sample.copy(updatedAt = ""), now))
        assertNull(history.append(sample, now + 2 * HOUR_MS))
        val reading = history.append(sample, now)!!
        assertEquals(17.0, reading.tcp.single()!!, 0.0)
        assertEquals(4.0, reading.udp.single()!!, 0.0)
        assertEquals(120, reading.processes.single())
        assertNull(history.append(sample, now + 3_000))
        assertNull(history.append(sample.copy(updatedAt = Instant.ofEpochMilli(now - 15_000).toString()), now))
    }

    @Test fun irregularReportsHaveAlignedGapsAndOldSamplesExpire() {
        val recent = listOf(0L, 3000L, 40_000L).map {
            LoadRecord(Instant.ofEpochMilli(now + it).toString(), 12.0, 13.0, 14.0, 1, 2, 3.0, 10, 11)
        }
        val aligned = buildAlignedSeriesWithGaps(recent.reversed() + recent)
        assertEquals(4, aligned.timestampsMs.size)
        assertNull(aligned.cpu[2])
        assertNull(aligned.processes[2])
        assertEquals(10, aligned.processes[3])
        val late = now + 2 * HOUR_MS
        val history = LiveHistory(recent)
        val resumed = history.append(sample.copy(updatedAt = Instant.ofEpochMilli(late).toString()), late)!!
        assertEquals(listOf(late), resumed.timestampsMs)
    }
}
