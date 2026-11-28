package ua.svitlo.app

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeDefaults
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import java.io.Serializable
import java.time.Instant

private enum class Screen { Addresses, Details, Add, Settings }
private data class PageRoute(val screen: Screen, val placeId: String? = null) : Serializable {
    val key get() = "${screen.name}/${placeId.orEmpty()}"
}

@Composable
internal fun SvitloApp(
    model: SvitloModel,
    state: AppState,
    now: Instant,
    notificationPlace: String? = null,
    onNotificationOpened: () -> Unit = {},
    reminderAccess: ReminderAccess = ReminderAccess(),
    onRequestNotifications: () -> Unit = {},
) {
    val addresses = PageRoute(Screen.Addresses)
    var route by rememberSaveable { mutableStateOf(addresses) }
    val screenStates = rememberSaveableStateHolder()
    val active = if (route.screen == Screen.Details && state.places.none { it.id == route.placeId }) addresses else route
    fun closeForm(form: PageRoute) {
        screenStates.removeState(form.key)
        route = form.placeId?.let { PageRoute(Screen.Details, it) } ?: addresses
    }

    LaunchedEffect(notificationPlace) {
        if (notificationPlace != null) {
            if (state.places.any { it.id == notificationPlace }) route = PageRoute(Screen.Details, notificationPlace)
            onNotificationOpened()
        }
    }
    BackHandler(active.screen != Screen.Addresses) {
        if (active.screen == Screen.Add) closeForm(active) else route = addresses
    }

    val haze = remember { HazeState() }
    val blur = state.dockBlur && HazeDefaults.blurEnabled() && !isBatterySaverOn()
    val scheme = MaterialTheme.colorScheme
    val keyboardInset = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val navigationInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val keyboardOpen = keyboardInset > navigationInset
    val dockHeight = if (LocalDensity.current.fontScale > 1.3f) 96.dp else 76.dp
    val bottom = if (keyboardOpen) keyboardInset + 16.dp else navigationInset + dockHeight + 24.dp

    Box(Modifier.fillMaxSize().background(scheme.surface)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        Box(Modifier.fillMaxSize().then(if (blur) Modifier.hazeSource(haze) else Modifier)
            .background(scheme.surface).statusBarsPadding()) {
            PageTransition(active) { page ->
                screenStates.SaveableStateProvider(page.key) {
                    val place = state.places.firstOrNull { it.id == page.placeId }
                    when (page.screen) {
                        Screen.Addresses -> AddressesScreen(
                            state, now, bottom,
                            onRefresh = model::refreshAll,
                            onAdd = { route = PageRoute(Screen.Add) },
                            onOpen = { route = PageRoute(Screen.Details, it.id) },
                        )
                        Screen.Details -> if (place != null) {
                            DetailsScreen(
                                place = place,
                                snapshot = state.schedule(place),
                                pending = place.scheduleKey in state.pending,
                                language = state.language,
                                now = now,
                                bottom = bottom,
                                onBack = { route = addresses },
                                onRefresh = { model.refresh(place) },
                                onEdit = { route = PageRoute(Screen.Add, place.id) },
                                onDelete = {
                                    screenStates.removeState(page.key)
                                    model.delete(place)
                                    route = addresses
                                },
                            )
                        }
                        Screen.Add -> AddressForm(
                            model = model,
                            editing = place,
                            language = state.language,
                            bottom = bottom,
                            onBack = { closeForm(page) },
                            onSaved = {
                                screenStates.removeState(page.key)
                                route = PageRoute(Screen.Details, it.id)
                            },
                        )
                        Screen.Settings -> SettingsScreen(state, bottom, model, reminderAccess, onRequestNotifications)
                    }
                }
            }
        }
        if (!keyboardOpen) {
            Dock(
                current = active.screen,
                haze = haze,
                blur = blur,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 8.dp)
                    .padding(horizontal = 14.dp),
                onAddresses = { route = addresses },
                onAdd = {
                    if (active.screen != Screen.Add) route = PageRoute(Screen.Add)
                },
                onSettings = { route = PageRoute(Screen.Settings) },
            )
        }
    }
}

@Composable
private fun PageTransition(active: PageRoute, content: @Composable (PageRoute) -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val motion = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    if (motion == 0f) {
        Box(Modifier.fillMaxSize()) { content(active) }
        return
    }
    AnimatedContent(
        targetState = active,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            val direction = if (targetState.screen.ordinal >= initialState.screen.ordinal) 1 else -1
            (fadeIn(tween(190, delayMillis = 25)) +
                slideInHorizontally(tween(225, easing = FastOutSlowInEasing)) { direction * it / 17 })
                .togetherWith(
                    fadeOut(tween(120)) +
                        slideOutHorizontally(tween(170, easing = FastOutSlowInEasing)) { -direction * it / 29 },
                )
        },
        label = "page",
    ) { page -> content(page) }
}

@Composable
private fun Dock(
    current: Screen,
    haze: HazeState,
    blur: Boolean,
    modifier: Modifier,
    onAddresses: () -> Unit,
    onAdd: () -> Unit,
    onSettings: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(30.dp)
    val backdrop = if (blur) {
        Modifier.hazeEffect(
            state = haze,
            style = HazeDefaults.style(
                backgroundColor = scheme.surface,
                tint = HazeTint(scheme.surfaceContainerHigh.copy(alpha = 0.66f)),
                blurRadius = 18.dp,
                noiseFactor = 0f,
            ),
        )
    } else {
        Modifier.background(scheme.surfaceContainer)
    }
    Row(
        modifier.widthIn(max = 500.dp).fillMaxWidth()
            .clip(shape).then(backdrop).border(0.75.dp, scheme.outlineVariant, shape)
            .selectableGroup().padding(horizontal = 5.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DockItem(stringResource(R.string.addresses), Icons.Outlined.LocationOn,
            current == Screen.Addresses || current == Screen.Details, Modifier.weight(1f), onAddresses)
        DockItem(stringResource(R.string.add), Icons.Outlined.Add, current == Screen.Add,
            Modifier.weight(0.86f), onAdd)
        DockItem(stringResource(R.string.settings), Icons.Outlined.Settings, current == Screen.Settings,
            Modifier.weight(1.16f), onSettings)
    }
}

@Composable
private fun DockItem(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tint = if (selected) scheme.onSurface else scheme.onSurfaceVariant
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier.heightIn(min = 56.dp).clip(shape)
            .background(if (selected) scheme.surfaceContainerHighest.copy(alpha = 0.72f)
                else androidx.compose.ui.graphics.Color.Transparent)
            .selectable(selected = selected, onClick = onClick, role = Role.Tab)
            .padding(horizontal = 2.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(23.dp), tint = tint)
        Text(label, color = tint, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun Page(
    bottom: Dp,
    header: @Composable () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
            header()
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = 24.dp, top = 12.dp, end = 24.dp, bottom = bottom),
                content = content,
            )
        }
    }
}

@Composable
internal fun Heading(title: String, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, top = 7.dp, end = 15.dp, bottom = 12.dp)
            .heightIn(min = 55.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f))
        action?.invoke()
    }
}
