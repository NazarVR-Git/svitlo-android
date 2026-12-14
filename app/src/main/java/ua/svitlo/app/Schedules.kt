package ua.svitlo.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

internal val KyivZone: ZoneId = runCatching { ZoneId.of("Europe/Kyiv") }
    .getOrElse { ZoneId.of("Europe/Kiev") }
internal const val MinutesPerDay = 24 * 60
private val FreshnessWindow = Duration.ofMinutes(60)

internal data class Place(
    val id: String,
    val label: String,
    val regionId: String,
    val operatorId: String,
    val group: String?,
    val confirmedGroup: Boolean = false,
) {
    val region get() = requireNotNull(Regions.find(regionId))
    val operator get() = region.operators.first { it.id == operatorId }
    val needsGroupReview get() = group != null && (!operator.allowsGroup(group) ||
        operatorId == "dtek-dnem" && !confirmedGroup && (group.substringBefore('.').toIntOrNull() ?: 0) in 1..6)
    val scheduleKey: String? get() = group?.takeUnless { needsGroupReview }?.let {
        if (operatorId == "dtek-dnem") "$regionId/$operatorId/individual-2026-11/$it"
        else "$regionId/$operatorId/$it"
    }
    val automaticLabel get() = label.isBlank() || Language.entries.any { language ->
        label == region.shortName(language) || label == region.name(language)
    }
    fun displayName(language: Language) = if (automaticLabel) region.shortName(language) else label
}

internal enum class SlotKind { On, Off, Possible, Unknown }

internal data class TimeSlot(val start: Int, val end: Int, val kind: SlotKind) {
    init { require(start in 0 until end && end <= MinutesPerDay) }

    fun includes(minute: Int) = minute in start until end
}

internal enum class ScheduleSource { Koly, Pulse, Yasno }

internal data class DayForecast(
    val date: LocalDate,
    val slots: List<TimeSlot>,
    val noScheduledOutages: Boolean,
    val source: ScheduleSource,
    val updatedAt: Instant?,
    val checkedAt: Instant,
    val markedStale: Boolean = false,
) {
    fun isStale(now: Instant) =
        markedStale || Duration.between(checkedAt, now) > FreshnessWindow

    fun current(minute: Int) = slots.firstOrNull { it.includes(minute) }
}

internal data class ScheduleSnapshot(
    val forecasts: List<DayForecast> = emptyList(),
    val emergencyAt: Instant? = null,
    val lastChecked: Instant? = null,
    val failed: Boolean = false,
) {
    fun forDate(date: LocalDate) = forecasts.firstOrNull { it.date == date }

    // Keep the charts day-sized. A continuous period can end on the next chart.
    fun periodEnd(day: DayForecast, slot: TimeSlot): Int {
        if (slot.end != MinutesPerDay || slot.kind == SlotKind.Unknown) return slot.end
        val next = forDate(day.date.plusDays(1))?.current(0)
        return if (next?.kind == slot.kind) MinutesPerDay + next.end else slot.end
    }

    fun hasEmergency(now: Instant) =
        emergencyAt?.let { Duration.between(it, now) <= FreshnessWindow } == true
}

internal data class SourceReading(
    val checkedAt: Instant,
    val forecasts: List<DayForecast>,
    val emergency: Boolean,
    val markedStale: Boolean,
)

internal fun ZonedDateTime.minuteOfDay() = hour * 60 + minute

internal fun kyivInstant(date: LocalDate, minute: Int): Instant =
    date.atStartOfDay().plusMinutes(minute.toLong()).atZone(KyivZone).toInstant()

internal fun periodEndText(end: Int) = clockTime(if (end > MinutesPerDay) end - MinutesPerDay else end)

internal fun clockTime(minute: Int): String =
    (minute / 60).toString().padStart(2, '0') + ":" + (minute % 60).toString().padStart(2, '0')

internal fun parseClock(value: String): Int? {
    if (value == "24:00") return MinutesPerDay
    if (value.length != 5 || value[2] != ':') return null
    val hour = value.substring(0, 2).toIntOrNull() ?: return null
    val minute = value.substring(3).toIntOrNull() ?: return null
    return (hour * 60 + minute).takeIf { hour in 0..23 && minute in 0..59 }
}

