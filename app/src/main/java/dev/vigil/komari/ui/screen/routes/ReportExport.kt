package dev.vigil.komari.ui.screen.routes

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import dev.vigil.komari.domain.model.HOUR_MS
import dev.vigil.komari.ui.components.HealthBucketState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal suspend fun shareReport(
    context: Context,
    lines: List<String>,
    image: Boolean,
    coverageStates: List<HealthBucketState> = emptyList(),
) {
    val send = Intent(Intent.ACTION_SEND)
        .setType(if (image) "image/png" else "text/plain")
        .putExtra(Intent.EXTRA_TEXT, lines.joinToString("\n"))
    if (image) {
        val uri = withContext(Dispatchers.IO) {
            val directory = File(context.cacheDir, "evidence").apply { mkdirs() }
            directory.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 24 * HOUR_MS }
                ?.forEach { it.delete() }
            val file = File.createTempFile("Vigil-", ".png", directory)
            val bitmap = renderEvidence(lines, coverageStates)
            try {
                file.outputStream().buffered().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
            FileProvider.getUriForFile(context, "${context.packageName}.reports", file)
        }
        send.putExtra(Intent.EXTRA_STREAM, uri)
        send.clipData = ClipData.newUri(context.contentResolver, "Vigil", uri)
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, lines.first()))
}

internal fun renderEvidence(
    lines: List<String>,
    coverageStates: List<HealthBucketState> = emptyList(),
): Bitmap {
    val barSectionHeight = if (coverageStates.isNotEmpty()) 78 else 0
    val bitmap = createBitmap(1280, 150 + barSectionHeight + lines.size * 72)
    val canvas = Canvas(bitmap)
    // Match Vigil Light palette (high-contrast daylight evidence card)
    val bg = Color.rgb(230, 235, 242)
    val card = Color.WHITE
    val border = Color.rgb(198, 208, 220)
    val zebra = Color.rgb(238, 242, 247)
    val ink = Color.rgb(15, 23, 42)
    val muted = Color.rgb(71, 85, 105)
    val accent = Color.rgb(3, 105, 161)
    val warn = Color.rgb(146, 64, 14)
    val crit = Color.rgb(185, 28, 28)
    val normalBar = Color.rgb(148, 163, 184)
    val hatch = Color.rgb(170, 182, 197)

    canvas.drawColor(bg)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = card
    canvas.drawRoundRect(32f, 28f, 1248f, bitmap.height - 28f, 20f, 20f, paint)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 2f
    paint.color = border
    canvas.drawRoundRect(32f, 28f, 1248f, bitmap.height - 28f, 20f, 20f, paint)
    paint.style = Paint.Style.FILL

    paint.color = accent
    canvas.drawRect(64f, 54f, 148f, 62f, paint)
    var y = 124f
    if (coverageStates.isNotEmpty()) {
        val barTop = y - 34f
        val barBottom = y + 8f
        val barLeft = 64f
        val barRight = 1216f
        val gap = 10f
        val cellW = ((barRight - barLeft) - gap * (coverageStates.size - 1).coerceAtLeast(0)) / coverageStates.size
        coverageStates.forEachIndexed { idx, state ->
            val left = barLeft + idx * (cellW + gap)
            if (state == HealthBucketState.NO_DATA) {
                paint.color = zebra
                canvas.drawRoundRect(left, barTop, left + cellW, barBottom, 6f, 6f, paint)
                paint.color = hatch
                paint.strokeWidth = 2f
                canvas.withClip(left, barTop, left + cellW, barBottom) {
                    var hx = left - (barBottom - barTop)
                    while (hx < left + cellW + (barBottom - barTop)) {
                        drawLine(hx, barBottom, hx + (barBottom - barTop), barTop, paint)
                        hx += 14f
                    }
                }
            } else {
                paint.color = when (state) {
                    HealthBucketState.CRIT -> crit
                    HealthBucketState.WARN -> warn
                    HealthBucketState.RECOVERED -> accent
                    HealthBucketState.NORMAL, HealthBucketState.NO_DATA -> normalBar
                }
                canvas.drawRoundRect(left, barTop, left + cellW, barBottom, 6f, 6f, paint)
            }
        }
        y += barSectionHeight
    }
    lines.forEachIndexed { i, line ->
        val heading = i == 0 || i == 3 || i == 5 || i == 7 || i == 15
        if (i in 8..14 && i % 2 == 0) {
            paint.color = zebra
            canvas.drawRect(50f, y - 47f, 1230f, y + 20f, paint)
        }
        paint.typeface = when {
            heading -> Typeface.DEFAULT_BOLD
            i in 8..14 -> Typeface.MONOSPACE
            else -> Typeface.DEFAULT
        }
        paint.color = when {
            i == 3 || i == 15 -> accent
            i in 1..2 || i > 15 -> muted
            else -> ink
        }
        paint.textSize = when {
            i == 0 -> 46f
            heading -> 33f
            else -> 30f
        }
        val width = paint.measureText(line)
        if (width > 1148f) paint.textSize *= 1148f / width
        canvas.drawText(line, 64f, y, paint)
        y += 72f
    }
    return bitmap
}
