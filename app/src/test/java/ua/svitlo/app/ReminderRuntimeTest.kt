package ua.svitlo.app

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReminderRuntimeTest {
    private val place = Place("home-test", "Дім", "dnipropetrovsk", "dtek-dnem", "8.1")
    private lateinit var app: Application
    private lateinit var store: DeviceStore

    @Before
    fun prepare() {
        app = ApplicationProvider.getApplicationContext()
        for (name in listOf("svitlo", "svitlo_alarms")) {
            app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(true)
        store = DeviceStore(app)
        store.places(listOf(place))
        store.reminders(ReminderSettings(enabled = true, leadMinutes = 15))
    }

    @Test
    fun activeModelReadsNewHoursWrittenByABackgroundSync() {
        val now = Instant.parse("2026-11-28T12:00:00Z")
        val day = DayForecast(now.atZone(KyivZone).toLocalDate(), completeDay(emptyList())!!,
            false, ScheduleSource.Koly, now, now)
        val key = requireNotNull(place.scheduleKey)
        store.schedule(key, ScheduleSnapshot(listOf(day)))
        val model = SvitloModel(app)
        fun status() = scheduleStatus(app, place, model.ui.value.schedule(place), false, now).kind
        assertEquals(SlotKind.On, status())
        val changed = day.copy(slots = completeDay(listOf(TimeSlot(810, 930, SlotKind.Off)))!!)
        DeviceStore(app).schedule(key, ScheduleSnapshot(listOf(changed)))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(SlotKind.Off, status())
    }

    @Test
    fun alarmIsArmedWithAndWithoutExactPermissionAndCancelledByMasterSwitch() {
        val now = Instant.now()
        val tomorrow = now.atZone(KyivZone).toLocalDate().plusDays(1)
        val day = DayForecast(tomorrow, completeDay(listOf(TimeSlot(720, 780, SlotKind.Off)))!!,
            false, ScheduleSource.Koly, now, now)
        store.schedule(requireNotNull(place.scheduleKey), ScheduleSnapshot(listOf(day)))
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java))
        val record = app.getSharedPreferences("svitlo_alarms", Context.MODE_PRIVATE)

        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        ReminderRuntime.reconcile(app)
        assertEquals(tomorrow.atTime(11, 45).atZone(KyivZone).toInstant().toEpochMilli(),
            requireNotNull(alarm.peekNextScheduledAlarm()).triggerAtMs)
        assertFalse(record.getBoolean("exact", false))

        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        ReminderRuntime.reconcile(app)
        assertNotNull(alarm.peekNextScheduledAlarm())
        assertTrue(record.getBoolean("exact", false))

        store.reminders(store.reminders().copy(enabled = false))
        ReminderRuntime.reconcile(app)
        assertNull(alarm.peekNextScheduledAlarm())
    }

    @Test
    fun dueReminderPostsOnTheOutageChannelAndRecordsDelivery() {
        val now = Instant.now()
        val start = now.atZone(KyivZone).plusMinutes(6)
        val minute = start.minuteOfDay()
        val day = DayForecast(start.toLocalDate(),
            completeDay(listOf(TimeSlot(minute, (minute + 25).coerceAtMost(MinutesPerDay), SlotKind.Off)))!!,
            false, ScheduleSource.Koly, now, now)
        store.schedule(requireNotNull(place.scheduleKey), ScheduleSnapshot(listOf(day)))

        ReminderRuntime.reconcile(app)
        ReminderRuntime.reconcile(app)
        val manager = shadowOf(app.getSystemService(NotificationManager::class.java))
        val notification = manager.getNotification(place.id, ReminderKind.Outage.ordinal)
        assertNotNull(notification)
        assertEquals(ReminderKind.Outage.channel, notification.channelId)
        assertTrue(notification.extras.getString(Notification.EXTRA_TITLE).orEmpty().startsWith("🔴 Світло вимкнуть через"))
        assertEquals("Дім", notification.extras.getString(Notification.EXTRA_SUB_TEXT))
        val records = app.getSharedPreferences("svitlo_alarms", Context.MODE_PRIVATE)
        assertEquals(1, records.getStringSet("delivered", emptySet())?.size)
    }

    @Test
    fun restorationNotificationShowsActualMinutesAboveTheScheduledTime() {
        store.language(Language.Russian)
        store.reminders(store.reminders().copy(outage = false))
        val now = Instant.parse("2026-11-28T20:15:02Z")
        val day = DayForecast(now.atZone(KyivZone).toLocalDate(),
            completeDay(listOf(TimeSlot(1200, 1350, SlotKind.Off)))!!,
            false, ScheduleSource.Koly, now, now)
        store.schedule(requireNotNull(place.scheduleKey), ScheduleSnapshot(listOf(day)))
        val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java))

        ReminderRuntime.reconcile(app, now = now.minusSeconds(3))
        assertNull(notifications.getNotification(place.id, ReminderKind.Restoration.ordinal))
        assertEquals(Instant.parse("2026-11-28T20:15:00Z").toEpochMilli(), alarm.peekNextScheduledAlarm()?.triggerAtMs)
        ReminderRuntime.reconcile(app, now = now)
        val notification = requireNotNull(notifications.getNotification(place.id, ReminderKind.Restoration.ordinal))
        assertEquals("🟢 Свет включат через 15 минут", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("В 22:30 по графику", notification.extras.getString(Notification.EXTRA_TEXT))
        assertNull(notifications.getNotification(place.id, ReminderKind.Outage.ordinal))
    }

    @Test
    fun tomorrowPublicationHasItsOwnSwitchAndIsDeliveredOncePerDate() {
        val now = Instant.parse("2026-11-28T18:00:00Z")
        val key = requireNotNull(place.scheduleKey)
        val today = now.atZone(KyivZone).toLocalDate()
        val hours = completeDay(listOf(TimeSlot(720, 780, SlotKind.Off)))!!
        val day = DayForecast(today, hours, false, ScheduleSource.Koly, now, now)
        val nextDay = day.copy(date = today.plusDays(1))
        val baseline = ScheduleSnapshot(listOf(day))
        val published = ScheduleSnapshot(listOf(day, nextDay))
        val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
        val notificationId = ReminderKind.TomorrowPublished.ordinal

        assertFalse(store.reminders().tomorrowPublished)
        store.reminders(store.reminders().copy(outage = false, restoration = false))
        ReminderRuntime.onSchedule(app, key, baseline, published, now)
        assertNull(notifications.getNotification(place.id, notificationId))
        assertNull(notifications.getNotification(place.id, ReminderKind.Schedule.ordinal))

        store.reminders(store.reminders().copy(scheduleChanges = false, tomorrowPublished = true))
        assertTrue(store.reminders().active)
        assertFalse(store.reminders().timed)
        ReminderRuntime.onSchedule(app, key, baseline, published, now)
        val notification = requireNotNull(notifications.getNotification(place.id, notificationId))
        assertEquals(ReminderKind.TomorrowPublished.channel, notification.channelId)
        assertEquals("Опубліковано графік на завтра", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Дім", notification.extras.getString(Notification.EXTRA_TEXT))
        app.getSystemService(NotificationManager::class.java).cancel(place.id, notificationId)
        ReminderRuntime.onSchedule(app, key, baseline, published, now.plusSeconds(30))
        assertNull(notifications.getNotification(place.id, notificationId))
    }
}
