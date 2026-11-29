package ua.svitlo.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk-rUA-w393dp-h820dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetConfigScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<WidgetConfigActivity>()

    @Test
    fun creationShowsCustomColorAndAnAddActionWithoutSave() {
        compose.onNodeWithText("Зберегти").assertDoesNotExist()
        compose.onNodeWithText("Власний колір").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Додати на головний екран").performScrollTo().assertIsDisplayed()
    }
}
