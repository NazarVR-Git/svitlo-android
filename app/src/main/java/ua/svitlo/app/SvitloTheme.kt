package ua.svitlo.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

private val Ink = Color(0xFF18191B)
private val NeutralLight = lightColorScheme(
    primary = Color(0xFF33383A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE7E5E0),
    onPrimaryContainer = Ink,
    background = Color(0xFFF7F6F3),
    onBackground = Ink,
    surface = Color(0xFFF7F6F3),
    onSurface = Ink,
    onSurfaceVariant = Color(0xFF61605E),
    outline = Color(0xFF777572),
    outlineVariant = Color(0xFFDCDAD5),
    surfaceContainerLow = Color(0xFFF2F0EC),
    surfaceContainer = Color(0xFFECEAE6),
    surfaceContainerHigh = Color(0xFFE6E4E0),
    surfaceContainerHighest = Color(0xFFE1DFDA),
)

private val NeutralDark = darkColorScheme(
    primary = Color(0xFFE9E9EA),
    onPrimary = Color(0xFF212224),
    primaryContainer = Color(0xFF37383A),
    onPrimaryContainer = Color(0xFFF1F1F2),
    background = Color(0xFF17181A),
    onBackground = Color(0xFFF1F1F2),
    surface = Color(0xFF17181A),
    onSurface = Color(0xFFF1F1F2),
    onSurfaceVariant = Color(0xFFB6B7BA),
    outline = Color(0xFF929396),
    outlineVariant = Color(0xFF393A3C),
    surfaceContainerLow = Color(0xFF1D1E20),
    surfaceContainer = Color(0xFF222326),
    surfaceContainerHigh = Color(0xFF292A2D),
    surfaceContainerHighest = Color(0xFF333437),
)

private val SvitloTypography = Typography(
    headlineLarge = TextStyle(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
)

internal data class StatusColors(
    val on: Color,
    val off: Color,
    val offHatch: Color,
    val possible: Color,
    val possibleHatch: Color,
    val unknown: Color,
) {
    fun fill(kind: SlotKind) = when (kind) {
        SlotKind.On -> on
        SlotKind.Off -> off
        SlotKind.Possible -> possible
        SlotKind.Unknown -> unknown
    }
}

internal val LocalStatusColors = staticCompositionLocalOf {
    StatusColors(Color(0xFF9CAF97), Color(0xFFE7B38D), Color(0xFF8B582E),
        Color(0xFFC9C8D6), Color(0xFF68657B), Color(0xFFB8B8B3))
}

internal fun isDark(appearance: Appearance, systemDark: Boolean) =
    appearance == Appearance.Dark || (appearance == Appearance.System && systemDark)

@Composable
internal fun SvitloTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = isDark(appearance, isSystemInDarkTheme())
    val scheme = when {
        appearance == Appearance.System && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> NeutralDark
        else -> NeutralLight
    }
    val status = if (dark) {
        StatusColors(Color(0xFF91AE8D), Color(0xFFF0BA8B), Color(0xFF8C5430),
            Color(0xFFAAA7BA), Color(0xFF504A65), Color(0xFF6D6D72))
    } else LocalStatusColors.current
    MaterialTheme(colorScheme = scheme, typography = SvitloTypography) {
        CompositionLocalProvider(
            LocalContentColor provides scheme.onSurface,
            LocalStatusColors provides status,
            content = content,
        )
    }
}

@Composable
internal fun isBatterySaverOn(): Boolean {
    val context = LocalContext.current.applicationContext
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    var enabled by remember(power) { mutableStateOf(power?.isPowerSaveMode == true) }
    DisposableEffect(context, power) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                enabled = power?.isPowerSaveMode == true
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        enabled = power?.isPowerSaveMode == true
        onDispose { context.unregisterReceiver(receiver) }
    }
    return enabled
}