internal fun parseTimestamp(value: String?): Instant? {
    if (value.isNullOrBlank()) return null
    return runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull()
}

internal fun parseDate(value: String): LocalDate? =
    runCatching { LocalDate.parse(value) }.getOrNull()

internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

internal fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { opt(it) as? String }

private fun kind(value: String): SlotKind? = when (value) {
    "on" -> SlotKind.On
    "off" -> SlotKind.Off
    "maybe" -> SlotKind.Possible
    "unknown" -> SlotKind.Unknown
    else -> null
}

internal fun completeDay(slots: List<TimeSlot>, gap: SlotKind = SlotKind.On): List<TimeSlot>? {
    val result = mutableListOf<TimeSlot>()
    var cursor = 0
    for (slot in slots.sortedBy { it.start }) {
        if (slot.start < cursor) return null
        if (slot.start > cursor) result.add(TimeSlot(cursor, slot.start, gap))
        result.add(slot)
        cursor = slot.end
    }
    if (cursor < MinutesPerDay) result.add(TimeSlot(cursor, MinutesPerDay, gap))
    return buildList {
        for (slot in result) {
            if (lastOrNull()?.kind == slot.kind) {
                val previous = removeAt(lastIndex)
                add(previous.copy(end = slot.end))
            } else {
                add(slot)
            }
        }
    }
}

internal object ScheduleParser {
    fun yasno(root: JSONObject, group: String, checkedAt: Instant): SourceReading? {
        val entry = root.optJSONObject(group) ?: return null
        val updatedAt = parseTimestamp(entry.optString("updatedOn"))
        val today = entry.optJSONObject("today")
        val days = listOfNotNull(today, entry.optJSONObject("tomorrow")).mapNotNull { day ->
            val date = parseTimestamp(day.optString("date"))?.atZone(KyivZone)?.toLocalDate() ?: return@mapNotNull null
            if (day.optString("status") != "ScheduleApplies") return@mapNotNull null
            val array = day.optJSONArray("slots") ?: return@mapNotNull null
            val slots = array.objects().mapNotNull { slot ->
                val start = slot.optInt("start", -1)
                val end = slot.optInt("end", -1)
                if (start !in 0 until end || end > MinutesPerDay) return@mapNotNull null
                val kind = when (slot.optString("type")) {
                    "NotPlanned" -> SlotKind.On
                    "Definite" -> SlotKind.Off
                    "Possible" -> SlotKind.Possible
                    else -> SlotKind.Unknown
                }
                TimeSlot(start, end, kind)
            }
            if (slots.isEmpty() || slots.size != array.length()) return@mapNotNull null
            val complete = completeDay(slots, SlotKind.Unknown) ?: return@mapNotNull null
            DayForecast(date, complete, false, ScheduleSource.Yasno, updatedAt, checkedAt)
        }
        return SourceReading(checkedAt, days, today?.optString("status") == "EmergencyShutdowns", false)
    }

    fun mirror(root: JSONObject, group: String): SourceReading? {
        val checkedAt = parseTimestamp(root.optString("fetchedAt")) ?: return null
        val updatedAt = parseTimestamp(root.optString("updatedAt"))
        val status = root.optString("status")
        if (status !in setOf("ok", "stale", "error", "no_schedules")) return null
        val stale = status == "stale" || status == "error"
        val days = root.optJSONArray("days").objects().mapNotNull { day ->
            val date = parseDate(day.optString("date")) ?: return@mapNotNull null
            val intervals = day.optJSONObject("groups")?.optJSONArray(group) ?: return@mapNotNull null
            val slots = parseMirrorIntervals(intervals)?.let(::completeDay) ?: return@mapNotNull null
            DayForecast(date, slots, status == "no_schedules" && intervals.length() == 0,
                ScheduleSource.Koly, updatedAt, checkedAt, stale)
        }
        return SourceReading(checkedAt, days,
            root.optJSONObject("emergency")?.optBoolean("active") == true, stale)
    }

