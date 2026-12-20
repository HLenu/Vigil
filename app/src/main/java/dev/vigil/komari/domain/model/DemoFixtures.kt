package dev.vigil.komari.domain.model

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.sin

enum class DemoScenario(val labelZh: String, val labelEn: String) {
    MULTI_ANOMALY("多机 · 有异常", "Multi · Issues"),
    MULTI_HEALTHY("多机 · 全部正常", "Multi · Healthy"),
    SINGLE_NODE("单机仪表", "Single Node"),
    MULTI_STALE("多机 · 数据陈旧", "Multi · Stale"),
}

/**
 * Deterministic demo fixtures mirroring Komari 1.6.2 response shapes so reviewers
 * can inspect all 3 Duty Home layouts and Node Detail charts without live credentials.
 */
object DemoFixtures {

    const val DEMO_PANEL_ID = -999L
    private const val GB = 1024L * 1024L * 1024L

    fun demoPanel(nowMs: Long = System.currentTimeMillis()): PanelInstance = PanelInstance(
        id = DEMO_PANEL_ID,
        displayName = "演示面板",
        baseUrl = "https://demo.vigil.local",
        authType = AuthType.GUEST,
        hasCredential = false,
        isActive = true,
        isDemo = true,
        capabilities = PanelCapabilities(
            komariVersion = "1.6.2",
            siteName = "Vigil Demo",
            isHttps = true,
            wsEndpointValid = true,
            privateSite = false,
            recordEnabled = true,
            loadPreserveHours = 24,
            pingPreserveHours = 24,
            canAdmin = false,
            canTerminal = false,
            probedAtMs = nowMs,
        ),
        lastSyncedAtMs = nowMs - 35_000L,
    )

    fun nodesFor(scenario: DemoScenario, nowMs: Long = System.currentTimeMillis()): List<Node> {
        val all = buildFleet(nowMs)
        return when (scenario) {
            DemoScenario.SINGLE_NODE -> listOf(all.first { it.uuid == "tokyo-b1" })
            DemoScenario.MULTI_ANOMALY -> all
            DemoScenario.MULTI_HEALTHY, DemoScenario.MULTI_STALE -> all.map { node ->
                val healthyAgeMin = if (scenario == DemoScenario.MULTI_STALE) 42L else 0L
                val updatedIso = Instant.ofEpochMilli(nowMs - healthyAgeMin * 60_000L).toString()
                when (node.uuid) {
                    "tokyo-a2" -> node.copy(
                        isOnline = true,
                        cpuUsage = 14.0,
                        memUsed = (0.85 * GB).toLong(),
                        uptime = 41 * 86400L,
                        updatedAt = updatedIso,
                    )
                    "hk-cn2" -> node.copy(
                        latestPings = node.latestPings.map { it.copy(loss = 0.0, latest = 36.0, avg = 37.5) },
                        updatedAt = updatedIso,
                    )
                    "la-free" -> node.copy(
                        netTotalUp = 180L * GB,
                        netTotalDown = 320L * GB,
                        updatedAt = updatedIso,
                    )
                    else -> node.copy(updatedAt = updatedIso)
                }
            }
        }
    }

