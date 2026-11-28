package ua.svitlo.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val PulseApi = "https://svitlopulse.andrewboyko.name/api/v1"
private const val KolyApi = "https://vkardin.github.io/koly/v1"
private const val YasnoApi = "https://app.yasno.ua/api/blackout-service/public/shutdowns"

private class PublicJsonClient {
    private data class CacheEntry(val result: Any?, val etag: String?, val checkedAt: Instant)
    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    suspend fun get(url: String): Any? = locks.getOrPut(url) { Mutex() }.withLock {
        val saved = cache[url]
        if (saved != null && Duration.between(saved.checkedAt, Instant.now()).seconds < 35) {
            return@withLock saved.result
        }
        val result = withContext(Dispatchers.IO) { download(url, saved) }
        cache[url] = result
        result.result
    }

    private fun download(url: String, saved: CacheEntry?): CacheEntry {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 5500
            connection.readTimeout = 6500
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "Svitlo/1.1.1 (Android)")
            saved?.etag?.let { connection.setRequestProperty("If-None-Match", it) }
            val checkedAt = Instant.now()
            when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_OK -> {
                    val text = connection.inputStream.use { stream ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = stream.read(buffer)
                            if (read < 0) break
                            if (output.size() + read > 2_000_000) throw IOException("Schedule response too large")
                            output.write(buffer, 0, read)
                        }
                        output.toString(Charsets.UTF_8.name())
                    }
                    val json = try {
                        JSONTokener(text).nextValue().also {
                            if (it !is JSONObject && it !is JSONArray) throw IOException("Invalid schedule JSON")
                        }
                    } catch (error: org.json.JSONException) {
                        throw IOException("Invalid schedule JSON", error)
                    }
                    CacheEntry(json, connection.getHeaderField("ETag"), checkedAt)
                }
                HttpURLConnection.HTTP_NOT_MODIFIED -> saved?.copy(checkedAt = checkedAt)
                    ?: throw IOException("HTTP 304 without a cached response")
                HttpURLConnection.HTTP_NOT_FOUND -> CacheEntry(null, null, checkedAt)
                else -> throw IOException("Schedule HTTP $code")
            }
        } finally {
            connection.disconnect()
        }
    }
}

internal class ScheduleRepository {
    private data class HttpResult(val body: JSONObject?, val failed: Boolean = false)
    private val client = PublicJsonClient()

    private suspend fun read(url: String): HttpResult = try {
        HttpResult(client.get(url) as? JSONObject)
    } catch (_: IOException) {
        HttpResult(null, failed = true)
    }

    suspend fun lookupGroups(region: Region, operator: GridOperator): List<String> = coroutineScope {
        if (operator.addressDirectory != null) return@coroutineScope emptyList()
        val mirror = async { operator.mirrorId?.let { read("$KolyApi/regions/$it.json").body } }
        val pulse = async {
            if (operator.pulseId == null) null else read("$PulseApi/oblasts/${region.pulseSlug}").body
        }
        val mirrorGroups = mirror.await()?.optJSONArray("days").objects().flatMap { day ->
            day.optJSONObject("groups")?.keys()?.asSequence()?.toList().orEmpty()
        }
        val pulseGroups = pulse.await()?.optJSONArray("groups").objects().mapNotNull { group ->
            group.optString("group").takeIf { group.optString("operator_id") == operator.pulseId }
        }
        val published = (mirrorGroups + pulseGroups).filter(operator::allowsGroup).distinct()
        published.ifEmpty { operator.groups }.sortedWith(
            compareBy({ it.substringBefore('.').toIntOrNull() ?: 0 },
                { it.substringAfter('.', "").toIntOrNull() ?: 0 }),
        )
    }

    suspend fun addresses(area: YasnoArea, field: AddressField, query: String, city: Int?, street: Int?): List<AddressOption>? {
        val parameters = buildString {
            append(area.parameters)
            if (city != null) append("&cityId=$city")
            if (street != null) append("&streetId=$street")
            append("&query=").append(URLEncoder.encode(query, Charsets.UTF_8.name()))
        }
        return try {
            (client.get("$YasnoApi/addresses/v2/${field.endpoint}?$parameters") as? JSONArray).objects()
                .mapNotNull { item ->
                    val id = item.optInt("id").takeIf { it > 0 } ?: return@mapNotNull null
                    val label = item.optString("value").takeIf(String::isNotBlank) ?: return@mapNotNull null
                    AddressOption(id, label)
                }.distinctBy(AddressOption::id)
        } catch (_: IOException) {
            null
        }
    }

