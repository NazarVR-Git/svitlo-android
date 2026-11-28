package ua.svitlo.app

import android.content.Context
import android.Manifest
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityTest {
    @get:Rule(order = 0)
    val emptyPreferences = TestRule { test, _ ->
        object : Statement() {
            override fun evaluate() {
                val context = ApplicationProvider.getApplicationContext<Context>()
                context.getSharedPreferences("svitlo", Context.MODE_PRIVATE).edit().clear().commit()
                Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
                test.evaluate()
            }
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun themeAndLanguagePersistAcrossActivityRecreation() {
        compose.onNodeWithText("Мої адреси").assertIsDisplayed()
        compose.onNodeWithText("Налаштування").performClick()
        compose.onNodeWithText("Темна").performClick()
        scrollToSetting(2)
        compose.onNodeWithText("English").performClick()
        scrollToSetting(0)
        compose.onNodeWithText("Theme").assertExists()
        compose.onNodeWithText("Dark").assertIsSelected()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Theme").assertIsDisplayed()
        compose.onNodeWithText("Dark").assertIsSelected()
        scrollToSetting(2)
        compose.onNodeWithText("Русский").performClick()
        compose.onNodeWithText("Язык").assertIsDisplayed()
    }

    @Test
    fun aRegionWithoutPublicGroupDataCanStillBeSavedAndReopened() {
        compose.onNode(hasText("Налаштування") or hasText("Настройки") or hasText("Settings")).performClick()
        scrollToSetting(2)
        compose.onNodeWithText("Українська").performClick()
        compose.onNodeWithText("Додати").performClick()
        compose.onNodeWithText("Вибрати область").performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("Луганська")
        compose.onNodeWithText("Луганська область").performClick()
        compose.onNodeWithText("Зберегти").performClick()
        compose.onNodeWithText("Потрібна черга").assertExists()
        compose.onNodeWithText("Адреси").performClick()
        compose.onNodeWithText("Луганська обл.").performClick()
        compose.onNodeWithText("Потрібна черга").assertExists()
        compose.onNodeWithText("Список операторів").assertDoesNotExist()
    }

    @Test
    fun alertSliderAndBlurSwitchSaveTheirValues() {
        val context = compose.activity.application
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val store = DeviceStore(context)
        compose.onNode(hasText("Налаштування") or hasText("Настройки") or hasText("Settings")).performClick()
        scrollToSetting(2)
        compose.onNodeWithText("Українська").performClick()
        scrollToSetting(0)
        compose.onNodeWithText("Розмиття нижньої панелі").performClick().assertIsOff()
        assertFalse(store.dockBlur())

        scrollToSetting(1)
        compose.onNodeWithText("Сповіщення").performClick()
        val slider = hasContentDescription("Попередити за 15 хв")
        compose.onNode(slider).performSemanticsAction(SemanticsActions.SetProgress) { it(27f) }
        compose.onNodeWithText("Попередити за 27 хв").assertExists()
        assertEquals(27, store.reminders().leadMinutes)

        compose.onNodeWithText("Сповіщення").performClick().assertIsOff()
        assertFalse(store.reminders().enabled)
        assertEquals(27, store.reminders().leadMinutes)
    }

    private fun scrollToSetting(index: Int) {
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(index)
    }
}