    fun eventsFor(scenario: DemoScenario, nowMs: Long = System.currentTimeMillis()): List<DerivedEvent> =
        when (scenario) {
            DemoScenario.MULTI_HEALTHY, DemoScenario.MULTI_STALE -> emptyList()
            DemoScenario.SINGLE_NODE -> listOf(
                DerivedEvent(
                    id = "demo-e-s1",
                    panelId = DEMO_PANEL_ID,
                    nodeUuid = "tokyo-b1",
                    nodeName = "tokyo-b1",
                    type = EventType.PACKET_LOSS,
                    severity = EventSeverity.WARN,
                    title = "CT-上海 丢包 12%",
                    detail = "昨天 21:30–22:10",
                    startMs = nowMs - 24 * 3_600_000L,
                    endMs = nowMs - 23 * 3_600_000L - 20 * 60_000L,
                ),
                DerivedEvent(
                    id = "demo-e-s2",
                    panelId = DEMO_PANEL_ID,
                    nodeUuid = "tokyo-b1",
                    nodeName = "tokyo-b1",
                    type = EventType.REBOOT,
                    severity = EventSeverity.INFO,
                    title = "重启",
                    detail = "3 天前",
                    startMs = nowMs - 72 * 3_600_000L,
                ),
            )
            DemoScenario.MULTI_ANOMALY -> listOf(
                DerivedEvent(
                    id = "demo-e1",
                    panelId = DEMO_PANEL_ID,
                    nodeUuid = "tokyo-a2",
                    nodeName = "tokyo-a2",
                    type = EventType.OFFLINE,
                    severity = EventSeverity.CRIT,
                    title = "tokyo-a2 离线",
                    detail = "14 分钟前断开",
                    startMs = nowMs - 14 * 60_000L,
                ),
                DerivedEvent(
                    id = "demo-e2",
                    panelId = DEMO_PANEL_ID,
                    nodeUuid = "hk-cn2",
                    nodeName = "hk-cn2",
                    type = EventType.PACKET_LOSS,
                    severity = EventSeverity.CRIT,
                    title = "hk-cn2 到 CT-上海 丢包 18%",
                    detail = "约 1 小时前开始",
                    startMs = nowMs - 68 * 60_000L,
                    endMs = nowMs - 8 * 60_000L,
                ),
                DerivedEvent(
                    id = "demo-e3",
                    panelId = DEMO_PANEL_ID,
                    nodeUuid = "sjc-01",
                    nodeName = "sjc-01",
                    type = EventType.REBOOT,
                    severity = EventSeverity.INFO,
                    title = "sjc-01 重启（运行了 3 分钟）",
                    detail = "系统内核更新",
                    startMs = nowMs - 43 * 60_000L,
                ),
                DerivedEvent(
                    id = "demo-e4",
                    panelId = DEMO_PANEL_ID,
                    nodeUuid = "la-free",
                    nodeName = "la-free",
                    type = EventType.TRAFFIC_WARN,
                    severity = EventSeverity.WARN,
                    title = "la-free 流量用到 81%",
                    detail = "月度额度 1000 GB",
                    startMs = nowMs - 149 * 60_000L,
                ),
            )
        }

    fun loadRecordsFor(nodeUuid: String, hours: Int, nowMs: Long = System.currentTimeMillis()): List<LoadRecord> {
        val count = when {
            hours <= 1 -> 30
            hours <= 6 -> 36
            else -> 48
        }
        val stepMs = (hours * 3_600_000L) / count
        val seed = abs(nodeUuid.hashCode()).and(0xFF)
        val scale = when (nodeUuid) {
            "hk-cn2" -> 1.45
            "tokyo-b1" -> 1.05
            "sjc-01" -> 0.85
            "la-free" -> 0.45
            "sgp-01" -> 0.35
            "fra-01" -> 0.25
            "osaka-02" -> 0.14
            else -> 0.5
        }
        val result = ArrayList<LoadRecord>(count)
        for (i in 0 until count) {
            // Intentional gap to showcase diagonal hatch "缺测" without interpolation
            if (hours >= 24 && nodeUuid == "tokyo-a2" && i in 18..22) continue
            if (hours >= 24 && nodeUuid == "hk-cn2" && i in 30..31) continue
            val ts = nowMs - (count - 1 - i) * stepMs
            val wave = sin((i + seed) * 0.42)
            val wave2 = sin((i + seed) * 0.19 + 1.1)
            val spike = if (i in (count - 12)..(count - 9) && nodeUuid == "hk-cn2") 58.0 else 0.0
            val cpu = (14.0 + wave * 9.0 + spike).coerceIn(2.0, 99.0)
            val ramPct = (48.0 + sin((i + seed) * 0.18) * 6.0).coerceIn(15.0, 95.0)
            val diskPct = (44.0 + i * 0.04).coerceIn(10.0, 92.0)
            val netIn = (((1.2 + (wave + 1.0) * 1.35 + (wave2 + 1.0) * 0.55) * scale) * 1024 * 1024).toLong()
            val netOut = (((0.38 + (wave + 1.0) * 0.42 + (wave2 + 1.0) * 0.18) * scale) * 1024 * 1024).toLong()
            result += LoadRecord(
                time = Instant.ofEpochMilli(ts).toString(),
                cpu = cpu,
                ramPercent = ramPct,
                diskPercent = diskPct,
                netIn = netIn,
                netOut = netOut,
                load = (cpu / 100.0 * 1.8).coerceAtLeast(0.05),
                process = 132 + (i % 14),
                connections = 28 + (i % 19),
                connectionsUdp = 6 + (i % 5),
                netTotalUp = 100L * GB + i * 320L * 1024 * 1024,
                netTotalDown = 260L * GB + i * 850L * 1024 * 1024,
            )
        }
        return result
    }