    private suspend fun loadAddress(area: YasnoArea, address: ServiceAddress, previous: ScheduleSnapshot?): ScheduleSnapshot = coroutineScope {
        val path = buildString {
            append("$YasnoApi/addresses/v2/group?").append(area.parameters)
            address.city?.let { append("&cityId=${it.id}") }
            append("&streetId=${address.street.id}&houseId=${address.house.id}")
        }
        val groupResponse = async { read(path) }
        val published = async { read("$YasnoApi/${area.schedulePath}") }
        val binding = groupResponse.await()
        val group = binding.body?.optInt("group")?.takeIf { it > 0 }
        val subgroup = binding.body?.optInt("subgroup")?.takeIf { it > 0 }
        val schedule = published.await()
        val now = Instant.now()
        val parsed = if (group != null && subgroup != null) {
            schedule.body?.let { ScheduleParser.yasno(it, "$group.$subgroup", now) }
        } else null
        val failed = binding.failed || schedule.failed
        chooseSchedule(listOfNotNull(parsed), previous.takeIf { failed }, now, failed)
    }

    suspend fun load(place: Place, previous: ScheduleSnapshot?): ScheduleSnapshot = coroutineScope {
        val operator = place.operator
        operator.addressDirectory?.let { area ->
            return@coroutineScope place.address?.let { loadAddress(area, it, previous) } ?: ScheduleSnapshot()
        }
        val group = place.group ?: return@coroutineScope ScheduleSnapshot()
        val mirror = async { operator.mirrorId?.let { read("$KolyApi/regions/$it.json") } }
        val pulse = async { operator.pulseId?.let { read("$PulseApi/groups/$it/$group") } }
        val primary = mirror.await()
        val secondary = pulse.await()
        val readings = listOfNotNull(
            primary?.body?.let { ScheduleParser.mirror(it, group) },
            secondary?.body?.let { ScheduleParser.pulse(it, group) },
        )
        chooseSchedule(readings, previous, Instant.now(), primary?.failed == true || secondary?.failed == true)
    }
}

internal enum class Appearance(val value: String) {
    System("system"), Light("light"), Dark("dark");

    companion object {
        fun from(value: String?) = entries.firstOrNull { it.value == value } ?: System
    }
}

internal class DeviceStore(context: Context) {
    private val prefs = context.getSharedPreferences("svitlo", Context.MODE_PRIVATE)

    fun language() = Language.from(prefs.getString("language", null))
    fun appearance() = Appearance.from(prefs.getString("appearance", null))
    fun dockBlur() = prefs.getBoolean("dockBlur", true)
    fun reminders() = ReminderSettings(
        enabled = prefs.getBoolean("remindersEnabled", false),
        scheduleChanges = prefs.getBoolean("reminderScheduleChanges", true),
        outage = prefs.getBoolean("reminderOutage", true),
        restoration = prefs.getBoolean("reminderRestoration", true),
        leadMinutes = prefs.getInt("reminderLeadMinutes", 15).coerceIn(0, MaximumLeadMinutes),
    )

    fun language(value: Language) = prefs.edit().putString("language", value.tag).apply()
    fun appearance(value: Appearance) = prefs.edit().putString("appearance", value.value).apply()
    fun dockBlur(value: Boolean) = prefs.edit().putBoolean("dockBlur", value).apply()
    fun reminders(value: ReminderSettings) = prefs.edit().putBoolean("remindersEnabled", value.enabled)
        .putBoolean("reminderScheduleChanges", value.scheduleChanges)
        .putBoolean("reminderOutage", value.outage)
        .putBoolean("reminderRestoration", value.restoration)
        .putInt("reminderLeadMinutes", value.leadMinutes).apply()