    private fun parseMirrorIntervals(intervals: JSONArray): List<TimeSlot>? = buildList {
        for (index in 0 until intervals.length()) {
            val interval = intervals.optJSONObject(index) ?: return null
            val start = parseClock(interval.optString("from")) ?: return null
            val end = parseClock(interval.optString("to")) ?: return null
            val kind = kind(interval.optString("type")) ?: return null
            if (start >= end) return null
            add(TimeSlot(start, end, kind))
        }
    }

    fun pulse(root: JSONObject, group: String): SourceReading? {
        if (root.optBoolean("demo")) return null
        val entry = root.optJSONObject("group") ?: return null
        if (entry.optString("group") != group) return null
        val operator = root.optJSONObject("operator") ?: return null
        val stamp = parseTimestamp(root.optString("at")) ?: return null
        val updatedAt = parseTimestamp(operator.optString("updated_at"))
        val stale = operator.optBoolean("stale", true)
        val date = stamp.atZone(KyivZone).toLocalDate()
        val status = entry.optString("plan_status")
        val emergency = entry.optString("class") == "emergency" || status == "emergency"
        val days = listOf("today" to date, "tomorrow" to date.plusDays(1)).mapNotNull { (field, day) ->
            val intervals = entry.optJSONArray(field) ?: return@mapNotNull null
            // Empty Pulse arrays may mean publication is pending, including for tomorrow.
            if (intervals.length() == 0) return@mapNotNull null
            val slots = parsePulseIntervals(intervals, day)?.let(::completeDay) ?: return@mapNotNull null
            DayForecast(day, slots, false, ScheduleSource.Pulse, updatedAt, stamp, stale)
        }
        return SourceReading(stamp, days, emergency, stale)
    }

    private fun parsePulseIntervals(intervals: JSONArray, date: LocalDate): List<TimeSlot>? = buildList {
        val dayStart = date.atStartOfDay(KyivZone).toInstant()
        val dayEnd = date.plusDays(1).atStartOfDay(KyivZone).toInstant()
        for (index in 0 until intervals.length()) {
            val interval = intervals.optJSONObject(index) ?: return null
            val start = parseTimestamp(interval.optString("start")) ?: return null
            val end = parseTimestamp(interval.optString("end")) ?: return null
            val kind = kind(interval.optString("kind")) ?: return null
            if (start >= end || start >= dayEnd || end <= dayStart) return null
            val localStart = if (start <= dayStart) 0 else start.atZone(KyivZone).minuteOfDay()
            val localEnd = if (end >= dayEnd) MinutesPerDay else end.atZone(KyivZone).minuteOfDay()
            if (localStart >= localEnd) return null
            add(TimeSlot(localStart, localEnd, kind))
        }
    }
}

internal fun chooseSchedule(
    readings: List<SourceReading>,
    previous: ScheduleSnapshot?,
    now: Instant,
    networkFailure: Boolean,
): ScheduleSnapshot {
    val today = now.atZone(KyivZone).toLocalDate()
    val candidates = readings.flatMap { it.forecasts }
    val days = listOf(today, today.plusDays(1)).mapNotNull { date ->
        val options = candidates.filter { it.date == date }
        val cached = previous?.forDate(date)?.copy(markedStale = true)
        options.firstOrNull { !it.isStale(now) }
            ?: (options + listOfNotNull(cached)).maxByOrNull { it.checkedAt }
    }
    val fresh = readings.filter { !it.markedStale && Duration.between(it.checkedAt, now) <= FreshnessWindow }
    val emergency = fresh.filter { it.emergency }.maxOfOrNull { it.checkedAt }
        ?: previous?.emergencyAt?.takeIf { fresh.isEmpty() }
    // Keep yesterday's boundary during the reminder grace period. Otherwise syncing
    // at 00:01 can turn an ongoing outage into a second midnight outage alert.
    val boundary = previous?.forDate(today.minusDays(1))?.takeIf {
        now < today.atStartOfDay(KyivZone).toInstant().plusSeconds(900) &&
            it.current(MinutesPerDay - 1)?.kind == SlotKind.Off
    }
    return ScheduleSnapshot(days + listOfNotNull(boundary), emergency, readings.maxOfOrNull { it.checkedAt } ?: previous?.lastChecked,
        failed = readings.isEmpty() && networkFailure)
}

internal val ValidQueue = Regex("[0-9]{1,3}(?:[.][0-9]{1,2})?")
