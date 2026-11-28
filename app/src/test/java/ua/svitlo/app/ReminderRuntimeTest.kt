package ua.svitlo.app

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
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
    private val place = Place("home-test", "Дім", "dnipropetrovsk", "dtek-dnem", null, testServiceAddress)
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
        assertTrue(notification.extras.getString(Notification.EXTRA_TITLE).orEmpty().startsWith("Дім"))
        val records = app.getSharedPreferences("svitlo_alarms", Context.MODE_PRIVATE)
        assertEquals(1, records.getStringSet("delivered", emptySet())?.size)
    }
}
