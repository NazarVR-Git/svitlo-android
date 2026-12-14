package ua.svitlo.app

import android.app.AlarmManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlarmManager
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
        assertEquals(View.GONE, expanded.findViewById<View>(R.id.widget_detail).visibility)
        assertEquals(Instant.parse("2026-11-28T17:00:00Z"), content.nextRefresh)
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
    fun offlineWidgetUsesTheStoredTimelineAndChangesAtBothEdgesWithoutOpeningTheApp() {
        val context = widgetContext(ApplicationProvider.getApplicationContext(), Language.Russian)
        val date = now.atZone(KyivZone).toLocalDate()
        val slots = completeDay(listOf(TimeSlot(900, 960, SlotKind.Off)))!!
        val old = now.minusSeconds(10800)
        val day = DayForecast(date, slots, false, ScheduleSource.Yasno, old, old)
        val failed = chooseSchedule(emptyList(), ScheduleSnapshot(listOf(day)), now, networkFailure = true)
        val key = requireNotNull(home.scheduleKey)
        DeviceStore(context).schedule(key, failed)
        fun widget(at: Instant) = widgetContent(context, Language.Russian, home, DeviceStore(context).schedule(key), at)
        val start = kyivInstant(date, 900)
        val end = kyivInstant(date, 960)
        assertEquals("Свет до 15:00", widget(start.minusSeconds(1)).status.title)
        assertEquals(start, widget(now).nextRefresh)
        val during = widget(start)
        assertEquals("Отключение до 16:00", during.status.title)
        assertEquals(900, during.cursor)
        assertEquals(slots, during.slots)
        assertEquals(end, during.nextRefresh)
        assertEquals(SlotKind.On, widget(end).status.kind)
        assertEquals(SlotKind.Unknown, widget(kyivInstant(date, 1440)).status.kind)
        assertTrue(widget(kyivInstant(date, 1440)).slots.isEmpty())
        val emergency = widgetContent(context, Language.Russian, home, failed.copy(emergencyAt = now), now)
        assertTrue(emergency.slots.isEmpty())
        assertEquals(context.getString(R.string.emergency_message), emergency.detail)
    }

    @Test
    fun widgetArmsTheNextLocalTransitionWithAndWithoutExactAccess() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val widgets = WidgetStore(context)
        shadowOf(widgets.manager).addBoundWidget(42, AppWidgetProviderInfo().apply { provider = widgets.component })
        widgets.save(42, WidgetStyle(home.id))
        val store = DeviceStore(context)
        store.places(listOf(home))
        val instant = Instant.now()
        val date = instant.atZone(KyivZone).toLocalDate()
        val plan = DayForecast(date, completeDay(emptyList())!!, false, ScheduleSource.Koly,
            instant, instant.minusSeconds(7200))
        store.schedule(home.scheduleKey!!, ScheduleSnapshot(listOf(plan), failed = true))
        val alarm = shadowOf(context.getSystemService(AlarmManager::class.java))
        val record = context.getSharedPreferences("svitlo_widgets", Context.MODE_PRIVATE)
        for (precise in listOf(false, true, false)) {
            ShadowAlarmManager.setCanScheduleExactAlarms(precise)
            WidgetRuntime.refresh(context)
            assertEquals(kyivInstant(date, 1440).toEpochMilli(), alarm.peekNextScheduledAlarm()?.triggerAtMs)
            assertEquals(precise, record.getBoolean("refreshExact", false))
        }
    }

    @Test
    fun overnightOutageStaysContinuousButTheWidgetSwitchesChartsAtMidnight() {
        val context = widgetContext(ApplicationProvider.getApplicationContext(), Language.Russian)
        val date = now.atZone(KyivZone).toLocalDate()
        val first = DayForecast(date, completeDay(listOf(TimeSlot(1380, 1440, SlotKind.Off)))!!,
            false, ScheduleSource.Yasno, now, now)
        val next = first.copy(date = date.plusDays(1), slots = completeDay(listOf(TimeSlot(0, 150, SlotKind.Off)))!!)
        val plan = ScheduleSnapshot(listOf(first, next))
        val midnight = kyivInstant(date, 1440)
        fun widget(at: Instant) = widgetContent(context, Language.Russian, home, plan, at)
        assertNull(widget(now).detail)
        val evening = widget(midnight.minusSeconds(1800))
        assertEquals("Отключение до 02:30", evening.status.title)
        val style = WidgetStyle(home.id, WidgetTone.Graphite)
        val view = WidgetRuntime.views(context, 43, home, style, style.palette(context, Appearance.Dark),
            evening, 115f, 62f).apply(context, null)
        val title = view.findViewById<TextView>(R.id.widget_status)
        assertEquals("Нет до 02:30", title.text.toString())
        assertEquals(evening.status.title, title.contentDescription)
        assertEquals("По графику · ещё 3 ч", evening.status.subtitle)
        assertEquals(midnight, evening.nextRefresh)
        assertEquals("Отключение до 02:30", widget(midnight).status.title)
        assertEquals(next.slots, widget(midnight).slots)
        assertEquals(midnight.plusSeconds(9000), widget(midnight).nextRefresh)
        assertEquals(SlotKind.On, widget(midnight.plusSeconds(9000)).status.kind)
    }

    @Test
    fun overnightPowerOnlyContinuesIntoKnownMatchingHours() {
        val context = widgetContext(ApplicationProvider.getApplicationContext(), Language.English)
        val date = now.atZone(KyivZone).toLocalDate()
        val today = DayForecast(date, completeDay(emptyList())!!, false, ScheduleSource.Koly, now, now)
        fun status(kind: SlotKind?): String {
            val next = kind?.let { today.copy(date = date.plusDays(1), slots = listOf(TimeSlot(0, 240, it))) }
            val plan = ScheduleSnapshot(listOfNotNull(today, next))
            return scheduleStatus(context, home, plan, false, now).title
        }
        assertEquals("Power until 04:00", status(SlotKind.On))
        assertEquals("Power until 24:00", status(SlotKind.Off))
        assertEquals("Power until 24:00", status(SlotKind.Unknown))
        assertEquals("Power until 24:00", status(null))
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
