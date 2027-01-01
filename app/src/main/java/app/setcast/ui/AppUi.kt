package app.setcast.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.setcast.SetCastApp
import app.setcast.data.VideoKind

/** Chosen from the window size, not the device, so split-screen and foldables work. */
enum class Layout { PHONE, PHONE_LANDSCAPE, TABLET }

/** Things that need an Activity: permissions and capture consent. */
class Actions(
    val goLive: () -> Unit,
    val record: () -> Unit,
    val askPermissions: () -> Unit,
    val captureApp: () -> Unit,
    val selectVideo: (VideoKind) -> Unit,
    val openServer: (String?) -> Unit,
)

private enum class Tab(val label: String, val icon: ImageVector) {
    LIVE("Live", Icons.Rounded.Sensors),
    SERVERS("Servers", Icons.Rounded.Dns),
    SETS("Sets", Icons.Rounded.LibraryMusic),
    SETTINGS("Settings", Icons.Rounded.Tune),
    HELP("Help", Icons.AutoMirrored.Rounded.HelpOutline),
}

@Composable
fun AppUi(app: SetCastApp, actions: Actions, micGranted: Boolean) {
    val settings by app.settings.flow.collectAsStateWithLifecycle()
    if (!settings.onboarded) {
        Surface(Modifier.fillMaxSize()) { Onboarding(app, actions, micGranted) }
        return
    }
    val window = currentWindowAdaptiveInfo().windowSizeClass
    val layout = when {
        !window.isHeightAtLeastBreakpoint(480) && window.isWidthAtLeastBreakpoint(600) -> Layout.PHONE_LANDSCAPE
        window.isWidthAtLeastBreakpoint(840) -> Layout.TABLET
        else -> Layout.PHONE
    }
    var tab by rememberSaveable { mutableStateOf(Tab.LIVE) }
    var server by rememberSaveable { mutableStateOf<String?>(null) }
    val inner = remember(actions) {
        Actions(actions.goLive, actions.record, actions.askPermissions, actions.captureApp, actions.selectVideo) { server = it; tab = Tab.SERVERS }
    }
    val select = { t: Tab -> if (t != tab) server = null; tab = t }
    Surface(Modifier.fillMaxSize()) {
        val screen: @Composable (Modifier) -> Unit = { modifier ->
            Box(modifier) {
                when (tab) {
                    Tab.LIVE -> LiveScreen(app, layout, inner)
                    Tab.SERVERS -> ServersScreen(app, layout, server) { server = it }
                    Tab.SETS -> SetsScreen(app, layout)
                    Tab.SETTINGS -> SettingsScreen(app)
                    Tab.HELP -> HelpScreen(layout)
                }
            }
        }
        val rail = LocalDeck.current.rail
        if (layout == Layout.PHONE) Column {
            screen(Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)))
            Row(Modifier.fillMaxWidth().background(rail).navigationBarsPadding().height(68.dp).selectableGroup()) {
                Tab.entries.forEach { NavItem(it, it == tab, false, Modifier.weight(1f).fillMaxHeight()) { select(it) } }
            }
        } else Row {
            Column(
                Modifier.fillMaxHeight().background(rail)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start))
                    .width(88.dp).selectableGroup(),
            ) {
                Tab.entries.forEach { NavItem(it, it == tab, true, Modifier.fillMaxWidth().weight(1f, fill = false).height(84.dp)) { select(it) } }
            }
            screen(Modifier.weight(1f).fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)))
        }
    }
}

@Composable
private fun NavItem(tab: Tab, selected: Boolean, rail: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier.selectable(selected, role = Role.Tab, onClick = onClick).drawBehind {
            if (selected) {
                val line = 4.dp.toPx()
                drawRect(accent, size = if (rail) Size(line, size.height) else Size(size.width, line))
            }
        },
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        Icon(tab.icon, null, tint = color)
        Spacer(Modifier.height(4.dp))
        Text(tab.label, style = if (selected) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall, color = color)
    }
}
