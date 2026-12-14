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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val screenStates = rememberSaveableStateHolder()
    val active = if (route.screen == Screen.Details && state.places.none { it.id == route.placeId }) addresses else route
    fun closeForm(form: PageRoute) {
        screenStates.removeState(form.key)
        route = form.placeId?.let { PageRoute(Screen.Details, it) } ?: addresses
    }

    val open = { place: Place ->
        selectedId = place.id
        route = PageRoute(Screen.Details, place.id)
    }
    LaunchedEffect(notificationPlace) {
        if (notificationPlace != null) {
            state.places.firstOrNull { it.id == notificationPlace }?.let(open)
            onNotificationOpened()
        }
    }
    val scheme = MaterialTheme.colorScheme
    val keyboardInset = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val navigationInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val keyboardOpen = keyboardInset > navigationInset
    val largeText = LocalDensity.current.fontScale > 1.3f
    val dockHeight = if (largeText) 96.dp else 76.dp

    BoxWithConstraints(Modifier.fillMaxSize().background(scheme.surface)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        val sideNavigation = maxWidth >= 920.dp && maxHeight >= 340.dp
        val contentWidth = maxWidth - if (sideNavigation) 100.dp else 0.dp
        val split = contentWidth >= if (largeText) 850.dp else 720.dp
        val dashboard = active.screen == Screen.Addresses || active.screen == Screen.Details
        val bottom = when {
            keyboardOpen -> keyboardInset + 16.dp
            sideNavigation -> navigationInset + 24.dp
            else -> navigationInset + dockHeight + 24.dp
        }
        val add = { if (active.screen != Screen.Add) route = PageRoute(Screen.Add) }
        val showAddresses = { route = addresses }
        val settings = { route = PageRoute(Screen.Settings) }
        BackHandler(active.screen != Screen.Addresses && !(split && dashboard)) {
            if (active.screen == Screen.Add) closeForm(active) else route = addresses
        }

        Row(Modifier.fillMaxSize().statusBarsPadding()) {
            if (sideNavigation) {
                SideNavigation(active.screen, showAddresses, add, settings)
                VerticalDivider()
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                val transition = if (split && dashboard) addresses else active
                PageTransition(transition, split) { page ->
                    val place = if (split && page.screen == Screen.Addresses) {
                        state.places.firstOrNull { it.id == selectedId } ?: state.places.firstOrNull()
                    } else state.places.firstOrNull { it.id == page.placeId }
                    val detail: @Composable (Place, Boolean) -> Unit = { selected, inPane ->
                        screenStates.SaveableStateProvider(PageRoute(Screen.Details, selected.id).key) {
                            DetailsScreen(
                                place = selected,
                                snapshot = state.schedule(selected),
                                pending = selected.scheduleKey in state.pending,
                                language = state.language,
                                now = now,
                                bottom = bottom,
                                onBack = if (inPane) null else showAddresses,
                                onRefresh = { model.refreshManually(selected) },
                                onEdit = { route = PageRoute(Screen.Add, selected.id) },
                                onDelete = {
                                    screenStates.removeState(PageRoute(Screen.Details, selected.id).key)
                                    model.delete(selected)
                                    route = addresses
                                },
                            )
                        }
                    }
                    when (page.screen) {
                        Screen.Addresses -> Row(Modifier.fillMaxSize()) {
                            val paired = split && place != null
                            val addressPane = if (paired) Modifier.width((contentWidth * 0.36f).coerceIn(260.dp, 360.dp))
                                else Modifier.weight(1f)
                            Box(addressPane.fillMaxHeight()) {
                                screenStates.SaveableStateProvider(addresses.key) {
                                    AddressesScreen(state, now, bottom, { model.refreshManually() }, add, open,
                                        selectedId = place?.id.takeIf { paired })
                                }
                            }
                            if (paired) {
                                VerticalDivider()
                                Box(Modifier.weight(1f).fillMaxHeight()) { detail(place, true) }
                            }
                        }
                        Screen.Details -> if (place != null) detail(place, false)
                        Screen.Add -> screenStates.SaveableStateProvider(page.key) {
                            AddressForm(model, place, state.language, bottom, { closeForm(page) }, onSaved = {
                                screenStates.removeState(page.key)
                                open(it)
                            })
                        }
                        Screen.Settings -> screenStates.SaveableStateProvider(page.key) {
                            SettingsScreen(state, bottom, model, reminderAccess, onRequestNotifications,
                                twoColumns = contentWidth >= if (largeText) 940.dp else 770.dp)
                        }
                    }
                }
            }
        }
        if (!sideNavigation && !keyboardOpen) {
            Dock(
                current = active.screen,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 8.dp)
                    .padding(horizontal = 14.dp),
                onAddresses = showAddresses,
                onAdd = add,
                onSettings = settings,
            )
        }
        RefreshNotice(state.refreshNotice, Modifier.align(Alignment.BottomCenter)
            .padding(horizontal = 20.dp).padding(bottom = bottom))
    }
}

