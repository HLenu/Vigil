package dev.vigil.komari

import android.app.Application
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import dev.vigil.komari.ui.widget.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WidgetLayoutTest {
    @Test fun bothLayoutsInflateAndShowExpectedRows() {
        val context = RuntimeEnvironment.getApplication()
        val expectedAccent = ContextCompat.getColor(context, R.color.widget_accent_crit)
        val status = WidgetContent("1", "Alerts", "08:42", "One alert", "1 / 2 online",
            listOf("Offline    Node 2"), WidgetTone.CRITICAL)
        for (wide in listOf(false, true)) {
            val root = widgetViews(context, status, wide).apply(context, FrameLayout(context))
            val headline = root.findViewById<TextView>(R.id.widget_value)
            assertEquals(if (wide) status.title else status.count, headline.text.toString())
            assertEquals(expectedAccent, headline.currentTextColor)
            val time = root.findViewById<TextView>(R.id.widget_time)
            assertEquals(if (wide) status.detail else status.time, time.text.toString())
            if (wide) assertEquals(status.rows.single(), root.findViewById<TextView>(R.id.widget_rows).text.toString())
            else assertEquals(status.status, root.findViewById<TextView>(R.id.widget_label).text.toString())
        }
    }

    @Test
    @Config(qualifiers = "night")
    fun darkWidgetUsesNightAccentColor() {
        val context = RuntimeEnvironment.getApplication()
        val status = WidgetContent("1", "Alerts", "08:42", "One alert", "1 / 2 online",
            listOf("Offline    Node 2"), WidgetTone.CRITICAL)
        val root = widgetViews(context, status, false).apply(context, FrameLayout(context))
        val headline = root.findViewById<TextView>(R.id.widget_value)
        assertEquals(0xfff0544f.toInt(), headline.currentTextColor)
    }
}
