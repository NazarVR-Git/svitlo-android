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
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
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
import androidx.core.graphics.ColorUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant
import java.util.Locale
import java.util.UUID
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
            width >= 145 && height >= 98 -> Expanded
            width >= 115 && height >= 62 -> Standard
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
    val customColor: Int? = null,
) {
    fun place(places: List<Place>) = if (placeId == null) places.firstOrNull() else places.firstOrNull { it.id == placeId }

    fun palette(context: Context, appearance: Appearance): WidgetPalette {
        val color = customColor ?: return tone.palette(context, appearance)
        val ink = if (ColorUtils.calculateLuminance(color) >= 0.179) Color.BLACK else Color.WHITE
        return WidgetPalette(color, ink)
    }

    fun encode() = JSONObject().put("place", placeId).put("tone", tone.name).put("opacity", opacity)
        .put("layout", layout.name).put("showLabel", showLabel).put("customColor", customColor).toString()

    companion object {
        fun decode(value: String): WidgetStyle {
            val json = JSONObject(value)
            return WidgetStyle(
                json.optString("place").takeIf(String::isNotBlank),
                WidgetTone.entries.firstOrNull { it.name == json.optString("tone") } ?: WidgetTone.System,
                json.optInt("opacity", 100).coerceIn(0, 100),
                WidgetLayout.entries.firstOrNull { it.name == json.optString("layout") } ?: WidgetLayout.Auto,
                json.optBoolean("showLabel", true),
                (json.opt("customColor") as? Number)?.toInt()?.or(0xFF000000.toInt()),
            )
        }
    }
}

internal class WidgetStore(context: Context) {
    private val prefs = context.getSharedPreferences("svitlo_widgets", Context.MODE_PRIVATE)
    val manager: AppWidgetManager = AppWidgetManager.getInstance(context)
    val component = ComponentName(context, ScheduleWidgetProvider::class.java)

    fun ids(): IntArray = manager.getAppWidgetIds(component)
    fun hasStyle(id: Int) = prefs.contains(key(id))

    private fun key(id: Int?) = id?.let { "widget/$it" } ?: "template"

    fun style(id: Int? = null): WidgetStyle = prefs.getString(key(id), null)?.let {
        runCatching { WidgetStyle.decode(it) }.getOrNull()
    } ?: if (id == null) WidgetStyle() else style()

    fun save(id: Int?, style: WidgetStyle) = synchronized(prefs) {
        prefs.edit().putString(key(id), style.encode()).apply()
    }

    fun initialize(id: Int, places: List<Place>) = synchronized(prefs) {
        if (!hasStyle(id)) {
            val defaults = style()
            save(id, defaults.copy(placeId = defaults.place(places)?.id))
        }
    }

    fun remove(id: Int) = synchronized(prefs) { prefs.edit().remove(key(id)).apply() }

    fun requestPin(context: Context, style: WidgetStyle): Boolean {
        if (!manager.isRequestPinAppWidgetSupported) return false
        val confirmation = Intent(context, ScheduleWidgetProvider::class.java).apply {
            action = WidgetRuntime.PinAction
            data = Uri.parse("svitlo://widget-pin/${UUID.randomUUID()}")
            putExtra(WidgetRuntime.PinStyle, style.encode())
        }
        val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val callback = PendingIntent.getBroadcast(context, 0, confirmation, PendingIntent.FLAG_ONE_SHOT or mutable)
        val requested = runCatching { manager.requestPinAppWidget(component, null, callback) }.getOrDefault(false)
        if (!requested) callback.cancel()
        return requested
    }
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
    val date = local.toLocalDate()
    val day = snapshot?.forDate(date)
    val emergency = snapshot?.hasEmergency(now) == true
    val minute = local.minuteOfDay()
    val status = scheduleStatus(context, place, snapshot, false, now)
    val slots = if (emergency) emptyList() else day?.slots.orEmpty()
    val detail = status.subtitle.takeIf { emergency }
    // Even a continuous overnight period needs a new timeline at midnight.
    val slotEnd = slots.firstOrNull { it.includes(minute) }?.end?.let { kyivInstant(date, it) }
    val nextRefresh = listOfNotNull(kyivInstant(date, MinutesPerDay), slotEnd,
        snapshot?.emergencyAt?.plusSeconds(3601))
        .filter { it > now }.minOrNull().takeIf { place.scheduleKey != null }
    val name = listOfNotNull(place.displayName(language), place.group.takeIf { place.automaticLabel && !place.needsGroupReview })
        .joinToString(" · ")
    return WidgetContent(name, status, detail, slots, minute.takeIf { slots.isNotEmpty() }, nextRefresh)
}

