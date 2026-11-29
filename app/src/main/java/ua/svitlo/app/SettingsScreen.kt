package ua.svitlo.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private const val SupportUrl = "https://send.monobank.ua/jar/RRU1ieoNA"

internal data class ReminderAccess(val notifications: Boolean = false, val exactAlarms: Boolean = false)

@Composable
internal fun SettingsScreen(
    state: AppState,
    bottom: Dp,
    model: SvitloModel,
    access: ReminderAccess,
    onRequestNotifications: () -> Unit,
    twoColumns: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val appearance: @Composable () -> Unit = {
        Column {
            val themes = listOf(stringResource(R.string.theme_system), stringResource(R.string.theme_light),
                stringResource(R.string.theme_dark))
            SectionTitle(stringResource(R.string.theme))
            SegmentPicker(themes, state.appearance.ordinal, { model.appearance(Appearance.entries[it]) })
            Spacer(Modifier.height(10.dp))
            SettingSwitch(stringResource(R.string.dock_blur), state.dockBlur, model::dockBlur)
            HorizontalDivider(color = colors.outlineVariant)
        }
    }
    val languages: @Composable () -> Unit = {
        Column(Modifier.padding(top = 22.dp).selectableGroup()) {
            SectionTitle(stringResource(R.string.language))
            Language.entries.forEach { language ->
                val selected = language == state.language
                Row(Modifier.fillMaxWidth().heightIn(min = 51.dp)
                    .selectable(selected, role = Role.RadioButton, onClick = { model.language(language) })
                    .padding(horizontal = 3.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(language.label, modifier = Modifier.weight(1f))
                    if (selected) Icon(Icons.Outlined.Check, contentDescription = null,
                        modifier = Modifier.size(20.dp))
                }
                HorizontalDivider(color = colors.outlineVariant)
            }
        }
    }
    val support: @Composable () -> Unit = {
        Column(Modifier.padding(top = 23.dp)) {
            SectionTitle(stringResource(R.string.support_author))
            WebLink(stringResource(R.string.support_monobank), SupportUrl)
        }
    }
    Page(bottom, header = { Heading(stringResource(R.string.settings)) }, maxWidth = if (twoColumns) 960.dp else 680.dp) {
        if (twoColumns) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                    Column(Modifier.weight(1f)) {
                        appearance()
                        languages()
                        support()
                    }
                    Column(Modifier.weight(1f)) {
                        NotificationSettings(state.reminders, access, model::reminders, onRequestNotifications, inset = 0.dp)
                    }
                }
            }
        } else {
            item { appearance() }
            item { NotificationSettings(state.reminders, access, model::reminders, onRequestNotifications) }
            item { languages() }
            item { support() }
        }
    }
}

@Composable
private fun NotificationSettings(
    options: ReminderSettings,
    access: ReminderAccess,
    onChange: (ReminderSettings) -> Unit,
    onRequestNotifications: () -> Unit,
    inset: Dp = 22.dp,
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.padding(top = inset)) {
        val shape = RoundedCornerShape(16.dp)
        SettingSwitch(
            label = stringResource(R.string.notify_section),
            checked = options.enabled,
            onChecked = { checked ->
                onChange(options.copy(enabled = checked))
                if (checked && !access.notifications) onRequestNotifications()
            },
            subtitle = stringResource(R.string.notify_master_hint),
            modifier = Modifier.clip(shape).background(scheme.surfaceContainerLow),
            insets = 13.dp,
        )
        Spacer(Modifier.height(6.dp))
        SettingSwitch(
            stringResource(R.string.notify_schedule), options.enabled && options.scheduleChanges,
            { onChange(options.copy(scheduleChanges = it)) }, enabled = options.enabled,
            subtitle = stringResource(R.string.notify_schedule_hint),
        )
        HorizontalDivider(color = scheme.outlineVariant)
        SettingSwitch(
            stringResource(R.string.notify_tomorrow), options.enabled && options.tomorrowPublished,
            { onChange(options.copy(tomorrowPublished = it)) }, enabled = options.enabled,
            subtitle = stringResource(R.string.notify_tomorrow_hint),
        )
        HorizontalDivider(color = scheme.outlineVariant)
        SettingSwitch(
            stringResource(R.string.notify_outage), options.enabled && options.outage,
            { onChange(options.copy(outage = it)) }, enabled = options.enabled,
        )
        HorizontalDivider(color = scheme.outlineVariant)
        SettingSwitch(
            stringResource(R.string.notify_restore), options.enabled && options.restoration,
            { onChange(options.copy(restoration = it)) }, enabled = options.enabled,
        )
        HorizontalDivider(color = scheme.outlineVariant)
        var slider by remember(options.leadMinutes) { mutableFloatStateOf(options.leadMinutes.toFloat()) }
        val minutes = slider.roundToInt()
        val enabled = options.timed
        val leadTitle = if (minutes == 0) stringResource(R.string.notify_at_start) else
            stringResource(R.string.notify_lead, minutes)
        Text(leadTitle, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 15.dp),
            color = if (enabled) scheme.onSurface else scheme.onSurfaceVariant)
        Slider(
            value = slider,
            onValueChange = { slider = it },
            onValueChangeFinished = { onChange(options.copy(leadMinutes = slider.roundToInt())) },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = leadTitle },
            valueRange = 0f..MaximumLeadMinutes.toFloat(),
            steps = MaximumLeadMinutes - 1,
            enabled = enabled,
        )
        if (options.enabled && !access.notifications) {
            LinkRow(stringResource(R.string.notify_permission)) {
                openAndroidSettings(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }
        } else if (options.timed && !access.exactAlarms && Build.VERSION.SDK_INT >= 31) {
            LinkRow(stringResource(R.string.exact_permission)) {
                openAndroidSettings(context, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.fromParts("package", context.packageName, null)))
            }
            Text(stringResource(R.string.exact_permission_hint), style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant)
        }
        if (options.timed) {
            Text(stringResource(R.string.notify_planned), style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 5.dp, bottom = 13.dp))
        }
        HorizontalDivider(color = scheme.outlineVariant)
    }
}

private fun openAndroidSettings(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
private fun SectionTitle(label: String) {
    Text(label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 9.dp))
}

@Composable
private fun SettingSwitch(
    label: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    subtitle: String? = null,
    insets: Dp = 0.dp,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().heightIn(min = 54.dp)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChecked)
            .padding(horizontal = insets, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleMedium,
                color = if (enabled) scheme.onSurface else scheme.onSurfaceVariant)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant) }
        }
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}
