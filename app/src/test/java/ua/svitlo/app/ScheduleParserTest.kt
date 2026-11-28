package ua.svitlo.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

internal val testServiceAddress = ServiceAddress(
    AddressOption(6, "Дніпро"), AddressOption(1576, "Яворницького"), AddressOption(86234, "100"),
)

class ScheduleParserTest {
    private val day = LocalDate.of(2026, 11, 28)
    private val now = Instant.parse("2026-11-28T12:15:00Z")

    @Test
    fun dtekUsesSelectedBuildingsAndPreservesQueuesWhereTheyStillApply() {
        val operators = Regions.all.flatMap(Region::operators).associateBy(GridOperator::id)
        val dnipro = operators.getValue("dtek-dnem")
        assertTrue(dnipro.groups.isEmpty())
        assertFalse(dnipro.allowsGroup("8.1"))
        assertFalse(dnipro.allowsGroup("1.2"))
        assertFalse(operators.getValue("dtek-kem").allowsGroup("6.2"))
        assertTrue(operators.getValue("dtek-krem").allowsGroup("6.2"))
        assertTrue(operators.getValue("dtek-oem").allowsGroup("6.2"))
        assertTrue(operators.getValue("cek").allowsGroup("6.2"))

        val place = Place("home", "Дніпропетровська обл.", "dnipropetrovsk", dnipro.id, "1.1")
        assertTrue(place.automaticLabel)
        assertEquals("Днепропетровская обл.", place.displayName(Language.Russian))
        assertTrue(place.needsGroupReview)
        assertNull(place.scheduleKey)
        assertNull(place.copy(group = "8.1").scheduleKey)
        assertEquals(testServiceAddress, ServiceAddress.decode(testServiceAddress.encode()))
        val updated = place.copy(group = null, address = testServiceAddress)
        assertEquals("dnipropetrovsk/dtek-dnem/address/6/1576/86234", updated.scheduleKey)
        assertFalse(updated.needsGroupReview)
    }

    @Test
    fun yasnoKeepsUnspecifiedMinutesUnknownAndWaitsForTomorrow() {
        val reading = requireNotNull(ScheduleParser.yasno(JSONObject("""
            {"8.1":{"updatedOn":"2026-11-28T12:00:00Z",
             "today":{"date":"2026-11-28T00:00:00+02:00","status":"ScheduleApplies",
             "slots":[{"start":0,"end":420,"type":"NotPlanned"},{"start":420,"end":630,"type":"Definite"},
                      {"start":645,"end":720,"type":"Possible"}]},
             "tomorrow":{"date":"2026-11-29T00:00:00+02:00","status":"WaitingForSchedule","slots":[]}}}
        """), "8.1", now))
        val forecast = reading.forecasts.single()
        assertEquals(day, forecast.date)
        assertEquals(ScheduleSource.Yasno, forecast.source)
        assertEquals(SlotKind.On, forecast.current(400)?.kind)
        assertEquals(SlotKind.Off, forecast.current(600)?.kind)
        assertEquals(SlotKind.Unknown, forecast.current(640)?.kind)
        assertEquals(SlotKind.Possible, forecast.current(660)?.kind)
        assertNull(chooseSchedule(listOf(reading), null, now, false).forDate(day.plusDays(1)))
    }

    @Test
    fun mirrorDistinguishesUnpublishedDayFromExplicitlyEmptyGroup() {
        val reading = requireNotNull(ScheduleParser.mirror(JSONObject("""
            {
              "fetchedAt":"2026-11-28T14:10:00+02:00",
              "updatedAt":"2026-11-28T00:01:26+02:00",
              "status":"no_schedules",
              "days":[{"date":"2026-11-28","groups":{"1.1":[]}}]
            }
        """), "1.1"))

        val snapshot = chooseSchedule(listOf(reading), null, now, networkFailure = false)
        val forecast = requireNotNull(snapshot.forDate(day))
        assertTrue(forecast.noScheduledOutages)
        assertEquals(listOf(TimeSlot(0, 1440, SlotKind.On)), forecast.slots)
        assertNull(snapshot.forDate(day.plusDays(1)))
        assertTrue(ScheduleParser.mirror(JSONObject("""
            {"fetchedAt":"2026-11-28T14:10:00+02:00","status":"ok",
             "days":[{"date":"2026-11-28","groups":{"1.2":[]}}]}
        """), "1.1")!!.forecasts.isEmpty())
    }

