package ua.svitlo.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant
import java.util.Locale
import kotlin.math.roundToInt

internal enum class WidgetTone(val label: Int) {
    System(R.string.theme_system), Graphite(R.string.widget_graphite), Cream(R.string.widget_cream),
    Sage(R.string.widget_sage), Blue(R.string.widget_blue), Lavender(R.string.widget_lavender);

    fun palette(context: Context, appearance: Appearance): WidgetPalette = when (this) {
        System -> {
            val dark = isDark(appearance, context.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
            if (Build.VERSION.SDK_INT >= 31 && appearance == Appearance.System) {
                val scheme = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                WidgetPalette(scheme.surfaceContainer.toArgb(), scheme.onSurface.toArgb())
            } else (if (dark) Graphite else Cream).palette(context, appearance)
        }
        Graphite -> WidgetPalette(0xFF222526.toInt(), 0xFFF1F3F0.toInt())
        Cream -> WidgetPalette(0xFFF5EEE1.toInt(), 0xFF302820.toInt())
        Sage -> WidgetPalette(0xFFDCE7D9.toInt(), 0xFF243229.toInt())
        Blue -> WidgetPalette(0xFFDAE5F4.toInt(), 0xFF23364D.toInt())
        Lavender -> WidgetPalette(0xFFEAE0F1.toInt(), 0xFF392D46.toInt())
    }
}

internal data class WidgetPalette(val background: Int, val ink: Int) {
    fun surface(opacity: Int) = (background and 0xFFFFFF) or ((255 * opacity / 100) shl 24)

    fun fill(kind: SlotKind) = when (kind) {
        SlotKind.On -> 0xFFA1B99F.toInt()
        SlotKind.Off -> 0xFFE6AD82.toInt()
        SlotKind.Possible -> 0xFFC4B9D0.toInt()
        SlotKind.Unknown -> 0xFF9B9A96.toInt()
    }
}

internal enum class WidgetLayout(val label: Int) {
    Auto(R.string.widget_auto), Compact(R.string.widget_compact), Standard(R.string.widget_standard),
    Expanded(R.string.widget_expanded);

    fun fit(width: Float, height: Float): WidgetLayout {
        val available = when {
            width >= 150 && height >= 112 -> Expanded
            width >= 125 && height >= 76 -> Standard
            else -> Compact
        }
        return if (this == Auto || ordinal > available.ordinal) available else this
    }
}

internal data class WidgetStyle(
    val placeId: String? = null,
    val tone: WidgetTone = WidgetTone.System,
    val opacity: Int = 100,
    val layout: WidgetLayout = WidgetLayout.Auto,
    val showLabel: Boolean = true,
) {
    fun place(places: List<Place>) = if (placeId == null) places.firstOrNull() else places.firstOrNull { it.id == placeId }

    fun encode() = JSONObject().put("place", placeId).put("tone", tone.name).put("opacity", opacity)
        .put("layout", layout.name).put("showLabel", showLabel).toString()

    companion object {
        const val MinimumOpacity = 60

        fun decode(value: String): WidgetStyle {
            val json = JSONObject(value)
            return WidgetStyle(
                json.optString("place").takeIf(String::isNotBlank),
                WidgetTone.entries.firstOrNull { it.name == json.optString("tone") } ?: WidgetTone.System,
                json.optInt("opacity", 100).coerceIn(MinimumOpacity, 100),
                WidgetLayout.entries.firstOrNull { it.name == json.optString("layout") } ?: WidgetLayout.Auto,
                json.optBoolean("showLabel", true),
            )
        }
    }
}

internal class WidgetStore(context: Context) {
    private val prefs = context.getSharedPreferences("svitlo_widgets", Context.MODE_PRIVATE)
    val manager: AppWidgetManager = AppWidgetManager.getInstance(context)
    val component = ComponentName(context, ScheduleWidgetProvider::class.java)

    fun ids(): IntArray = manager.getAppWidgetIds(component)

    private fun key(id: Int?) = id?.let { "widget/$it" } ?: "template"

    fun style(id: Int? = null): WidgetStyle = prefs.getString(key(id), null)?.let {
        runCatching { WidgetStyle.decode(it) }.getOrNull()
    } ?: if (id == null) WidgetStyle() else style()

    fun save(id: Int?, style: WidgetStyle) = prefs.edit().putString(key(id), style.encode()).apply()

    fun initialize(id: Int, places: List<Place>) {
        if (!prefs.contains(key(id))) {
            val defaults = style()
            save(id, defaults.copy(placeId = defaults.place(places)?.id))
        }
    }

    fun remove(id: Int) = prefs.edit().remove(key(id)).apply()
}

internal data class WidgetContent(
    val name: String,
    val status: StatusLine,
    val detail: String?,
    val slots: List<TimeSlot>,
    val cursor: Int?,
    val nextRefresh: Instant?,
)

internal fun widgetContext(context: Context, language: Language): Context = context.createConfigurationContext(
    Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language.tag)) },
)

