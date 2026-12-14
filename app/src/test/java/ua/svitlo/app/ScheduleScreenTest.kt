package ua.svitlo.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk-rUA-w393dp-h820dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScheduleScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun manualRefreshShowsProgressThenAnErrorWhenNoFeedIsAvailable() {
        val activity = compose.activity
        val app = activity.application
        val store = DeviceStore(app)
        val place = Place("test", "Дім", "luhansk", "leo", "1.1")
        store.places(listOf(place))
        val model = SvitloModel(app)
        compose.runOnUiThread {
            activity.setContent {
                SvitloTheme(Appearance.Dark) {
                    SvitloApp(model, model.ui.collectAsState().value, Instant.now())
                }
            }
        }
        compose.onNodeWithContentDescription("Оновити графіки").performClick()
        compose.waitUntil(timeoutMillis = 3000) {
            shadowOf(Looper.getMainLooper()).idle()
            model.ui.value.pending.isEmpty()
        }
        compose.onNodeWithText("Оновлюємо…").assertIsDisplayed()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))
        compose.onNodeWithText("Не вдалося оновити").assertIsDisplayed()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
        compose.onNodeWithText("Не вдалося оновити").assertDoesNotExist()
    }

    @Test
    fun scheduleDetailsShowTodaysIntervalsAndAnUnpublishedTomorrow() {
        showSchedules()
        compose.onNodeWithText("Робота").assertIsDisplayed()
        capture("addresses.png")
        compose.onNodeWithText("Дім").performClick()
        compose.onNodeWithText("Світло до 19:00").assertIsDisplayed()
        compose.onNodeWithText("13:30–19:00").assertIsDisplayed()
        capture("schedule.png")
        compose.onNodeWithText("Завтра").performClick()
        compose.onNodeWithText("Графік на завтра ще не опубліковано або він недоступний.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Дії з адресою").performClick()
        compose.onNodeWithText("Віджети").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "uk-rUA-sw800dp-w1280dp-h800dp-land-mdpi")
    fun landscapeTabletShowsBothPanesAndWideSettings() {
        showSchedules()
        assertSideBySide()
        capture("tablet-landscape.png")
        compose.onNodeWithText("Робота").performClick()
        compose.onNodeWithText("Мої адреси").assertIsDisplayed()
        compose.onNodeWithText("13:30–16:00").assertIsDisplayed()
        compose.onNodeWithText("Налаштування").performClick()
        compose.onNodeWithText("Тема").assertIsDisplayed()
        compose.onNodeWithText("Сповіщення").assertIsDisplayed()
        assertTrue(compose.onNodeWithText("Сповіщення").fetchSemanticsNode().boundsInRoot.left >
            compose.onNodeWithText("Тема").fetchSemanticsNode().boundsInRoot.right)
        capture("tablet-settings.png")
        compose.onNodeWithText("Адреси").performClick()
        compose.onNodeWithText("13:30–16:00").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "uk-rUA-sw800dp-w800dp-h1280dp-port-mdpi")
    fun portraitTabletKeepsAddressListAndScheduleVisible() {
        showSchedules()
        assertSideBySide()
        capture("tablet-portrait.png")
        compose.onNodeWithText("Завтра").performClick()
        compose.onNodeWithText("Мої адреси").assertIsDisplayed()
        compose.onNodeWithText("Графік на завтра ще не опубліковано або він недоступний.").assertIsDisplayed()
    }

    private fun assertSideBySide() {
        val addresses = compose.onNodeWithText("Мої адреси").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val hours = compose.onNodeWithText("13:30–19:00").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(hours.left > addresses.right)
    }

    private fun showSchedules() {
        val now = Instant.parse("2026-11-28T12:00:00Z")
        val date = now.atZone(KyivZone).toLocalDate()
        val home = Place("home", "Дім", "dnipropetrovsk", "dtek-dnem", "8.1")
        val work = Place("work", "Робота", "dnipropetrovsk", "dtek-dnem", "9.1")
        val slots = completeDay(listOf(TimeSlot(600, 810, SlotKind.Off), TimeSlot(1140, 1350, SlotKind.Off)))!!
        val forecast = DayForecast(date, slots, false, ScheduleSource.Koly, now, now)
        val workForecast = forecast.copy(slots = completeDay(listOf(TimeSlot(810, 960, SlotKind.Off)))!!)
        val state = AppState(listOf(home, work), Language.Ukrainian, Appearance.Dark,
            mapOf(home.scheduleKey!! to ScheduleSnapshot(listOf(forecast), lastChecked = now),
                work.scheduleKey!! to ScheduleSnapshot(listOf(workForecast))), reminders = ReminderSettings(enabled = true))
        val activity = compose.activity
        compose.runOnUiThread {
            Settings.Global.putFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            val model = ViewModelProvider(activity)[SvitloModel::class.java]
            activity.setContent {
                SvitloTheme(Appearance.Dark) {
                    SvitloApp(model, state, now, reminderAccess = ReminderAccess(notifications = true, exactAlarms = true))
                }
            }
        }
    }

    private fun capture(filename: String) {
        System.getenv("SVITLO_CAPTURE_DIR")?.let { output ->
            val screenshot = compose.runOnIdle {
                val root = compose.activity.findViewById<View>(android.R.id.content)
                Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also {
                    root.draw(Canvas(it))
                }
            }
            File(output, filename).outputStream().use {
                screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }
}
