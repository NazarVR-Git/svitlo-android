package ua.svitlo.app

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.Duration
import java.time.Instant

internal data class StatusLine(
    val title: String,
    val subtitle: String? = null,
    val kind: SlotKind = SlotKind.Unknown,
    val until: Int? = null,
)

@Composable
internal fun statusLine(
    place: Place,
    snapshot: ScheduleSnapshot?,
    pending: Boolean,
    now: Instant,
): StatusLine = scheduleStatus(LocalContext.current, place, snapshot, pending, now)

internal fun scheduleStatus(
    context: Context,
    place: Place,
    snapshot: ScheduleSnapshot?,
    pending: Boolean,
    now: Instant,
): StatusLine {
    if (place.needsGroupReview) return StatusLine(context.getString(R.string.status_group_review))
    if (place.group == null) return StatusLine(context.getString(R.string.status_no_group))
    if (snapshot?.hasEmergency(now) == true) {
        return StatusLine(context.getString(R.string.emergency), context.getString(R.string.emergency_message), SlotKind.Off)
    }
    val localNow = now.atZone(KyivZone)
    val day = snapshot?.forDate(localNow.toLocalDate())
    if (day == null) {
        return StatusLine(context.getString(when {
            pending -> R.string.status_pending
            snapshot?.failed == true -> R.string.status_error
            else -> R.string.status_no_data
        }))
    }
    val minute = localNow.minuteOfDay()
    val slot = day.current(minute) ?: return StatusLine(context.getString(R.string.status_no_data))
    val end = snapshot.periodEnd(day, slot)
    if (day.noScheduledOutages && end == MinutesPerDay) {
        return StatusLine(context.getString(R.string.no_schedules), kind = SlotKind.On)
    }
    val title = when (slot.kind) {
        SlotKind.On -> R.string.power_until
        SlotKind.Off -> R.string.outage_until
        SlotKind.Possible -> R.string.possible_until
        SlotKind.Unknown -> return StatusLine(context.getString(R.string.status_no_data))
    }
    val currentMinute = localNow.withSecond(0).withNano(0).toInstant()
    val minutes = Duration.between(currentMinute, kyivInstant(day.date, end)).toMinutes().toInt()
    val remaining = durationText(context, minutes.coerceAtLeast(0))
    return StatusLine(context.getString(title, periodEndText(end)),
        context.getString(R.string.planned_remaining, remaining), slot.kind, end)
}

private fun durationText(context: Context, minutes: Int): String {
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        hours == 0 -> context.getString(R.string.duration_minutes, rest)
        rest == 0 -> context.getString(R.string.duration_hours, hours)
        else -> context.getString(R.string.duration_hours_minutes, hours, rest)
    }
}

@Composable
internal fun StatusDot(kind: SlotKind, modifier: Modifier = Modifier) {
    val colors = LocalStatusColors.current
    Box(modifier.size(9.dp).background(colors.fill(kind), CircleShape))
}

@Composable
internal fun SegmentPicker(labels: List<String>, selected: Int, onChoose: (Int) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(scheme.surfaceContainer)
            .selectableGroup().padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val active = selected == index
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(11.dp))
                    .background(if (active) scheme.surfaceContainerHighest else Color.Transparent)
                    .selectable(active, role = Role.Tab, onClick = { onChoose(index) })
                    .padding(horizontal = 5.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) scheme.onSurface else scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
internal fun Timeline(slots: List<TimeSlot>, cursor: Int?, compact: Boolean, modifier: Modifier = Modifier) {
    val colors = LocalStatusColors.current
    val ink = MaterialTheme.colorScheme.onSurface
    val labels = if (compact) listOf("00", "12", "24") else listOf("00", "06", "12", "18", "24")
    val description = stringResource(R.string.chart_description)
    androidx.compose.foundation.layout.Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(if (compact) 19.dp else 23.dp)
            .semantics { contentDescription = description }) {
            if (size.width == 0f) return@Canvas
            val chartHeight = if (compact) 11.dp.toPx() else 13.dp.toPx()
            val top = (size.height - chartHeight) / 2
            val bottom = top + chartHeight
            val chart = Path().apply {
                addRoundRect(RoundRect(Rect(0f, top, size.width, bottom), CornerRadius(chartHeight / 2)))
            }
            clipPath(chart) {
                slots.forEach { slot ->
                    val left = size.width * slot.start / MinutesPerDay
                    val right = size.width * slot.end / MinutesPerDay
                    drawRect(colors.fill(slot.kind), Offset(left, top), Size(right - left, chartHeight))
                    val hatch = when (slot.kind) {
                        SlotKind.Off -> colors.offHatch
                        SlotKind.Possible -> colors.possibleHatch
                        else -> null
                    }
                    hatch?.let { drawHatch(it, left, right, top, bottom) }
                }
            }
            if (cursor != null) {
                val x = (size.width * cursor / MinutesPerDay).coerceIn(1.dp.toPx(), size.width - 1.dp.toPx())
                drawLine(ink, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5.dp.toPx())
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            labels.forEach { label ->
                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun SlotMarker(kind: SlotKind, modifier: Modifier = Modifier) {
    val colors = LocalStatusColors.current
    Canvas(modifier.size(width = 7.dp, height = 31.dp)) {
        val shape = Path().apply {
            addRoundRect(RoundRect(Rect(0f, 0f, size.width, size.height), CornerRadius(size.width / 2)))
        }
        clipPath(shape) {
            drawRect(colors.fill(kind))
            if (kind == SlotKind.Off || kind == SlotKind.Possible) {
                val ink = if (kind == SlotKind.Off) colors.offHatch else colors.possibleHatch
                drawHatch(ink, 0f, size.width, 0f, size.height)
            }
        }
    }
}

private fun DrawScope.drawHatch(ink: Color, left: Float, right: Float, top: Float, bottom: Float) {
    val height = bottom - top
    clipRect(left, top, right, bottom) {
        val spacing = 5.dp.toPx()
        var x = left - height
        while (x <= right) {
            drawLine(ink.copy(alpha = 0.73f), Offset(x, bottom), Offset(x + height, top), 0.65.dp.toPx())
            x += spacing
        }
    }
}
