package ua.svitlo.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.util.Locale
import java.util.concurrent.TimeUnit

internal const val NotificationPlace = "ua.svitlo.app.extra.PLACE"
private const val ReminderAction = "ua.svitlo.app.action.REMINDER"
private const val ScheduleWork = "svitlo-schedule-updates"

internal fun canPostReminders(context: Context): Boolean =
    (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
        == PackageManager.PERMISSION_GRANTED) && NotificationManagerCompat.from(context).areNotificationsEnabled()

internal fun canSchedulePrecisely(context: Context): Boolean =
    Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (intent.action == ReminderAction) {
                    ReminderRuntime.reconcile(app, rearm = true)
                    WidgetRuntime.refresh(app)
                } else {
                    ReminderRuntime.configure(app, rearm = true)
                    WidgetRuntime.refresh(app, rearm = true)
                }
            } finally {
                pending.finish()
            }
        }
    }
}

class ScheduleUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = DeviceStore(applicationContext)
        coroutineScope {
            backgroundPlaces(applicationContext, store).map { place ->
                async { ScheduleSync.refresh(applicationContext, place) }
            }.awaitAll()
        }
        ReminderRuntime.reconcile(applicationContext)
        return Result.success()
    }
}

private fun backgroundPlaces(context: Context, store: DeviceStore): List<Place> {
    val saved = store.places()
    val tracked = if (store.reminders().active && canPostReminders(context)) saved
        else WidgetRuntime.trackedPlaces(context, saved)
    return tracked.filter { it.scheduleKey != null }.distinctBy(Place::scheduleKey)
}

internal object ReminderRuntime {
    @Synchronized
    fun configure(context: Context, rearm: Boolean = false) {
        val store = DeviceStore(context)
        val record = context.getSharedPreferences("svitlo_alarms", Context.MODE_PRIVATE)
        val scheduled = record.getBoolean("backgroundRefresh", false)
        val enabled = backgroundPlaces(context, store).isNotEmpty()
        if (enabled) {
            val job = PeriodicWorkRequestBuilder<ScheduleUpdateWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(ScheduleWork, ExistingPeriodicWorkPolicy.KEEP, job)
            record.edit().putBoolean("backgroundRefresh", true).apply()
        } else if (scheduled) {
            WorkManager.getInstance(context).cancelUniqueWork(ScheduleWork)
            record.edit().remove("backgroundRefresh").apply()
        }
        reconcile(context, rearm)
    }

    @Synchronized
    fun onSchedule(context: Context, key: String, before: ScheduleSnapshot?, after: ScheduleSnapshot, now: Instant = Instant.now()) {
        val store = DeviceStore(context)
        val options = store.reminders()
        if (!options.active || !canPostReminders(context)) return
        val tomorrow = if (options.tomorrowPublished) tomorrowPublication(before, after, now) else null
        val changed = options.scheduleChanges && scheduleHasChanged(before, after, now)
        if (tomorrow != null || changed) {
            val places = store.places().filter { it.scheduleKey == key }
            val language = store.language()
            if (tomorrow != null) {
                val record = context.getSharedPreferences("svitlo_alarms", Context.MODE_PRIVATE)
                val delivered = recentDeliveries(record, now)
                val dayStart = tomorrow.atStartOfDay(KyivZone).toInstant()
                val kind = ReminderKind.TomorrowPublished
                for (place in places) {
                    val id = reminderId(place, kind, dayStart)
                    if (id !in delivered && post(context, language, place, kind, null, stale = false)) delivered.add(id)
                }
                record.edit().putStringSet("delivered", delivered).apply()
            }
            if (changed) places.forEach { place ->
                post(context, language, place, ReminderKind.Schedule, null, stale = false, emergency = after.hasEmergency(now))
            }
        }
        if (options.timed) reconcile(context, now = now)
    }