    fun places(): List<Place> = runCatching {
        JSONArray(prefs.getString("places", "[]")).objects().mapNotNull { item ->
            val region = Regions.find(item.optString("region")) ?: return@mapNotNull null
            val operator = region.operators.firstOrNull { it.id == item.optString("operator") }
                ?: return@mapNotNull null
            val id = item.optString("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
            Place(id, item.optString("label"), region.id, operator.id,
                item.optString("group").takeIf(ValidQueue::matches), ServiceAddress.decode(item.optJSONObject("address")))
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    fun places(value: List<Place>) {
        val array = JSONArray()
        value.forEach { place ->
            array.put(JSONObject()
                .put("id", place.id)
                .put("label", place.label)
                .put("region", place.regionId)
                .put("operator", place.operatorId)
                .put("group", place.group)
                .put("address", place.address?.encode()))
        }
        prefs.edit().putString("places", array.toString()).apply()
    }

    fun schedule(key: String): ScheduleSnapshot? = runCatching {
        val raw = prefs.getString("schedule/$key", null) ?: return null
        decodeSnapshot(JSONObject(raw))
    }.getOrNull()

    fun schedule(key: String, snapshot: ScheduleSnapshot) {
        prefs.edit().putString("schedule/$key", encodeSnapshot(snapshot).toString()).apply()
    }

    fun forgetSchedule(key: String) = prefs.edit().remove("schedule/$key").apply()

    fun schedules(places: List<Place>) = places.mapNotNull(Place::scheduleKey).distinct()
        .mapNotNull { key -> schedule(key)?.let { key to it } }.toMap()

    private fun encodeSnapshot(snapshot: ScheduleSnapshot): JSONObject {
        val days = JSONArray()
        snapshot.forecasts.forEach { day ->
            val slots = JSONArray()
            day.slots.forEach { slot -> slots.put(JSONArray().put(slot.start).put(slot.end).put(slot.kind.name)) }
            days.put(JSONObject()
                .put("date", day.date.toString())
                .put("slots", slots)
                .put("none", day.noScheduledOutages)
                .put("source", day.source.name)
                .put("updated", day.updatedAt?.toString())
                .put("checked", day.checkedAt.toString())
                .put("stale", day.markedStale))
        }
        return JSONObject()
            .put("days", days)
            .put("emergency", snapshot.emergencyAt?.toString())
            .put("lastChecked", snapshot.lastChecked?.toString())
            .put("failed", snapshot.failed)
    }

    private fun decodeSnapshot(root: JSONObject): ScheduleSnapshot {
        val days = root.optJSONArray("days").objects().mapNotNull { item ->
            val date = parseDate(item.optString("date")) ?: return@mapNotNull null
            val checked = parseTimestamp(item.optString("checked")) ?: return@mapNotNull null
            val source = ScheduleSource.entries.firstOrNull { it.name == item.optString("source") }
                ?: return@mapNotNull null
            val rawSlots = item.optJSONArray("slots") ?: return@mapNotNull null
            val slots = (0 until rawSlots.length()).map { ix ->
                val slot = rawSlots.getJSONArray(ix)
                TimeSlot(slot.getInt(0), slot.getInt(1), SlotKind.valueOf(slot.getString(2)))
            }
            DayForecast(date, slots, item.optBoolean("none"), source,
                parseTimestamp(item.optString("updated")), checked, item.optBoolean("stale"))
        }
        return ScheduleSnapshot(days, parseTimestamp(root.optString("emergency")),
            parseTimestamp(root.optString("lastChecked")), root.optBoolean("failed"))
    }
}

internal data class AppState(
    val places: List<Place>,
    val language: Language,
    val appearance: Appearance,
    val schedules: Map<String, ScheduleSnapshot>,
    val pending: Set<String> = emptySet(),
    val dockBlur: Boolean = true,
    val reminders: ReminderSettings = ReminderSettings(),
) {
    fun schedule(place: Place) = schedules[place.scheduleKey]
}

internal class SvitloModel(application: Application) : AndroidViewModel(application) {
    private val context = application
    private val store = DeviceStore(application)

    private val state = MutableStateFlow(store.places().let { places ->
        AppState(places, store.language(), store.appearance(), store.schedules(places),
            dockBlur = store.dockBlur(), reminders = store.reminders())
    })
    val ui = state.asStateFlow()

    fun language(value: Language) {
        store.language(value)
        state.value = state.value.copy(language = value)
        viewModelScope.launch(Dispatchers.IO) { WidgetRuntime.refresh(context) }
    }

    fun appearance(value: Appearance) {
        store.appearance(value)
        state.value = state.value.copy(appearance = value)
        viewModelScope.launch(Dispatchers.IO) { WidgetRuntime.refresh(context) }
    }

    fun dockBlur(value: Boolean) {
        store.dockBlur(value)
        state.value = state.value.copy(dockBlur = value)
    }

    fun reminders(value: ReminderSettings) {
        store.reminders(value)
        state.value = state.value.copy(reminders = value)
        reconcileReminders()
    }

    fun reconcileReminders() {
        viewModelScope.launch(Dispatchers.IO) { ReminderRuntime.configure(context) }
    }

    suspend fun groups(region: Region, operator: GridOperator) = ScheduleSync.groups(region, operator)

    suspend fun addresses(area: YasnoArea, field: AddressField, query: String, city: Int?, street: Int?) =
        ScheduleSync.addresses(area, field, query, city, street)

    fun save(id: String?, label: String, region: Region, operator: GridOperator, group: String?, address: ServiceAddress?): Place {
        val valid = group?.takeIf(operator::allowsGroup)
        val place = Place(id ?: UUID.randomUUID().toString(), label.trim(), region.id, operator.id, valid, address)
        val old = state.value.places.firstOrNull { it.id == place.id }
        val places = if (old == null) state.value.places + place else {
            state.value.places.map { if (it.id == place.id) place else it }
        }
        updatePlaces(places, old?.scheduleKey)
        refresh(place)
        return place
    }

    fun delete(place: Place) = updatePlaces(state.value.places.filterNot { it.id == place.id }, place.scheduleKey)

    private fun updatePlaces(places: List<Place>, oldKey: String?) {
        store.places(places)
        val unused = oldKey?.takeIf { key -> places.none { it.scheduleKey == key } }
        unused?.let(store::forgetSchedule)
        val schedules = if (unused == null) state.value.schedules else state.value.schedules - unused
        state.value = state.value.copy(places = places, schedules = schedules)
        viewModelScope.launch(Dispatchers.IO) {
            WidgetRuntime.refresh(context)
            ReminderRuntime.configure(context)
        }
    }

    fun refreshAll() {
        val places = state.value.places
        state.value = state.value.copy(schedules = store.schedules(places))
        places.forEach(::refresh)
    }

    fun refresh(place: Place) {
        val key = place.scheduleKey ?: return
        if (key in state.value.pending) return
        state.value = state.value.copy(pending = state.value.pending + key)
        viewModelScope.launch {
            try {
                val snapshot = ScheduleSync.refresh(context, place)
                if (snapshot != null && state.value.places.any { it.scheduleKey == key }) {
                    state.value = state.value.copy(schedules = state.value.schedules + (key to snapshot))
                }
            } finally {
                state.value = state.value.copy(pending = state.value.pending - key)
            }
        }
    }
}

internal object ScheduleSync {
    private val repository = ScheduleRepository()
    private val concurrency = Semaphore(3)
    private val locks = ConcurrentHashMap<String, Mutex>()

    suspend fun groups(region: Region, operator: GridOperator) = repository.lookupGroups(region, operator)

    suspend fun addresses(area: YasnoArea, field: AddressField, query: String, city: Int?, street: Int?) =
        repository.addresses(area, field, query, city, street)

    suspend fun refresh(context: Context, place: Place): ScheduleSnapshot? {
        val key = place.scheduleKey ?: return null
        return withContext(Dispatchers.IO) {
            locks.getOrPut(key) { Mutex() }.withLock {
                val store = DeviceStore(context)
                val before = store.schedule(key)
                val after = concurrency.withPermit { repository.load(place, before) }
                val current = store.places().filter { it.scheduleKey == key }
                if (current.isEmpty()) return@withLock null
                store.schedule(key, after)
                ReminderRuntime.onSchedule(context, key, before, after)
                WidgetRuntime.refresh(context, key)
                after
            }
        }
    }
}