internal fun widgetContent(
    context: Context, language: Language, place: Place?, snapshot: ScheduleSnapshot?, now: Instant,
): WidgetContent {
    if (place == null) return WidgetContent(context.getString(R.string.app_name),
        StatusLine(context.getString(R.string.widget_choose_address)), null, emptyList(), null, null)
    val local = now.atZone(KyivZone)
    val day = snapshot?.forDate(local.toLocalDate())?.takeUnless { it.isStale(now) }
    val emergency = snapshot?.hasEmergency(now) == true
    val minute = local.minuteOfDay()
    val status = scheduleStatus(context, place, snapshot, false, now)
    val slots = if (emergency) emptyList() else day?.slots.orEmpty()
    val nextOutage = slots.firstOrNull { it.start > minute && it.kind == SlotKind.Off }
    val detail = if (nextOutage != null && status.kind != SlotKind.Off) {
        context.getString(R.string.widget_outage_range, clockTime(nextOutage.start), clockTime(nextOutage.end))
    } else status.subtitle.takeIf { emergency }
    val midnight = local.toLocalDate().plusDays(1).atStartOfDay(KyivZone)
    val slotEnd = slots.firstOrNull { it.includes(minute) }?.end?.let { end ->
        local.toLocalDate().atTime(end / 60 % 24, end % 60).atZone(KyivZone)
            .takeIf { end < MinutesPerDay }?.toInstant()
    }
    val nextRefresh = listOfNotNull(midnight.toInstant(), slotEnd,
        day?.checkedAt?.plusSeconds(3601), snapshot?.emergencyAt?.plusSeconds(3601))
        .filter { it > now }.minOrNull().takeIf { place.scheduleKey != null }
    val name = listOfNotNull(place.displayName(language), place.group.takeIf { place.automaticLabel && !place.needsGroupReview })
        .joinToString(" · ")
    return WidgetContent(name, status, detail, slots, minute.takeIf { slots.isNotEmpty() }, nextRefresh)
}

internal object WidgetRuntime {
    const val RefreshAction = "ua.svitlo.app.action.REFRESH_WIDGET"

    fun trackedPlaces(context: Context, places: List<Place>): List<Place> {
        val widgets = WidgetStore(context)
        return widgets.ids().asSequence().mapNotNull { widgets.style(it).place(places) }.distinctBy(Place::id).toList()
    }

    @Synchronized
    fun refresh(context: Context, key: String? = null, rearm: Boolean = false) {
        val widgets = WidgetStore(context)
        val ids = widgets.ids()
        if (ids.isEmpty()) {
            armRefresh(context, null, rearm)
            return
        }
        val device = DeviceStore(context)
        val places = device.places()
        val language = device.language()
        val localized = widgetContext(context, language)
        val appearance = device.appearance()
        val now = Instant.now()
        val forecasts = device.schedules(places)
        var next: Instant? = null
        for (id in ids) {
            widgets.initialize(id, places)
            val style = widgets.style(id)
            val place = style.place(places)
            val content = widgetContent(localized, language, place, forecasts[place?.scheduleKey], now)
            content.nextRefresh?.let { if (next?.isBefore(it) != true) next = it }
            if (key == null || key == place?.scheduleKey) {
                val options = widgets.manager.getAppWidgetOptions(id)
                widgets.manager.updateAppWidget(id, renderSizes(localized, id, style, appearance, content, place, options))
            }
        }
        armRefresh(context, next, rearm)
    }

    private fun armRefresh(context: Context, next: Instant?, rearm: Boolean) {
        val prefs = context.getSharedPreferences("svitlo_widgets", Context.MODE_PRIVATE)
        val previous = prefs.getLong("refreshAt", 0L)
        val at = next?.toEpochMilli() ?: 0L
        if (previous == at && !rearm) return
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(context, 0,
            Intent(context, ScheduleWidgetProvider::class.java).setAction(RefreshAction), PendingIntent.FLAG_IMMUTABLE)
        if (at == 0L) alarms.cancel(intent) else alarms.setAndAllowWhileIdle(AlarmManager.RTC, at, intent)
        prefs.edit().putLong("refreshAt", at).apply()
    }