internal object WidgetRuntime {
    const val RefreshAction = "ua.svitlo.app.action.REFRESH_WIDGET"
    const val PinAction = "ua.svitlo.app.action.WIDGET_PINNED"
    const val PinStyle = "widgetStyle"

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
        val previous = context.getSharedPreferences("svitlo_widgets", Context.MODE_PRIVATE).getLong("refreshAt", 0L)
        val overdue = previous <= now.toEpochMilli()
        val forecasts = device.schedules(places)
        var next: Instant? = null
        for (id in ids) {
            widgets.initialize(id, places)
            val style = widgets.style(id)
            val place = style.place(places)
            val content = widgetContent(localized, language, place, forecasts[place?.scheduleKey], now)
            content.nextRefresh?.let { if (next?.isBefore(it) != true) next = it }
            if (overdue || key == null || key == place?.scheduleKey) {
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
        val exact = at != 0L && canSchedulePrecisely(context)
        if (previous == at && !rearm && prefs.getBoolean("refreshExact", false) == exact) return
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(context, 0,
            Intent(context, ScheduleWidgetProvider::class.java).setAction(RefreshAction), PendingIntent.FLAG_IMMUTABLE)
        val usedExact = if (at == 0L) {
            alarms.cancel(intent)
            false
        } else armScheduleAlarm(alarms, AlarmManager.RTC, at, intent, exact)
        prefs.edit().putLong("refreshAt", at).putBoolean("refreshExact", usedExact).apply()
    }

    @Suppress("DEPRECATION")
    private fun renderSizes(
        context: Context, id: Int, style: WidgetStyle, appearance: Appearance, content: WidgetContent,
        place: Place?, options: Bundle,
    ): RemoteViews {
        val sizes = if (Build.VERSION.SDK_INT >= 31)
            options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES).orEmpty() else emptyList()
        val measured = sizes.distinct().filter { it.width > 0 && it.height > 0 }.take(4)
        val palette = style.palette(context, appearance)
        fun render(width: Float, height: Float) = views(context, id, place, style, palette, content, width, height)
        if (Build.VERSION.SDK_INT >= 31 && measured.isNotEmpty()) {
            return RemoteViews(measured.associateWith { render(it.width, it.height) })
        }
        val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 115).coerceAtLeast(1).toFloat()
        val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 62).coerceAtLeast(1).toFloat()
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
        val tiny = height < 54 || width < 110
        val showTimeline = layout != WidgetLayout.Compact && content.slots.isNotEmpty()
        val expanded = layout == WidgetLayout.Expanded
        return RemoteViews(context.packageName, R.layout.schedule_widget).apply {
            setInt(android.R.id.background, "setColorFilter", palette.background)
            setInt(android.R.id.background, "setImageAlpha", Color.alpha(palette.surface(style.opacity)))
            setTextViewText(R.id.widget_name, content.name)
            setViewVisibility(R.id.widget_name, if (style.showLabel) View.VISIBLE else View.GONE)
            val size = if (tiny) 12f else if (layout == WidgetLayout.Compact) 14f else 16f
            val status = content.status
            val metrics = context.resources.displayMetrics
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, metrics)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            val available = (width - 22).coerceAtLeast(1f) * metrics.density
            val shorten = status.until != null && paint.measureText(status.title) > available
            val title = if (shorten) compactTitle(context, status) else status.title
            val scale = if (shorten) (available / paint.measureText(title)).coerceAtMost(1f) else 1f
            setTextViewText(R.id.widget_status, title)
            setContentDescription(R.id.widget_status, status.title)
            setTextViewText(R.id.widget_detail, content.detail)
            setTextViewTextSize(R.id.widget_status, TypedValue.COMPLEX_UNIT_SP, (size * scale).coerceAtLeast(10f))
            setInt(R.id.widget_status, "setMaxLines", if (tiny || showTimeline) 1 else 2)
            for (view in listOf(R.id.widget_name, R.id.widget_status, R.id.widget_start,
                R.id.widget_mid, R.id.widget_end, R.id.widget_detail)) setTextColor(view, palette.ink)
            setViewVisibility(R.id.widget_timeline, if (showTimeline) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.widget_scale, if (expanded && showTimeline) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.widget_detail, if (expanded && content.detail != null) View.VISIBLE else View.GONE)
            if (showTimeline) {
                val pixels = context.resources.displayMetrics.density * (width - 20)
                val chartHeight = context.resources.getDimensionPixelSize(R.dimen.widget_chart_height)
                setImageViewBitmap(R.id.widget_timeline, timeline(content.slots, content.cursor, palette,
                    pixels.roundToInt(), chartHeight))
                setContentDescription(R.id.widget_timeline, context.getString(R.string.chart_description))
            }
            val open = Intent(context, MainActivity::class.java).apply {
                data = Uri.parse("svitlo://widget/$id")
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                place?.let { putExtra(NotificationPlace, it.id) }
            }
            setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, id, open,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
    }

    private fun compactTitle(context: Context, status: StatusLine): String {
        val end = status.until ?: return status.title
        val time = periodEndText(end)
        val label = when (status.kind) {
            SlotKind.On -> R.string.widget_on_until
            SlotKind.Off -> R.string.widget_off_until
            SlotKind.Possible -> R.string.widget_possible_until
            SlotKind.Unknown -> return status.title
        }
        return context.getString(label, time)
    }

    internal fun timeline(slots: List<TimeSlot>, cursor: Int?, palette: WidgetPalette, pixelWidth: Int, pixelHeight: Int): Bitmap {
        val width = pixelWidth.coerceIn(1, 1200).toFloat()
        val height = pixelHeight.coerceIn(1, 48).toFloat()
        val radius = height / 2
        val segments = Bitmap.createBitmap(width.toInt(), height.toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(segments)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(palette.fill(SlotKind.Unknown))
        for (slot in slots) {
            val start = (width * slot.start / MinutesPerDay).roundToInt().toFloat()
            val end = (width * slot.end / MinutesPerDay).roundToInt().toFloat()
            paint.color = palette.fill(slot.kind)
            canvas.drawRect(start, 0f, end, height, paint)
            if (slot.kind == SlotKind.Off || slot.kind == SlotKind.Possible) {
                canvas.save()
                canvas.clipRect(start, 0f, end, height)
                paint.color = 0x60352923
                paint.strokeWidth = (height * 0.085f).coerceAtLeast(1f)
                var x = start - height
                while (x < end) {
                    canvas.drawLine(x, height, x + height, 0f, paint)
                    x += (height * 0.56f).coerceAtLeast(2f)
                }
                canvas.restore()
            }
        }
        cursor?.let {
            val margin = minOf(height / 5, width / 2)
            val x = (width * it / MinutesPerDay).coerceIn(margin, width - margin).roundToInt().toFloat()
            paint.color = 0xFF231E1B.toInt()
            canvas.drawRect(x - height / 10, 0f, x + height / 10, height, paint)
            paint.color = Color.WHITE
            canvas.drawRect(x - height / 24, 0f, x + height / 24, height, paint)
        }
        val rounded = Bitmap.createBitmap(width.toInt(), height.toInt(), Bitmap.Config.ARGB_8888)
        paint.color = Color.WHITE
        paint.shader = BitmapShader(segments, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        Canvas(rounded).drawRoundRect(0f, 0f, width, height, radius, radius, paint)
        return rounded
    }
}

class ScheduleWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            WidgetRuntime.RefreshAction -> runUpdate(context) { WidgetRuntime.refresh(it, rearm = true) }
            WidgetRuntime.PinAction -> {
                val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                val widgets = WidgetStore(context)
                val style = intent.getStringExtra(WidgetRuntime.PinStyle)?.let { runCatching { WidgetStyle.decode(it) }.getOrNull() }
                if (style != null && id in widgets.ids()) {
                    widgets.save(id, style)
                    runUpdate(context) {
                        WidgetRuntime.refresh(it)
                        ReminderRuntime.configure(it)
                    }
                }
            }
            else -> super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = runUpdate(context) {
        WidgetRuntime.refresh(it, rearm = true)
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