    fun pingDataFor(
        nodeUuid: String,
        hours: Int,
        nowMs: Long = System.currentTimeMillis(),
        scenario: DemoScenario = DemoScenario.MULTI_ANOMALY,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Pair<List<PingTask>, List<PingRecord>> {
        val isDegraded = nodeUuid == "hk-cn2" && scenario == DemoScenario.MULTI_ANOMALY
        val nodeBias = when (nodeUuid) {
            "tokyo-b1" -> 0.0
            "tokyo-a2" -> 2.0
            "osaka-02" -> 5.5
            "hk-cn2" -> 6.0
            "sgp-01" -> 22.0
            "sjc-01" -> 112.0
            "la-free" -> 128.0
            "fra-01" -> 164.0
            else -> abs(nodeUuid.hashCode() % 18).toDouble()
        }
        val ctBase = 38.0 + nodeBias
        val cuBase = 52.0 + nodeBias * 0.92
        val tasks = listOf(
            PingTask(
                id = 1,
                name = "CT-上海",
                interval = 60,
                latest = if (isDegraded) 132.0 else ctBase,
                min = (ctBase - 7.0).coerceAtLeast(12.0),
                max = if (isDegraded) 218.0 else ctBase + 26.0,
                avg = if (isDegraded) 64.0 else ctBase + 3.0,
                loss = if (isDegraded) 18.0 else 0.4,
                p50 = ctBase,
                p99 = if (isDegraded) 168.0 else ctBase + 21.0,
                type = "ICMP",
            ),
            PingTask(
                id = 2,
                name = "CU-北京",
                interval = 60,
                latest = cuBase,
                min = (cuBase - 6.0).coerceAtLeast(18.0),
                max = cuBase + 24.0,
                avg = cuBase + 1.5,
                loss = 0.0,
                p50 = cuBase,
                p99 = cuBase + 18.0,
                type = "ICMP",
            ),
        )
        val count = (hours * 4).coerceIn(24, 96)
        val stepMs = (hours * 3_600_000L) / count
        val records = mutableListOf<PingRecord>()
        for (task in tasks) {
            for (i in 0 until count) {
                val ts = nowMs - (count - i) * stepMs + stepMs / 2
                // Leave a clean 1-hour missing bucket for hatch demonstration (aligned via + stepMs / 2)
                if (task.id == 1 && i in (count / 3)..(count / 3 + 3)) continue
                val hourOfDay = Instant.ofEpochMilli(ts).atZone(zoneId).hour
                val inEveningPeak = hourOfDay in 20..22
                val peakLossHit = isDegraded && task.id == 1 && inEveningPeak && i % 3 == 0
                val recentLossHit = isDegraded && task.id == 1 && i > count - 12 && i % 4 == 0
                val lossHit = peakLossHit || recentLossHit
                val peakSpike = when {
                    isDegraded && task.id == 1 && inEveningPeak -> 86.0 + (i % 5) * 9.0
                    isDegraded && task.id == 1 && i > count - 12 -> 54.0
                    inEveningPeak && task.id == 1 -> 5.0
                    else -> 0.0
                }
                val jitter = sin(i * 0.55 + task.id + abs(nodeUuid.hashCode() % 7)) * 7.5
                val msVal = if (lossHit) -1.0 else (task.p50 + jitter + peakSpike).coerceAtLeast(18.0)
                records += PingRecord(
                    taskId = task.id,
                    taskName = task.name,
                    time = Instant.ofEpochMilli(ts).toString(),
                    value = msVal,
                )
            }
        }
        return tasks to records
    }

    private fun buildFleet(nowMs: Long): List<Node> {
        fun iso(offsetMin: Long) = Instant.ofEpochMilli(nowMs - offsetMin * 60_000L).toString()
        val healthyPing = listOf(
            PingDetail("1", "CT-上海", 38.0, 41.0, 0.4, 31.0, 68.0),
            PingDetail("2", "CU-北京", 52.0, 53.2, 0.0, 46.0, 79.0),
        )
        val degradedPing = listOf(
            PingDetail("1", "CT-上海", 132.0, 64.0, 18.0, 39.0, 218.0),
            PingDetail("2", "CU-北京", 54.0, 55.0, 0.0, 48.0, 81.0),
        )
        return listOf(
            Node("tokyo-a2", "tokyo-a2", "🇯🇵", "东京主力", false, 3.0, (0.82 * GB).toLong(), 2 * GB, 0, 1 * GB, 19 * GB, 40 * GB, 0, 0, 95 * GB, 317 * GB, 0, "Ubuntu 24.04", "AMD EPYC 7763", 2, 1, 0.08, 0.12, 0.10, 92, 0, 0, "6.8.0", "KVM", "amd64", "", 1000 * GB, "sum", "2027-03-02T00:00:00Z", "", "203.0.113.21", "2001:db8::21", "1.1.4", "", iso(14), 30, 6.5, "$", healthyPing, DEMO_PANEL_ID, "东京主力"),
            Node("hk-cn2", "hk-cn2", "🇭🇰", "家宽面板", true, 22.0, (1.4 * GB).toLong(), 2 * GB, 0, 1 * GB, 12 * GB, 30 * GB, 4_200_000, 980_000, 140 * GB, 380 * GB, 19 * 86400L, "Debian 12", "Intel Xeon Gold", 2, 2, 0.44, 0.39, 0.31, 118, 41, 12, "6.1.0", "KVM", "amd64", "", 1000 * GB, "sum", "2027-01-18T00:00:00Z", "", "198.51.100.8", "", "1.1.4", "", iso(0), 30, 12.0, "$", degradedPing, DEMO_PANEL_ID, "家宽面板"),
            Node("tokyo-b1", "tokyo-b1", "🇯🇵", "东京主力", true, 12.0, (1.2 * GB).toLong(), 2 * GB, 0, 1 * GB, 18 * GB, 40 * GB, 3_100_000, 420_000, 122 * GB, 290 * GB, 41 * 86400L, "Ubuntu 24.04", "AMD EPYC 7763", 2, 3, 0.24, 0.21, 0.19, 140, 34, 8, "6.8.0", "KVM", "amd64", "", 1000 * GB, "sum", "2027-03-02T00:00:00Z", "", "203.0.113.42", "2001:db8::42", "1.1.4", "", iso(0), 30, 6.5, "$", healthyPing, DEMO_PANEL_ID, "东京主力"),
            Node("osaka-02", "osaka-02", "🇯🇵", "东京主力", true, 4.0, (0.65 * GB).toLong(), 1 * GB, 0, 512 * 1024 * 1024L, 9 * GB, 25 * GB, 120_000, 45_000, 40 * GB, 120 * GB, 67 * 86400L, "Debian 12", "AMD EPYC 9354", 1, 4, 0.05, 0.07, 0.06, 84, 15, 4, "6.1.0", "KVM", "amd64", "", 500 * GB, "sum", "2027-04-12T00:00:00Z", "", "203.0.113.88", "", "1.1.4", "", iso(0), 30, 4.0, "$", healthyPing, DEMO_PANEL_ID, "东京主力"),
            Node("sjc-01", "sjc-01", "🇺🇸", "美西线路", true, 18.0, (2.1 * GB).toLong(), 4 * GB, 0, 2 * GB, 31 * GB, 80 * GB, 1_850_000, 740_000, 410 * GB, 810 * GB, 180L, "Ubuntu 24.04", "AMD Ryzen 9", 4, 5, 0.51, 0.34, 0.28, 166, 52, 9, "6.8.0", "KVM", "amd64", "", 2000 * GB, "sum", "2027-02-15T00:00:00Z", "", "192.0.2.15", "", "1.1.4", "", iso(0), 30, 9.9, "$", healthyPing, DEMO_PANEL_ID, "美西线路"),
            Node("la-free", "la-free", "🇺🇸", "美西线路", true, 9.0, (0.55 * GB).toLong(), 1 * GB, 0, 1 * GB, 11 * GB, 20 * GB, 880_000, 310_000, 312 * GB, 500 * GB, 29 * 86400L, "Alpine 3.20", "Intel Xeon E5", 1, 6, 0.14, 0.12, 0.11, 58, 22, 3, "6.6.0", "KVM", "amd64", "", 1000 * GB, "sum", "2027-05-01T00:00:00Z", "", "192.0.2.99", "", "1.1.4", "", iso(0), 30, 2.0, "$", healthyPing, DEMO_PANEL_ID, "美西线路"),
            Node("sgp-01", "sgp-01", "🇸🇬", "家宽面板", true, 7.0, (0.9 * GB).toLong(), 2 * GB, 0, 1 * GB, 15 * GB, 40 * GB, 640_000, 210_000, 88 * GB, 164 * GB, 52 * 86400L, "Debian 12", "ARM Neoverse N1", 2, 7, 0.11, 0.09, 0.08, 102, 18, 5, "6.1.0", "KVM", "arm64", "", 1500 * GB, "sum", "2027-06-20T00:00:00Z", "", "198.51.100.33", "", "1.1.4", "", iso(0), 30, 0.0, "$", healthyPing, DEMO_PANEL_ID, "家宽面板"),
            Node("fra-01", "fra-01", "🇩🇪", "实验", true, 16.0, (1.6 * GB).toLong(), 4 * GB, 0, 2 * GB, 24 * GB, 60 * GB, 430_000, 190_000, 56 * GB, 102 * GB, 88 * 86400L, "Ubuntu 22.04", "AMD EPYC 7502", 2, 8, 0.29, 0.25, 0.22, 129, 27, 6, "5.15.0", "KVM", "amd64", "", 0L, "sum", null, "", "203.0.113.144", "", "1.1.4", "", iso(0), 30, 5.0, "€", healthyPing, DEMO_PANEL_ID, "实验"),
        )
    }
}
