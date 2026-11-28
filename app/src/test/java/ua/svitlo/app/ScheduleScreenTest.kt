package ua.svitlo.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import android.view.View
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk-rUA-w393dp-h820dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScheduleScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun scheduleDetailsShowTodaysIntervalsAndAnUnpublishedTomorrow() {
        val now = Instant.parse("2026-11-28T12:00:00Z")
        val date = now.atZone(KyivZone).toLocalDate()
        val home = Place("home", "Дім", "dnipropetrovsk", "dtek-dnem", null, testServiceAddress)
        val slots = completeDay(listOf(TimeSlot(600, 810, SlotKind.Off), TimeSlot(1140, 1350, SlotKind.Off)))!!
        val forecast = DayForecast(date, slots, false, ScheduleSource.Koly, now, now)
        val state = AppState(listOf(home), Language.Ukrainian, Appearance.Dark,
            mapOf(home.scheduleKey!! to ScheduleSnapshot(listOf(forecast))))
        val activity = compose.activity
        compose.runOnUiThread {
            Settings.Global.putFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            val model = ViewModelProvider(activity)[SvitloModel::class.java]
            activity.setContent { SvitloTheme(Appearance.Dark) { SvitloApp(model, state, now) } }
        }
        compose.onNodeWithText("Дім").performClick()
        compose.onNodeWithText("Світло до 19:00").assertIsDisplayed()
        compose.onNodeWithText("13:30–19:00").assertIsDisplayed()
        System.getenv("SVITLO_CAPTURE_DIR")?.let { output ->
            val screenshot = compose.runOnIdle {
                val root = activity.findViewById<View>(android.R.id.content)
                Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also {
                    root.draw(Canvas(it))
                }
            }
            File(output, "android-dark-details.png").outputStream().use {
                screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        compose.onNodeWithText("Завтра").performClick()
        compose.onNodeWithText("Графік на завтра ще не опубліковано або він недоступний.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Дії з адресою").performClick()
        compose.onNodeWithText("Віджети").assertIsDisplayed()
    }
}