    @Test
    fun pulseClipsTheDayAtMidnightAndKeepsUnknownSlots() {
        val reading = requireNotNull(ScheduleParser.pulse(JSONObject("""
            {
              "at":"2026-11-28T12:15:00Z",
              "operator":{"updated_at":"2026-11-28T12:12:00Z","stale":false},
              "group":{
                "group":"1.1","plan_status":"applies",
                "today":[
                  {"start":"2026-11-28T13:30:00+02:00","end":"2026-11-28T14:30:00+02:00","kind":"unknown"},
                  {"start":"2026-11-28T22:30:00+02:00","end":"2026-11-29T00:30:00+02:00","kind":"off"}
                ],
                "tomorrow":[]
              }
            }
        """), "1.1"))
        val forecast = reading.forecasts.single()
        assertEquals(day, forecast.date)
        assertEquals(SlotKind.Unknown, forecast.current(14 * 60)?.kind)
        assertEquals(TimeSlot(22 * 60 + 30, 1440, SlotKind.Off), forecast.slots.last())
        assertFalse(forecast.isStale(now))
    }

    @Test
    fun networkFailureRetainsOnlyTheCorrectDatesAndMarksCachedDataStale() {
        val cached = ScheduleSnapshot(
            forecasts = listOf(
                DayForecast(day.minusDays(1), completeDay(emptyList())!!, true, ScheduleSource.Koly, now, now),
                DayForecast(day, completeDay(emptyList())!!, true, ScheduleSource.Koly, now, now),
            ),
        )
        val snapshot = chooseSchedule(emptyList(), cached, now, networkFailure = true)
        assertTrue(snapshot.failed)
        assertTrue(snapshot.forDate(day)!!.isStale(now))
        assertNull(snapshot.forDate(day.minusDays(1)))
    }

    @Test
    fun freshSecondaryScheduleTakesPrecedenceOverStalePrimary() {
        val stale = now.minusSeconds(7200)
        val primary = DayForecast(day, listOf(TimeSlot(0, 1440, SlotKind.Off)), false,
            ScheduleSource.Koly, stale, stale)
        val secondary = DayForecast(day, listOf(TimeSlot(0, 1440, SlotKind.On)), false,
            ScheduleSource.Pulse, now, now)
        val snapshot = chooseSchedule(listOf(
            SourceReading(stale, listOf(primary), emergency = true, markedStale = false),
            SourceReading(now, listOf(secondary), emergency = false, markedStale = false),
        ), null, now, networkFailure = false)
        assertEquals(ScheduleSource.Pulse, snapshot.forDate(day)?.source)
        assertFalse(snapshot.hasEmergency(now))
    }

    @Test
    fun malformedOrOverlappingIntervalsDoNotBecomeAFullDayOfPower() {
        assertNull(completeDay(listOf(TimeSlot(600, 700, SlotKind.Off), TimeSlot(650, 800, SlotKind.Possible))))
        assertNull(parseClock("24:30"))
        assertEquals(1440, parseClock("24:00"))
    }

    @Test
    fun catalogHasAllTwentyFourOblastsAndKyiv() {
        assertEquals(25, Regions.all.map { it.id }.distinct().size)
        assertEquals(YasnoArea(25, 902, false), Regions.find("kyiv-city")?.operators?.single()?.addressDirectory)
        assertEquals(2, Regions.find("dnipropetrovsk")?.operators?.size)
    }
}
