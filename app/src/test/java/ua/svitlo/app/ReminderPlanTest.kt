package ua.svitlo.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class ReminderPlanTest {
    private val today = LocalDate.of(2026, 11, 28)
    private val now = Instant.parse("2026-11-28T12:00:00Z")
    private val place = Place("home", "Дім", "dnipropetrovsk", "dtek-dnem", "8.1")
    private val options = ReminderSettings(enabled = true)

    @Test
    fun outageAndRestorationBothUseTheConfiguredLeadTime() {
        val forecast = day(today, TimeSlot(900, 960, SlotKind.Off))
        val events = planReminders(place, ScheduleSnapshot(listOf(forecast)), options, now)
        val outage = events.first()
        val restoration = events.last()
        assertEquals(ReminderKind.Outage, outage.kind)
        assertEquals(Instant.parse("2026-11-28T12:45:00Z"), outage.trigger)
        assertEquals(ReminderKind.Restoration, restoration.kind)
        assertEquals(Instant.parse("2026-11-28T13:45:00Z"), restoration.trigger)

        val atStart = planReminders(place, ScheduleSnapshot(listOf(forecast)), options.copy(leadMinutes = 0), now)
        assertEquals(outage.at, atStart.first().trigger)
        assertEquals(outage.id, atStart.first().id)
        assertEquals(restoration.at, atStart.last().trigger)
        assertEquals(restoration.id, atStart.last().id)
    }

    @Test
    fun aMidnightContinuationIsOneOutageAndAnUnknownNextDayIsNotARestoration() {
        val first = day(today, TimeSlot(1400, 1440, SlotKind.Off))
        val second = day(today.plusDays(1), TimeSlot(0, 120, SlotKind.Off))
        val singleDay = planReminders(place, ScheduleSnapshot(listOf(first)), options, now)
        val both = planReminders(place, ScheduleSnapshot(listOf(first, second)), options, now)
        assertEquals(listOf(ReminderKind.Outage), singleDay.map { it.kind })
        assertEquals(listOf(ReminderKind.Outage, ReminderKind.Restoration), both.map { it.kind })
        assertEquals(Instant.parse("2026-11-28T23:45:00Z"), both.last().trigger)
        assertEquals(Instant.parse("2026-11-29T00:00:00Z"), both.last().at)

        val afterMidnight = kyivInstant(today.plusDays(1), 1)
        val offline = chooseSchedule(emptyList(), ScheduleSnapshot(listOf(first, second)), afterMidnight, true)
        val remaining = planReminders(place, offline, options, afterMidnight)
        assertEquals(listOf(ReminderKind.Restoration), remaining.map { it.kind })
        assertEquals(both.last().at, remaining.single().at)
    }

    @Test
    fun emergencyAndDisabledRemindersSkipThePublishedPlan() {
        val forecast = day(today, TimeSlot(900, 960, SlotKind.Off))
        val snapshot = ScheduleSnapshot(listOf(forecast), emergencyAt = now.minusSeconds(7200))
        assertTrue(planReminders(place, snapshot, options, now).isEmpty())
        assertTrue(planReminders(place, snapshot.copy(emergencyAt = null), options.copy(enabled = false), now).isEmpty())
        assertTrue(planReminders(place, ScheduleSnapshot(listOf(day(today,
            TimeSlot(900, 960, SlotKind.Possible)))), options, now).isEmpty())
    }

    @Test
    fun scheduleUpdateUsesChangedHoursRatherThanRefreshTimestamp() {
        val a = day(today, TimeSlot(900, 960, SlotKind.Off))
        val b = day(today, TimeSlot(900, 1020, SlotKind.Off))
        val baseline = ScheduleSnapshot(listOf(a))
        assertFalse(scheduleHasChanged(null, baseline, now))
        assertFalse(scheduleHasChanged(baseline, ScheduleSnapshot(listOf(a.copy(checkedAt = now.plusSeconds(30)))), now))
        assertFalse(scheduleHasChanged(baseline, ScheduleSnapshot(listOf(b.copy(markedStale = true))), now))
        assertTrue(scheduleHasChanged(baseline, ScheduleSnapshot(listOf(b)), now))
    }

    @Test
    fun tomorrowPublicationIgnoresStaleAndUnknownPlansAndKeepsLaterEditsSeparate() {
        val tomorrow = today.plusDays(1)
        val current = day(today, TimeSlot(900, 960, SlotKind.Off))
        val next = current.copy(date = tomorrow)
        val pending = ScheduleSnapshot(listOf(current))
        val published = ScheduleSnapshot(listOf(current, next))
        val stale = ScheduleSnapshot(listOf(current, next.copy(markedStale = true)))
        val unknown = ScheduleSnapshot(listOf(current,
            next.copy(slots = listOf(TimeSlot(0, MinutesPerDay, SlotKind.Unknown)))))
        val edited = ScheduleSnapshot(listOf(current, day(tomorrow, TimeSlot(900, 1020, SlotKind.Off))))
        val explicitNoOutages = ScheduleSnapshot(listOf(current, next.copy(noScheduledOutages = true,
            slots = listOf(TimeSlot(0, MinutesPerDay, SlotKind.On)))))

        assertNull(tomorrowPublication(null, published, now))
        assertNull(tomorrowPublication(pending, stale, now))
        assertNull(tomorrowPublication(pending, unknown, now))
        assertEquals(tomorrow, tomorrowPublication(unknown, published, now))
        assertEquals(tomorrow, tomorrowPublication(pending, explicitNoOutages, now))
        assertNull(tomorrowPublication(published, edited, now))
        assertTrue(scheduleHasChanged(published, edited, now))
        assertFalse(scheduleHasChanged(pending, published, now))
    }

    private fun day(date: LocalDate, slot: TimeSlot) = DayForecast(date,
        requireNotNull(completeDay(listOf(slot))), false, ScheduleSource.Koly, now, now)
}