@Composable
private fun RefreshNotice(notice: Int?, modifier: Modifier) {
    AnimatedContent(notice, modifier, contentAlignment = Alignment.Center,
        transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(100)) },
        label = "refresh") { message ->
        if (message == null) return@AnimatedContent
        val colors = MaterialTheme.colorScheme
        Surface(shape = RoundedCornerShape(24.dp), color = colors.inverseSurface,
            contentColor = colors.inverseOnSurface, shadowElevation = 3.dp) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                when (message) {
                    R.string.refreshing -> CircularProgressIndicator(Modifier.size(17.dp),
                        color = colors.inverseOnSurface, strokeWidth = 2.dp)
                    R.string.refresh_done -> Icon(Icons.Outlined.Check, null, Modifier.size(18.dp))
                }
                Text(stringResource(message), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun SideNavigation(current: Screen, onAddresses: () -> Unit, onAdd: () -> Unit, onSettings: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val colors = NavigationRailItemDefaults.colors(selectedIconColor = scheme.onSurface,
        selectedTextColor = scheme.onSurface, indicatorColor = scheme.surfaceContainerHighest)
    NavigationRail(Modifier.width(99.dp).fillMaxHeight(),
        containerColor = scheme.surfaceContainerLow,
        header = { Spacer(Modifier.height(8.dp)) },
        windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)) {
        NavigationRailItem(current == Screen.Addresses || current == Screen.Details, onAddresses,
            icon = { Icon(Icons.Outlined.LocationOn, null) }, label = { Text(stringResource(R.string.addresses)) }, colors = colors)
        NavigationRailItem(current == Screen.Add, onAdd,
            icon = { Icon(Icons.Outlined.Add, null) }, label = { Text(stringResource(R.string.add)) }, colors = colors)
        NavigationRailItem(current == Screen.Settings, onSettings,
            icon = { Icon(Icons.Outlined.Settings, null) }, label = { Text(stringResource(R.string.settings)) }, colors = colors)
    }
}

@Composable
private fun PageTransition(active: PageRoute, split: Boolean, content: @Composable (PageRoute) -> Unit) = key(split) {
    val resolver = LocalContext.current.contentResolver
    val motion = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    if (motion == 0f) {
        Box(Modifier.fillMaxSize()) { content(active) }
    } else {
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
}

@Composable
private fun Dock(
    current: Screen,
    modifier: Modifier,
    onAddresses: () -> Unit,
    onAdd: () -> Unit,
    onSettings: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(30.dp)
    Row(
        modifier.widthIn(max = 500.dp).fillMaxWidth()
            .clip(shape).background(scheme.surfaceContainer).border(0.75.dp, scheme.outlineVariant, shape)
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
    maxWidth: Dp = 560.dp,
    content: LazyListScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = maxWidth).fillMaxSize()) {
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
internal fun Heading(title: String, compact: Boolean = false, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, top = 7.dp, end = 15.dp, bottom = 12.dp)
            .heightIn(min = 55.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f))
        action?.invoke()
    }
}
