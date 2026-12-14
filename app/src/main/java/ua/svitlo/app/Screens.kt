package ua.svitlo.app

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

private val UpdatedFormat = DateTimeFormatter.ofPattern("dd.MM · HH:mm", Locale.ROOT)

@Composable
private fun regionAndQueue(place: Place, language: Language, detailed: Boolean): String {
    val operator = when (place.operatorId) {
        "dtek-dnem" -> if (language == Language.English) "DTEK" else "ДТЕК"
        "cek" -> if (language == Language.English) "CEK" else "ЦЕК"
        else -> null
    }
    val group = place.group?.takeUnless { place.needsGroupReview }?.let {
        if (detailed && operator != null) it else stringResource(R.string.queue_value, it)
    }
    return listOfNotNull(place.region.shortName(language), operator, group).joinToString(" · ")
}

@Composable
internal fun AddressesScreen(
    state: AppState,
    now: Instant,
    bottom: Dp,
    onRefresh: () -> Unit,
    onAdd: () -> Unit,
    onOpen: (Place) -> Unit,
    selectedId: String? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val lastCheck = state.schedules.values.mapNotNull { it.lastChecked }.maxOrNull()
    val localDate = now.atZone(KyivZone)
    Page(
        bottom = bottom,
        maxWidth = 680.dp,
        header = {
            Heading(stringResource(R.string.my_addresses), compact = selectedId != null) {
                if (state.places.any { it.scheduleKey != null }) {
                    RefreshButton(state.pending.isNotEmpty(), onRefresh)
                }
            }
        },
    ) {
        if (state.places.isEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(top = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.empty_addresses), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(R.string.empty_caption), color = scheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Button(onClick = onAdd) { Text(stringResource(R.string.add_address)) }
                }
            }
        } else {
            if (lastCheck != null || state.pending.isNotEmpty()) {
                item {
                    val label = if (lastCheck == null || state.pending.isNotEmpty() && state.refreshNotice == null) stringResource(R.string.refreshing) else {
                        stringResource(R.string.checked_at, clockTime(lastCheck.atZone(KyivZone).minuteOfDay()))
                    }
                    Text(label, style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 9.dp))
                }
            }
            items(state.places, key = { it.id }) { place ->
                val snapshot = state.schedule(place)
                val status = statusLine(place, snapshot, place.scheduleKey in state.pending, now)
                val plan = snapshot?.forDate(localDate.toLocalDate())
                val card = if (selectedId == null) Modifier.clickable(role = Role.Button) { onOpen(place) } else {
                    val selected = place.id == selectedId
                    Modifier.clip(RoundedCornerShape(16.dp))
                        .background(if (selected) scheme.surfaceContainerHigh else Color.Transparent)
                        .selectable(selected, role = Role.Tab) { onOpen(place) }
                        .padding(horizontal = 12.dp)
                }
                Column(Modifier.fillMaxWidth().then(card).padding(top = 16.dp, bottom = 18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        PlaceHeading(place, state.language, Modifier.weight(1f), subtitleLines = if (selectedId == null) 1 else 2)
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = scheme.onSurfaceVariant)
                    }
                    Row(
                        Modifier.padding(top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusDot(status.kind)
                        Text(status.title, style = MaterialTheme.typography.titleMedium)
                    }
                    if (plan != null && snapshot?.hasEmergency(now) != true) {
                        val cursor = localDate.minuteOfDay()
                        Timeline(plan.slots, cursor, compact = true, Modifier.padding(top = 8.dp))
                    }
                }
                if (selectedId == null) HorizontalDivider(color = scheme.outlineVariant)
                else Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@Composable
internal fun DetailsScreen(
    place: Place,
    snapshot: ScheduleSnapshot?,
    pending: Boolean,
    language: Language,
    now: Instant,
    bottom: Dp,
    onBack: (() -> Unit)?,
    onRefresh: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var tomorrow by rememberSaveable(place.id) { mutableStateOf(false) }
    var actions by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable(place.id) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val localNow = now.atZone(KyivZone)
    val date = localNow.toLocalDate().plusDays(if (tomorrow) 1 else 0)
    val forecast = snapshot?.forDate(date)
    val emergency = !tomorrow && snapshot?.hasEmergency(now) == true
    val stale = forecast?.isStale(now) == true
    val status = statusLine(place, snapshot, pending, now)
    val dayLabels = listOf(stringResource(R.string.today), stringResource(R.string.tomorrow))

    Page(
        bottom = bottom,
        maxWidth = 960.dp,
        header = {
            Row(
                Modifier.fillMaxWidth().padding(start = if (onBack == null) 24.dp else 10.dp, end = 8.dp, top = 4.dp, bottom = 8.dp)
                    .heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (onBack != null) BackButton(onBack)
                PlaceHeading(place, language, Modifier.weight(1f).padding(vertical = 5.dp), detailed = true, subtitleLines = 2)
                Box {
                    IconButton(onClick = { actions = true }) {
                        Icon(Icons.Outlined.MoreVert, stringResource(R.string.address_actions))
                    }
                    DropdownMenu(expanded = actions, onDismissRequest = { actions = false }) {
                        if (place.scheduleKey != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.refresh)) },
                                onClick = { actions = false; onRefresh() },
                                enabled = !pending,
                            )
                        }
                        DropdownMenuItem(text = { Text(stringResource(R.string.edit_address)) },
                            onClick = { actions = false; onEdit() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.widgets)) }, onClick = {
                            actions = false
                            context.startActivity(widgetConfigIntent(context, placeId = place.id)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        })
                        DropdownMenuItem(text = { Text(stringResource(R.string.delete_address)) },
                            onClick = { actions = false; confirmDelete = true })
                    }
                }
            }
        },
    ) {
        item {
            Column(Modifier.padding(top = 3.dp, bottom = 22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatusDot(status.kind)
                    Text(status.title, style = MaterialTheme.typography.headlineMedium)
                }
                status.subtitle?.let { subtitle ->
                    Text(subtitle, modifier = Modifier.padding(start = 19.dp, top = 4.dp),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (place.scheduleKey == null) {
            item {
                Text(stringResource(if (place.needsGroupReview) R.string.group_review_hint else R.string.add_queue_prompt),
                    color = colors.onSurfaceVariant)
                LinkRow(stringResource(R.string.edit_address), onEdit)
            }
        } else {
            item { SegmentPicker(dayLabels, if (tomorrow) 1 else 0, { tomorrow = it == 1 }) }
            if (forecast != null && !emergency) {
                val cursor = localNow.minuteOfDay().takeUnless { tomorrow }
                item {
                    Timeline(forecast.slots, cursor, compact = false, Modifier.padding(top = 20.dp, bottom = 12.dp))
                    if (stale) {
                        Text(stringResource(R.string.stale_message), color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 12.dp))
                    } else if (forecast.noScheduledOutages) {
                        Text(stringResource(R.string.no_schedules_message), color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 12.dp))
                    }
                }
                if (!forecast.noScheduledOutages) {
                    items(forecast.slots, key = { it.start }) { slot ->
                        val end = if (tomorrow) slot.end else snapshot.periodEnd(forecast, slot)
                        IntervalRow(slot, periodEndText(end), cursor != null && slot.includes(cursor))
                    }
                }
            } else if (!emergency) {
                item {
                    val message = when {
                        pending -> R.string.refreshing
                        tomorrow -> R.string.tomorrow_empty
                        snapshot?.failed == true -> R.string.status_error
                        else -> R.string.source_empty
                    }
                    Text(stringResource(message), color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 22.dp, bottom = 3.dp))
                    if (snapshot?.failed == true && !pending) LinkRow(stringResource(R.string.retry), onRefresh)
                }
            }
        }
        if (forecast != null && !emergency) {
            item {
                val updated = (forecast.updatedAt ?: forecast.checkedAt).atZone(KyivZone).format(UpdatedFormat)
                Text(stringResource(R.string.updated_at, updated), style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 18.dp))
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            text = { Text(stringResource(R.string.delete_confirm, place.displayName(language))) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete() }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun PlaceHeading(place: Place, language: Language, modifier: Modifier, detailed: Boolean = false, subtitleLines: Int = 1) {
    val headline = if (detailed) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleLarge
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    if (place.automaticLabel) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(place.displayName(language), style = headline, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
            place.group?.takeUnless { place.needsGroupReview }?.let {
                Text(it, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1)
            }
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(place.displayName(language), style = headline, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(regionAndQueue(place, language, detailed), style = MaterialTheme.typography.bodyMedium, color = ink,
                maxLines = subtitleLines, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun IntervalRow(slot: TimeSlot, end: String, current: Boolean) {
    val colors = MaterialTheme.colorScheme
    val note = if (current) R.string.slot_now else when (slot.kind) {
        SlotKind.On -> R.string.slot_on
        SlotKind.Off -> R.string.slot_off
        SlotKind.Possible -> R.string.slot_possible
        SlotKind.Unknown -> R.string.slot_unknown
    }
    HorizontalDivider(color = colors.outlineVariant)
    Row(Modifier.fillMaxWidth().padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SlotMarker(slot.kind)
        Column {
            Text(clockTime(slot.start) + "–" + end, style = MaterialTheme.typography.titleMedium,
                fontWeight = if (current) FontWeight.Bold else FontWeight.SemiBold)
            Text(stringResource(note), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun BackButton(onBack: () -> Unit) = IconButton(onClick = onBack) {
    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back))
}

@Composable
private fun RefreshButton(pending: Boolean, onRefresh: () -> Unit) = IconButton(
    onClick = onRefresh,
    enabled = !pending,
) {
    if (pending) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
    } else {
        Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.refresh))
    }
}

@Composable
internal fun WebLink(label: String, url: String) {
    val handler = LocalUriHandler.current
    LinkRow(label) { runCatching { handler.openUri(url) } }
}

@Composable
internal fun LinkRow(label: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 46.dp).clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text(label, modifier = Modifier.weight(1f, fill = false), color = colors.primary,
            style = MaterialTheme.typography.labelLarge)
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null,
            modifier = Modifier.size(17.dp), tint = colors.onSurfaceVariant)
    }
}
