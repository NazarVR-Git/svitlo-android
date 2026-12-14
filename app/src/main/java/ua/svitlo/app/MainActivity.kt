package ua.svitlo.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val model by viewModels<SvitloModel> { ViewModelProvider.AndroidViewModelFactory(application) }
    private var now by mutableStateOf(Instant.now())
    private var placeFromNotification by mutableStateOf<String?>(null)
    private var reminderAccess by mutableStateOf(ReminderAccess())
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        updateReminderAccess()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        placeFromNotification = intent.getStringExtra(NotificationPlace)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        setContent {
            val ui by model.ui.collectAsStateWithLifecycle()
            val current = LocalConfiguration.current
            val localized = remember(current, ui.language) {
                val config = Configuration(current).apply { setLocale(Locale.forLanguageTag(ui.language.tag)) }
                createConfigurationContext(config)
            }
            val dark = isDark(ui.appearance, isSystemInDarkTheme())
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            LaunchedEffect(model) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    launch {
                        while (true) {
                            model.refreshAll()
                            delay(180_000)
                        }
                    }
                    while (true) {
                        now = Instant.now()
                        delay(60_000L - now.toEpochMilli() % 60_000L)
                    }
                }
            }
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration,
            ) {
                SvitloTheme(ui.appearance) {
                    SvitloApp(
                        model, ui, now,
                        notificationPlace = placeFromNotification,
                        onNotificationOpened = {
                            placeFromNotification = null
                            intent.removeExtra(NotificationPlace)
                        },
                        reminderAccess = reminderAccess,
                        onRequestNotifications = ::requestNotifications,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        now = Instant.now()
        updateReminderAccess()
    }

    private fun updateReminderAccess() {
        reminderAccess = ReminderAccess(canPostReminders(this), canSchedulePrecisely(this))
        model.reconcileReminders()
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            updateReminderAccess()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        now = Instant.now()
        setIntent(intent)
        placeFromNotification = intent.getStringExtra(NotificationPlace)
    }
}
