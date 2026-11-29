package ua.svitlo.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w393dp-h820dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScheduleWidgetTest {
    private val home = Place("home", "", "dnipropetrovsk", "dtek-dnem", "8.1")
    private val now = Instant.parse("2026-11-28T12:00:00Z")

    @Test
    fun widgetPreferencesAreIndependentAndADeletedAddressIsNeverReassigned() {
        val store = WidgetStore(ApplicationProvider.getApplicationContext())
        val custom = WidgetStyle(home.id, WidgetTone.Sage, 0, WidgetLayout.Expanded, false, parseWidgetColor("#FD9650"))
        store.save(101, custom)
        store.save(102, WidgetStyle(tone = WidgetTone.Blue))
        assertEquals(custom, store.style(101))
        assertEquals(WidgetTone.Blue, store.style(102).tone)
        assertEquals(home, store.style(101).place(listOf(home)))
        assertNull(store.style(101).place(listOf(home.copy(id = "other"))))
        val palette = store.style(101).palette(ApplicationProvider.getApplicationContext(), Appearance.Dark)
        assertEquals(Color.rgb(253, 150, 80), palette.background)
        assertEquals(Color.BLACK, palette.ink)
        assertEquals(0, Color.alpha(palette.surface(custom.opacity)))
        assertNull(parseWidgetColor("#FD965"))
        assertNull(parseWidgetColor("#GG0000"))
        store.remove(101)
        assertEquals(WidgetStyle(), store.style(101))
    }

    @Test
    fun widgetAppliesNativeViewsAndAdaptsToLauncherDimensions() {
        val context = widgetContext(ApplicationProvider.getApplicationContext(), Language.English)
        val slots = completeDay(listOf(TimeSlot(1140, 1350, SlotKind.Off)))!!
        val day = DayForecast(now.atZone(KyivZone).toLocalDate(), slots, false, ScheduleSource.Yasno, now, now)
        val content = widgetContent(context, Language.English, home, ScheduleSnapshot(listOf(day)), now)
        val style = WidgetStyle(home.id, WidgetTone.Sage, 80, WidgetLayout.Expanded)
        val palette = style.tone.palette(context, Appearance.Light)
        val compact = WidgetRuntime.views(context, 101, home, style, palette, content, 90f, 48f).apply(context, null)
        assertEquals(View.GONE, compact.findViewById<View>(R.id.widget_timeline).visibility)
        assertEquals(1, compact.findViewById<TextView>(R.id.widget_status).maxLines)
        assertEquals("Dnipropetrovsk · 8.1", compact.findViewById<TextView>(R.id.widget_name).text.toString())
        val expanded = WidgetRuntime.views(context, 101, home, style, palette, content, 280f, 140f).apply(context, null)
        val timeline = expanded.findViewById<ImageView>(R.id.widget_timeline)
        assertEquals(View.VISIBLE, timeline.visibility)
        assertNotNull(timeline.drawable)
        val chart = (timeline.drawable as BitmapDrawable).bitmap
        assertEquals((260 * context.resources.displayMetrics.density).toInt(), chart.width)
        assertEquals(context.resources.getDimensionPixelSize(R.dimen.widget_chart_height), chart.height)
        assertEquals(0, Color.alpha(chart.getPixel(0, 0)))
        assertEquals(palette.fill(SlotKind.On), chart.getPixel(chart.width / 4, chart.height / 2))
        assertEquals(View.VISIBLE, expanded.findViewById<View>(R.id.widget_scale).visibility)
        assertEquals(View.VISIBLE, expanded.findViewById<View>(R.id.widget_detail).visibility)
        assertEquals(Instant.parse("2026-11-28T13:00:01Z"), content.nextRefresh)
        System.getenv("SVITLO_CAPTURE_DIR")?.let { output ->
            expanded.measure(View.MeasureSpec.makeMeasureSpec(560, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(280, View.MeasureSpec.EXACTLY))
            expanded.layout(0, 0, 560, 280)
            val image = Bitmap.createBitmap(560, 280, Bitmap.Config.ARGB_8888)
            expanded.draw(Canvas(image))
            File(output, "android-sage-widget.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test
    fun widgetCornersKeepTheSameRadiusWhenTheLauncherResizesTheView() {
        val context = widgetContext(ApplicationProvider.getApplicationContext(), Language.English)
        val style = WidgetStyle(tone = WidgetTone.Sage, opacity = 80)
        val palette = style.tone.palette(context, Appearance.Light)
        val content = widgetContent(context, Language.English, home, null, now)
        val radius = context.resources.getDimensionPixelSize(R.dimen.widget_corner_radius)
        val sizes = listOf(180 to 84, 640 to 232)
        val topEdges = sizes.map { (width, height) ->
            val widget = WidgetRuntime.views(context, 101, home, style, palette, content, 138f, 72f).apply(context, null)
            val background = widget.findViewById<ImageView>(android.R.id.background)
            assertTrue(background.drawable is GradientDrawable)
            assertTrue(background.clipToOutline)
            background.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            background.layout(0, 0, width, height)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            background.draw(Canvas(bitmap))
            assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)))
            assertEquals(0, Color.alpha(bitmap.getPixel(width - 1, height - 1)))
            assertEquals(Color.alpha(palette.surface(style.opacity)), Color.alpha(bitmap.getPixel(width / 2, height / 2)))
            (0..radius).map { Color.alpha(bitmap.getPixel(it, 0)) }
        }
        assertEquals(topEdges.first(), topEdges.last())
        assertTrue(topEdges.first().any { it in 1 until Color.alpha(palette.surface(style.opacity)) })
    }
}
