package dev.vigil.komari

import dev.vigil.komari.domain.model.*
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId

class RenewalLedgerTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = Instant.parse("2028-02-26T00:00:00Z")
    private val node = DemoFixtures.nodesFor(DemoScenario.SINGLE_NODE, now.toEpochMilli()).single()
        .copy(price = 12.0, currency = "USD", expiryInstant = now.plusSeconds(86400), billingCycle = 90)

    @Test fun perCurrencyMonthlyTotalsDifferFromThisMonthsRemainingRenewals() {
        val march = Instant.parse("2028-02-29T16:00:00Z")
        val ledger = renewalLedger(listOf(node, node.copy(uuid = "b", price = 10.0, billingCycle = 30, expiryInstant = march),
            node.copy(uuid = "c", price = 48.0, currency = "CNY", billingCycle = 365),
            node.copy(uuid = "d", price = 7.0, currency = "EUR", billingCycle = 7)), now, zone)
        assertEquals("14", ledger.monthly["USD"]!!.stripTrailingZeros().toPlainString())
        assertEquals("4", ledger.monthly["CNY"]!!.stripTrailingZeros().toPlainString())
        assertEquals("29", ledger.monthly["EUR"]!!.stripTrailingZeros().toPlainString())
        assertEquals(BigDecimal("12.0"), ledger.remaining["USD"])
        assertEquals(BigDecimal("48.0"), ledger.remaining["CNY"])
    }

    @Test fun expiredAndUnknownAmountsRemainVisibleWithoutInflatingTotals() {
        val ledger = renewalLedger(listOf(node.copy(uuid = "a", expiryInstant = now),
            node.copy(uuid = "b", billingCycle = 0),
            node.copy(uuid = "c", price = Double.NaN),
            node.copy(uuid = "d", currency = " "),
            node.copy(uuid = "e", price = 0.0, expiredAt = null, expiryInstant = null)), now, zone)
        assertTrue(ledger.monthly.isEmpty())
        assertTrue(ledger.remaining.isEmpty())
        assertEquals(5, ledger.rows.size)
        assertEquals(3, ledger.rows.count { it.soon })
        assertEquals(1, ledger.rows.count { it.expired })
        assertEquals("e", ledger.rows.last().node.uuid)
    }

    @Test fun calendarRangesMatchServer() {
        assertEquals(listOf(null, 1, 1, null, 3, 6, 12, 24, 36, 60, null),
            listOf(26, 27, 32, 33, 95, 180, 366, 730, 1095, 1825, 1851).map(::billingMonths))
    }
}
