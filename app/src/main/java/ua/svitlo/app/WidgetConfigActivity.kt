package ua.svitlo.app

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import kotlin.math.roundToInt

internal fun widgetConfigIntent(context: Context, id: Int? = null, placeId: String? = null) =
    Intent(context, WidgetConfigActivity::class.java).apply {
        id?.let { putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, it) }
        placeId?.let { putExtra(NotificationPlace, it) }
    }

class WidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        val widgets = WidgetStore(this)
        val device = DeviceStore(this)
        val requestedId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val id = requestedId.takeIf { it != AppWidgetManager.INVALID_APPWIDGET_ID }
        if ((id != null && widgets.manager.getAppWidgetInfo(id)?.provider != widgets.component && id !in widgets.ids()) ||
            (id == null && intent.action == AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)) {
            finish()
            return
        }
        enableEdgeToEdge()
        val places = device.places()
        val language = device.language()
        val appearance = device.appearance()
        val placeId = intent.getStringExtra(NotificationPlace)?.takeIf { requested -> places.any { it.id == requested } }
        val initial = widgets.style(id).let { if (id == null && placeId != null) it.copy(placeId = placeId) else it }
        val installed = if (id == null) widgets.ids().map { it to widgets.style(it).place(places) }
            .filter { placeId == null || it.second?.id == placeId } else emptyList()
        val schedules = device.schedules(places)
        val canPin = widgets.manager.isRequestPinAppWidgetSupported

        setContent {
            val configuration = LocalConfiguration.current
            val localized = remember(configuration) { widgetContext(this, language) }
            val dark = isDark(appearance, isSystemInDarkTheme())
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            CompositionLocalProvider(LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration) {
                SvitloTheme(appearance) {
                    WidgetEditor(initial, id != null, places, language, appearance, schedules,
                        installed = installed,
                        onBack = ::finish,
                        onEdit = { startActivity(widgetConfigIntent(this, it)) },
                        onPin = if (id == null && canPin) { style ->
                            widgets.save(null, style)
                            val requested = runCatching { widgets.manager.requestPinAppWidget(widgets.component, null, null) }
                                .getOrDefault(false)
                            Toast.makeText(localized, if (requested) R.string.widget_pin_requested else R.string.widget_pin_tip,
                                Toast.LENGTH_SHORT).show()
                        } else null,
                        onSave = { style ->
                            widgets.save(id, style)
                            if (id != null) {
                                // Update the host before returning the initial configuration result.
                                lifecycleScope.launch {
                                    withContext(Dispatchers.IO) {
                                        WidgetRuntime.refresh(applicationContext)
                                        ReminderRuntime.configure(applicationContext)
                                    }
                                    setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                                    finish()
                                }
                            } else finish()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun WidgetEditor(
    initial: WidgetStyle,
    editing: Boolean,
    places: List<Place>,
    language: Language,
    appearance: Appearance,
    schedules: Map<String, ScheduleSnapshot>,
    installed: List<Pair<Int, Place?>>,
    onBack: () -> Unit,
    onEdit: (Int) -> Unit,
    onPin: ((WidgetStyle) -> Unit)?,
    onSave: (WidgetStyle) -> Unit,
) {
    val context = LocalContext.current
    var encoded by rememberSaveable { mutableStateOf(initial.encode()) }
    val style = remember(encoded) { WidgetStyle.decode(encoded) }
    fun update(value: WidgetStyle) { encoded = value.encode() }
    var choosingAddress by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val place = style.place(places)
    val preview = remember(context, place, schedules) {
        widgetContent(context, language, place, schedules[place?.scheduleKey], Instant.now())
    }
    val theme = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(), color = theme.background) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BackButton(onBack)
                Text(stringResource(if (editing) R.string.widget_edit else R.string.widgets),
                    style = MaterialTheme.typography.headlineMedium)
            }
            WidgetPreview(style, style.tone.palette(context, appearance), preview)
            if (places.isEmpty()) {
                Text(stringResource(R.string.widget_empty), color = theme.onSurfaceVariant)
            } else {
                LinkRow(place?.let { widgetAddress(it, language) } ?: stringResource(R.string.widget_choose_address)) {
                    choosingAddress = true
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.widget_color), style = MaterialTheme.typography.titleMedium)
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    WidgetTone.entries.chunked(3).forEach { tones ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            tones.forEach { tone ->
                                val palette = tone.palette(context, appearance)
                                val selected = tone == style.tone
                                val shape = RoundedCornerShape(16.dp)
                                Column(Modifier.weight(1f).heightIn(min = 64.dp).clip(shape)
                                    .background(Color(palette.background))
                                    .border(1.dp, if (selected) Color(palette.ink) else Color.Transparent, shape)
                                    .selectable(selected, role = Role.RadioButton) { update(style.copy(tone = tone)) }
                                    .padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center) {
                                    Box(Modifier.size(21.dp), contentAlignment = Alignment.Center) {
                                        if (selected) Icon(Icons.Outlined.Check, null, tint = Color(palette.ink))
                                        else Box(Modifier.size(9.dp).background(Color(palette.ink), CircleShape))
                                    }
                                    Text(stringResource(tone.label), style = MaterialTheme.typography.labelMedium,
                                        textAlign = TextAlign.Center, color = Color(palette.ink))
                                }
                            }
                        }
                    }
                }
            }
            Column {
                Text(stringResource(R.string.widget_opacity, style.opacity), style = MaterialTheme.typography.titleMedium)
                Slider(style.opacity.toFloat(), { update(style.copy(opacity = it.roundToInt())) },
                    valueRange = WidgetStyle.MinimumOpacity.toFloat()..100f, modifier = Modifier.fillMaxWidth())
            }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(stringResource(R.string.widget_size), style = MaterialTheme.typography.titleMedium)
                SegmentPicker(WidgetLayout.entries.map { stringResource(it.label) }, style.layout.ordinal,
                    { update(style.copy(layout = WidgetLayout.entries[it])) })
                Text(stringResource(R.string.widget_size_hint), style = MaterialTheme.typography.bodySmall,
                    color = theme.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.widget_show_label), Modifier.weight(1f))
                Switch(style.showLabel, { update(style.copy(showLabel = it)) })
            }
            val chosen = style.copy(placeId = place?.id)
            Button(onClick = {
                saving = true
                onSave(chosen)
            }, modifier = Modifier.fillMaxWidth(), enabled = !saving) {
                Text(stringResource(R.string.save_address))
            }
            if (!editing) {
                if (onPin != null) OutlinedButton(onClick = { onPin(chosen) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.widget_add))
                }
                else Text(stringResource(R.string.widget_pin_tip), color = theme.onSurfaceVariant)
                if (installed.isNotEmpty()) {
                    HorizontalDivider(color = theme.outlineVariant)
                    Text(stringResource(R.string.widget_existing), style = MaterialTheme.typography.titleMedium)
                    installed.sortedBy { it.first }.forEachIndexed { index, (id, selected) ->
                        val name = selected?.let { widgetAddress(it, language) } ?: stringResource(R.string.widget_choose_address)
                        LinkRow(stringResource(R.string.widget_current, index + 1, name)) { onEdit(id) }
                    }
                }
            }
        }
    }
    if (choosingAddress) AlertDialog(onDismissRequest = { choosingAddress = false },
        title = { Text(stringResource(R.string.widget_choose_address)) },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()).selectableGroup()) {
                places.forEach { item ->
                    val selected = place?.id == item.id
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton) {
                        update(style.copy(placeId = item.id))
                        choosingAddress = false
                    }, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected, onClick = null)
                        Text(widgetAddress(item, language), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { choosingAddress = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
}

private fun widgetAddress(place: Place, language: Language) =
    listOfNotNull(place.displayName(language), place.group.takeUnless { place.needsGroupReview }).joinToString(" · ")

@Composable
private fun WidgetPreview(style: WidgetStyle, palette: WidgetPalette, content: WidgetContent) {
    val layout = if (style.layout == WidgetLayout.Auto) WidgetLayout.Expanded else style.layout
    val ink = Color(palette.ink)
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(12.dp)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(dimensionResource(R.dimen.widget_corner_radius)))
            .background(Color(palette.surface(style.opacity))).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (style.showLabel) {
                Text(content.name, color = ink,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(content.status.title, color = ink, fontWeight = FontWeight.SemiBold)
            if (layout != WidgetLayout.Compact && content.slots.isNotEmpty()) {
                val chart = remember(content, palette) { WidgetRuntime.timeline(content.slots, content.cursor, palette).asImageBitmap() }
                Image(chart, stringResource(R.string.chart_description), Modifier.fillMaxWidth().height(8.dp),
                    contentScale = ContentScale.FillBounds)
                if (layout == WidgetLayout.Expanded) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    for (time in listOf("00", "12", "24")) Text(time, color = ink, style = MaterialTheme.typography.labelMedium)
                }
            }
            if (layout == WidgetLayout.Expanded && content.detail != null) {
                Text(content.detail, color = ink, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