    @Suppress("DEPRECATION")
    private fun renderSizes(
        context: Context, id: Int, style: WidgetStyle, appearance: Appearance, content: WidgetContent,
        place: Place?, options: Bundle,
    ): RemoteViews {
        val sizes = if (Build.VERSION.SDK_INT >= 31)
            options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES).orEmpty() else emptyList()
        val measured = sizes.distinct().filter { it.width > 0 && it.height > 0 }.take(4)
        val palette = style.tone.palette(context, appearance)
        fun render(width: Float, height: Float) = views(context, id, place, style, palette, content, width, height)
        if (Build.VERSION.SDK_INT >= 31 && measured.isNotEmpty()) {
            return RemoteViews(measured.associateWith { render(it.width, it.height) })
        }
        val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 138).coerceAtLeast(1).toFloat()
        val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 76).coerceAtLeast(1).toFloat()
        val maxWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, minWidth.toInt()).toFloat()
        val maxHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, minHeight.toInt()).toFloat()
        return if (maxWidth > minWidth && maxHeight > minHeight) {
            RemoteViews(render(maxWidth, minHeight), render(minWidth, maxHeight))
        } else render(minWidth, minHeight)
    }

    internal fun views(
        context: Context, id: Int, place: Place?, style: WidgetStyle, palette: WidgetPalette, content: WidgetContent,
        width: Float, height: Float,
    ): RemoteViews {
        val layout = style.layout.fit(width, height)
        val tiny = height < 59 || width < 110
        val showTimeline = layout != WidgetLayout.Compact && content.slots.isNotEmpty()
        val expanded = layout == WidgetLayout.Expanded
        return RemoteViews(context.packageName, R.layout.schedule_widget).apply {
            setImageViewBitmap(R.id.widget_surface, surface(width, height, palette.surface(style.opacity)))
            setTextViewText(R.id.widget_name, if (style.showLabel) content.name else "")
            setTextViewText(R.id.widget_status, content.status.title)
            setTextViewText(R.id.widget_detail, content.detail)
            setTextViewTextSize(R.id.widget_status, TypedValue.COMPLEX_UNIT_SP,
                if (tiny) 12f else if (layout == WidgetLayout.Compact) 14f else 16f)
            setInt(R.id.widget_status, "setMaxLines", if (tiny || showTimeline) 1 else 2)
            for (view in listOf(R.id.widget_name, R.id.widget_status, R.id.widget_settings, R.id.widget_start,
                R.id.widget_mid, R.id.widget_end, R.id.widget_detail)) setTextColor(view, palette.ink)
            setViewVisibility(R.id.widget_timeline, if (showTimeline) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.widget_scale, if (expanded && showTimeline) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.widget_detail, if (expanded && content.detail != null) View.VISIBLE else View.GONE)
            if (showTimeline) {
                setImageViewBitmap(R.id.widget_timeline, timeline(content.slots, content.cursor, palette))
                setContentDescription(R.id.widget_timeline, context.getString(R.string.chart_description))
            }
            setContentDescription(R.id.widget_settings, context.getString(R.string.widget_edit))
            val open = Intent(context, MainActivity::class.java).apply {
                data = Uri.parse("svitlo://widget/$id")
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                place?.let { putExtra(NotificationPlace, it.id) }
            }
            setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, id, open,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            setOnClickPendingIntent(R.id.widget_settings, PendingIntent.getActivity(context, id,
                widgetConfigIntent(context, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
    }

    private fun surface(width: Float, height: Float, color: Int): Bitmap {
        val scale = minOf(1f, 240f / width, 170f / height)
        val bitmap = Bitmap.createBitmap((width * scale).roundToInt().coerceAtLeast(1),
            (height * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val radius = 22f * scale
        Canvas(bitmap).drawRoundRect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(), radius, radius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        return bitmap
    }

    internal fun timeline(slots: List<TimeSlot>, cursor: Int?, palette: WidgetPalette): Bitmap {
        val width = 240f
        val height = 12f
        val bitmap = Bitmap.createBitmap(width.toInt(), height.toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.clipPath(Path().apply { addRoundRect(RectF(0f, 0f, width, height), 5f, 5f, Path.Direction.CW) })
        for (slot in slots) {
            val start = width * slot.start / MinutesPerDay
            val end = width * slot.end / MinutesPerDay
            paint.color = palette.fill(slot.kind)
            canvas.drawRect(start, 0f, end, height, paint)
            if (slot.kind == SlotKind.Off || slot.kind == SlotKind.Possible) {
                canvas.save()
                canvas.clipRect(start, 0f, end, height)
                paint.color = 0x60352923
                paint.strokeWidth = 1.3f
                var x = start - height
                while (x < end) {
                    canvas.drawLine(x, height, x + height, 0f, paint)
                    x += 5f
                }
                canvas.restore()
            }
        }
        cursor?.let {
            val x = (width * it / MinutesPerDay).coerceIn(2f, width - 2f)
            paint.color = 0xFF231E1B.toInt()
            canvas.drawRect(x - 1.5f, 0f, x + 1.5f, height, paint)
            paint.color = Color.WHITE
            canvas.drawRect(x - 0.6f, 0f, x + 0.6f, height, paint)
        }
        return bitmap
    }
}

class ScheduleWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == WidgetRuntime.RefreshAction) runUpdate(context) { WidgetRuntime.refresh(it, rearm = true) }
        else super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = runUpdate(context) {
        WidgetRuntime.refresh(it)
        ReminderRuntime.configure(it)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        runUpdate(context) { WidgetRuntime.refresh(it) }

    override fun onDeleted(context: Context, ids: IntArray) = runUpdate(context) {
        ids.forEach(WidgetStore(it)::remove)
        WidgetRuntime.refresh(it)
        ReminderRuntime.configure(it)
    }

    private fun runUpdate(context: Context, action: (Context) -> Unit) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                action(context.applicationContext)
            } finally {
                pending?.finish()
            }
        }
    }
}
