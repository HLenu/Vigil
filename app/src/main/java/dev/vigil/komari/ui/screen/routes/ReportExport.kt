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
import dev.vigil.komari.domain.model.HOUR_MS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal suspend fun shareReport(context: Context, lines: List<String>, image: Boolean) {
    val send = Intent(Intent.ACTION_SEND)
        .setType(if (image) "image/png" else "text/plain")
        .putExtra(Intent.EXTRA_TEXT, lines.joinToString("\n"))
    if (image) {
        val uri = withContext(Dispatchers.IO) {
            val directory = File(context.cacheDir, "evidence").apply { mkdirs() }
            directory.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 24 * HOUR_MS }
                ?.forEach { it.delete() }
            val file = File.createTempFile("Vigil-", ".png", directory)
            val bitmap = renderEvidence(lines)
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

internal fun renderEvidence(lines: List<String>): Bitmap {
    val bitmap = createBitmap(1280, 138 + lines.size * 72)
    val canvas = Canvas(bitmap)
    val ink = Color.rgb(30, 36, 40)
    val muted = Color.rgb(81, 90, 98)
    val accent = Color.rgb(179, 64, 32)
    canvas.drawColor(Color.rgb(251, 250, 247))
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = accent
    canvas.drawRect(64f, 42f, 144f, 51f, paint)
    var y = 116f
    lines.forEachIndexed { i, line ->
        val heading = i == 0 || i == 3 || i == 5 || i == 7 || i == 15
        if (i in 8..14 && i % 2 == 0) {
            paint.color = Color.rgb(239, 239, 234)
            canvas.drawRect(46f, y - 47f, 1234f, y + 20f, paint)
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
        if (width > 1152f) paint.textSize *= 1152f / width
        canvas.drawText(line, 64f, y, paint)
        y += 72f
    }
    return bitmap
}
