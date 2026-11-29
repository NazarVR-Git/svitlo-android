package ua.svitlo.app

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

internal const val MaximumLeadMinutes = 60

internal data class ReminderSettings(
    val enabled: Boolean = false,
    val scheduleChanges: Boolean = true,
    val outage: Boolean = true,
    val restoration: Boolean = true,
    val leadMinutes: Int = 15,
    val tomorrowPublished: Boolean = false,
) {
    val active get() = enabled && (scheduleChanges || outage || restoration || tomorrowPublished)
    val timed get() = enabled && (outage || restoration)
}

internal enum class ReminderKind(val channel: String) {
    Schedule("schedule_changes"),
    Outage("outage_warning"),
    Restoration("restoration"),
    TomorrowPublished("tomorrow_published"),
}

internal fun reminderId(place: Place, kind: ReminderKind, at: Instant) =
    "${place.id}|${place.scheduleKey}|${kind.channel}|${at.epochSecond}"

internal data class TimedReminder(
    val place: Place,
    val kind: ReminderKind,
    val at: Instant,
    val trigger: Instant,
    val stale: Boolean,
) {
    // The event remains the same if the user moves the lead-time slider.
    val id get() = reminderId(place, kind, at)
}

private data class DatedSlot(
    val start: Instant,
    val end: Instant,
    val kind: SlotKind,
    val forecast: DayForecast,
)

internal fun planReminders(
    place: Place,
    snapshot: ScheduleSnapshot,
    settings: ReminderSettings,
    now: Instant,
): List<TimedReminder> {
    if (!settings.timed) return emptyList()
    val today = now.atZone(KyivZone).toLocalDate()
    val leadSeconds = settings.leadMinutes.coerceIn(0, MaximumLeadMinutes) * 60L
    val emergencyDay = snapshot.emergencyAt?.atZone(KyivZone)?.toLocalDate()
    val slots = snapshot.forecasts.asSequence()
        .filter { it.date in today.minusDays(1)..today.plusDays(1) && it.date != emergencyDay }
        .sortedBy { it.date }
        .flatMap { forecast ->
            forecast.slots.mapNotNull { slot ->
                val start = kyivInstant(forecast.date, slot.start)
                val end = kyivInstant(forecast.date, slot.end)
                if (end <= start) null else DatedSlot(start, end, slot.kind, forecast)
            }
        }.toList()

    return buildList {
        for ((i, slot) in slots.withIndex()) {
            if (slot.kind != SlotKind.Off) continue
            val previous = slots.getOrNull(i - 1)
            val next = slots.getOrNull(i + 1)
            val continues = previous?.end == slot.start && previous.kind == SlotKind.Off
            val followedByPower = next?.start == slot.end && next.kind == SlotKind.On
            val stale = slot.forecast.isStale(now)
            if (settings.outage && !continues && slot.start >= now.minusSeconds(600)) {
                val trigger = slot.start.minusSeconds(leadSeconds)
                add(TimedReminder(place, ReminderKind.Outage, slot.start, trigger, stale))
            }
            if (settings.restoration && followedByPower && slot.end >= now.minusSeconds(900)) {
                add(TimedReminder(place, ReminderKind.Restoration, slot.end, slot.end.minusSeconds(leadSeconds), stale))
            }
        }
    }
}

private fun kyivInstant(date: LocalDate, minute: Int): Instant =
    if (minute == MinutesPerDay) date.plusDays(1).atStartOfDay(KyivZone).toInstant()
    else date.atTime(LocalTime.of(minute / 60, minute % 60)).atZone(KyivZone).toInstant()

internal fun scheduleHasChanged(before: ScheduleSnapshot?, after: ScheduleSnapshot, now: Instant): Boolean {
    if (before?.forecasts.isNullOrEmpty()) return false
    val today = now.atZone(KyivZone).toLocalDate()
    val afterEmergency = after.hasEmergency(now)
    if (afterEmergency) return before?.hasEmergency(now) != true
    if (before?.hasEmergency(now) == true && after.forDate(today)?.isStale(now) == false) return true
    return after.forecasts.any { day ->
        val old = before?.forDate(day.date)
        day.date >= today && (day.date == today || old?.hasPublishedHours() == true) &&
            !day.isStale(now) && (old?.slots != day.slots ||
            old.noScheduledOutages != day.noScheduledOutages)
    }
}

internal fun tomorrowPublication(before: ScheduleSnapshot?, after: ScheduleSnapshot, now: Instant): LocalDate? {
    if (before == null) return null
    val tomorrow = now.atZone(KyivZone).toLocalDate().plusDays(1)
    if (before.forDate(tomorrow)?.hasPublishedHours() == true) return null
    return after.forDate(tomorrow)?.takeIf { !it.isStale(now) && it.hasPublishedHours() }?.date
}

private fun DayForecast.hasPublishedHours() = noScheduledOutages || slots.any { it.kind != SlotKind.Unknown }

internal val ReminderHistoryLifetime: Duration = Duration.ofDays(3)
