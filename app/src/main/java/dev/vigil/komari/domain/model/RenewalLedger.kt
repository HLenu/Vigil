package dev.vigil.komari.domain.model

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

internal data class RenewalRow(
    val node: Node,
    val expiry: ZonedDateTime?,
    val expired: Boolean,
    val soon: Boolean,
    val price: BigDecimal?,
    val currency: String,
    val months: Int?,
)

internal data class RenewalLedger(
    val monthly: Map<String, BigDecimal>,
    val remaining: Map<String, BigDecimal>,
    val rows: List<RenewalRow>,
)

// Komari 1.6.2 utils/renewal/renewal.go uses calendar months in these ranges.
internal fun billingMonths(days: Int): Int? = when (days) {
    in 27..32 -> 1
    in 87..95 -> 3
    in 175..185 -> 6
    in 360..370 -> 12
    in 720..750 -> 24
    in 1080..1150 -> 36
    in 1800..1850 -> 60
    else -> null
}

internal fun renewalLedger(nodes: List<Node>, now: Instant, zone: ZoneId): RenewalLedger {
    val local = now.atZone(zone)
    val nextMonth = local.toLocalDate().withDayOfMonth(1).plusMonths(1).atStartOfDay(zone)
    val monthly = sortedMapOf<String, BigDecimal>()
    val remaining = sortedMapOf<String, BigDecimal>()
    val rows = nodes.map { node ->
        val status = node.calculateExpiryStatus(now, zone)
        val expiry = status?.expiryInstant?.atZone(zone)
        val expired = status?.isExpired == true
        val soon = status != null && status.remainingSeconds in 1L..7L * 86400
        val price = node.price.takeIf { it.isFinite() && it > 0 }?.let(BigDecimal::valueOf)
        val currency = node.currency.trim().takeIf { it.length <= 20 && it.none(Char::isISOControl) }.orEmpty()
        val months = billingMonths(node.billingCycle)
        if (price != null && currency.isNotBlank() && node.billingCycle > 0 && !expired) {
            val equivalent = if (months != null) {
                price.divide(BigDecimal.valueOf(months.toLong()), 12, RoundingMode.HALF_UP)
            } else {
                price.multiply(BigDecimal.valueOf(local.toLocalDate().lengthOfMonth().toLong()))
                    .divide(BigDecimal.valueOf(node.billingCycle.toLong()), 12, RoundingMode.HALF_UP)
            }
            monthly[currency] = (monthly[currency] ?: BigDecimal.ZERO) + equivalent
            // Only the next recorded expiry is known. Do not invent later charges.
            if (expiry != null && expiry.isBefore(nextMonth)) {
                remaining[currency] = (remaining[currency] ?: BigDecimal.ZERO) + price
            }
        }
        RenewalRow(node, expiry, expired, soon, price, currency, months)
    }.sortedWith(compareBy<RenewalRow> { when {
        it.soon -> 0
        it.expired -> 1
        it.expiry != null -> 2
        else -> 3
    } }.thenBy { it.expiry }.thenBy { it.node.name })
    return RenewalLedger(monthly, remaining, rows)
}