    @Synchronized
    fun reconcile(context: Context, rearm: Boolean = false, now: Instant = Instant.now()) {
        val record = context.getSharedPreferences("svitlo_alarms", Context.MODE_PRIVATE)
        val store = DeviceStore(context)
        val options = store.reminders()
        val scheduledTime = record.getLong("armedAt", 0L)
        val enabled = options.timed && canPostReminders(context)
        if (!enabled && scheduledTime == 0L && !rearm) return
        val system = context.getSystemService(AlarmManager::class.java)
        val pending = PendingIntent.getBroadcast(context, 0,
            Intent(context, ReminderReceiver::class.java).setAction(ReminderAction), PendingIntent.FLAG_IMMUTABLE)
        if (!enabled) {
            system.cancel(pending)
            record.edit().remove("armedAt").remove("exact").apply()
            return
        }

        val previous = record.getStringSet("delivered", emptySet()).orEmpty()
        val delivered = recentDeliveries(record, now)
        val places = store.places()
        val schedules = store.schedules(places)
        val events = places.flatMap { place ->
            schedules[place.scheduleKey]?.let { planReminders(place, it, options, now) }.orEmpty()
        }.filterNot { it.id in delivered }

        for (event in events.filter { it.trigger <= now }) {
            if (post(context, store.language(), event.place, event.kind, event.at, event.stale, now = now)) {
                delivered.add(event.id)
            }
        }

        val nextTime = events.asSequence().filter { it.trigger > now }.minOfOrNull { it.trigger.toEpochMilli() }
        val edit = record.edit()
        if (delivered != previous) edit.putStringSet("delivered", delivered)
        if (nextTime == null) {
            if (scheduledTime != 0L || rearm) system.cancel(pending)
            edit.remove("armedAt").remove("exact")
        } else {
            val exact = canSchedulePrecisely(context)
            if (scheduledTime != nextTime || exact != record.getBoolean("exact", false) || rearm) {
                val usedExact = armScheduleAlarm(system, AlarmManager.RTC_WAKEUP, nextTime, pending, exact)
                edit.putLong("armedAt", nextTime).putBoolean("exact", usedExact)
            }
        }
        edit.apply()
    }

    private fun recentDeliveries(record: SharedPreferences, now: Instant): MutableSet<String> {
        val cutoff = now.minus(ReminderHistoryLifetime).epochSecond
        return record.getStringSet("delivered", emptySet()).orEmpty().filterTo(mutableSetOf()) { entry ->
            (entry.substringAfterLast('|').toLongOrNull() ?: 0L) >= cutoff
        }
    }

    @SuppressLint("MissingPermission")
    private fun post(
        context: Context,
        language: Language,
        place: Place,
        kind: ReminderKind,
        time: Instant?,
        stale: Boolean,
        emergency: Boolean = false,
        now: Instant = Instant.now(),
    ): Boolean {
        if (!canPostReminders(context)) return false
        val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language.tag)) }
        val labels = context.createConfigurationContext(config)
        val announcement = when (kind) {
            ReminderKind.Schedule -> R.string.notify_schedule
            ReminderKind.Outage -> R.string.notify_outage
            ReminderKind.Restoration -> R.string.notify_restore
            ReminderKind.TomorrowPublished -> R.string.notify_tomorrow
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        val channelName = labels.getString(announcement)
        manager.createNotificationChannel(NotificationChannel(kind.channel, channelName, NotificationManager.IMPORTANCE_DEFAULT))
        val placeName = place.displayName(language)
        val title = if (kind == ReminderKind.TomorrowPublished) labels.getString(R.string.notification_tomorrow_title)
        else if (time == null) "$placeName · $channelName" else {
            if (time > now) {
                val minutes = ((Duration.between(now, time).toMillis() + 59_999) / 60_000).toInt().coerceAtLeast(1)
                val message = if (kind == ReminderKind.Outage) R.plurals.notification_outage_in else R.plurals.notification_restoration_in
                labels.resources.getQuantityString(message, minutes, minutes)
            } else labels.getString(if (kind == ReminderKind.Outage) R.string.notification_outage_due else R.string.notification_restoration_due)
        }
        val text = if (kind == ReminderKind.TomorrowPublished) placeName else if (time == null) {
            if (emergency) labels.getString(R.string.emergency_message) else labels.getString(R.string.notification_changed_text)
        } else {
            val at = clockTime(time.atZone(KyivZone).minuteOfDay())
            val planned = labels.getString(R.string.notification_event_time, at)
            if (stale) "$planned · ${labels.getString(R.string.stale_schedule)}" else planned
        }
        val open = Intent(context, MainActivity::class.java).apply {
            data = Uri.fromParts("svitlo", place.id, null)
            putExtra(NotificationPlace, place.id)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val openPlace = PendingIntent.getActivity(context, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, kind.channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(when (kind) {
                ReminderKind.Outage -> "🔴 $title"
                ReminderKind.Restoration -> "🟢 $title"
                else -> title
            })
            .setContentText(text)
            .setSubText(placeName.takeIf { time != null })
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openPlace)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .build()
        return try {
            manager.notify(place.id, kind.ordinal, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}

@SuppressLint("ScheduleExactAlarm")
internal fun armScheduleAlarm(
    manager: AlarmManager, type: Int, time: Long, intent: PendingIntent, exact: Boolean,
): Boolean {
    if (exact) {
        try {
            manager.setExactAndAllowWhileIdle(type, time, intent)
            return true
        } catch (_: SecurityException) {
            // Access may be revoked between the check and scheduling.
        }
    }
    manager.setAndAllowWhileIdle(type, time, intent)
    return false
}
