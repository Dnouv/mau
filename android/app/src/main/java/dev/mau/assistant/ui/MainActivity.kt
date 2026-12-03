@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.mau.assistant.ui

import dev.mau.assistant.core.Brand

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import dev.mau.assistant.BuildConfig
import dev.mau.assistant.MauApp
import dev.mau.assistant.ui.components.MauIcons
import dev.mau.assistant.ui.components.NavIcons
import dev.mau.assistant.ui.components.granted
import dev.mau.assistant.ui.components.listenerOn
import dev.mau.assistant.ui.screens.ActivityScreen
import dev.mau.assistant.ui.screens.AutomationsScreen
import dev.mau.assistant.ui.screens.HomeScreen
import dev.mau.assistant.ui.screens.InboxScreen
import dev.mau.assistant.ui.screens.MemoryScreen
import dev.mau.assistant.ui.screens.OnboardingScreen
import dev.mau.assistant.ui.screens.PromptSheet
import dev.mau.assistant.ui.screens.SettingsScreen
import dev.mau.assistant.ui.theme.MauTheme

class MainActivity : ComponentActivity() {
    private val resumeTick = mutableIntStateOf(0)
    private val listenRequest = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        setContent { MauTheme { App(resumeTick.intValue, listenRequest.intValue) } }
    }

    override fun onResume() { super.onResume(); visible = true; resumeTick.intValue++ }
    override fun onPause() { visible = false; super.onPause() }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleIntent(intent) }

    private fun handleIntent(i: Intent?) {
        if (BuildConfig.DEMO) dev.mau.assistant.demo.DemoSeeder.handleIntent(this, i)
        // LISTEN is our own Quick Settings tile; it carries a per-process token so other apps can't open the mic and start a task.
        val ours = i?.action == ACTION_LISTEN && i.getStringExtra(EXTRA_TOKEN) == LISTEN_TOKEN
        if (ours || i?.action in setOf(Intent.ACTION_ASSIST, Intent.ACTION_VOICE_COMMAND)) listenRequest.intValue++
    }

    companion object {
        const val ACTION_LISTEN = "dev.mau.assistant.LISTEN"
        const val EXTRA_TOKEN = "token"
        val LISTEN_TOKEN: String = java.util.UUID.randomUUID().toString()
        /** True while the app is on screen - its own bottom sheet then shows prompts, so no card/notification is needed. */
        @Volatile var visible = false
    }
}

private enum class Tab(private val fixed: String, val icon: ImageVector) {
    Home("", NavIcons.Home),
    Inbox("Inbox", NavIcons.Inbox),
    Automations("Automations", MauIcons.Bolt),
    Activity("Activity", MauIcons.History);

    val label: String get() = fixed.ifEmpty { Brand.name }
    val title: String get() = label
}

private enum class Overlay(val title: String) { Settings("Settings"), Memory("Memory") }

/** Accessibility is "on" if enabled in system settings, even while OnePlus has the service temporarily unbound. */
private fun a11yEnabled(ctx: Context): Boolean =
    Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().contains(ctx.packageName)

private fun setupMissing(ctx: Context): Int {
    if (BuildConfig.DEMO) return 0
    val prefs = MauApp.get(ctx).prefs
    return listOf(
        prefs.openAiKey.isBlank(),
        !a11yEnabled(ctx),
        !listenerOn(ctx),
        !granted(ctx, Manifest.permission.POST_NOTIFICATIONS),
    ).count { it }
}

@Composable
private fun App(resumeTick: Int, listenRequest: Int) {
    val ctx = LocalContext.current
    val prefs = MauApp.get(ctx).prefs
    var onboarding by remember { mutableStateOf(!prefs.onboarded) }
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var overlay by rememberSaveable { mutableStateOf<Overlay?>(null) }
    LaunchedEffect(listenRequest) { if (listenRequest > 0) { tab = Tab.Home; overlay = null } }

    if (onboarding) {
        BackHandler(enabled = prefs.onboarded) { onboarding = false }
        OnboardingScreen(resumeTick) { onboarding = false; tab = Tab.Home; overlay = null }
        PromptSheet()
        return
    }
    val missing = remember(resumeTick) { setupMissing(ctx) }
    val important = remember(resumeTick, tab) {
        MauApp.get(ctx).db.inbox(System.currentTimeMillis() - 24 * 3600_000L, 200)
            .count { it.importance in setOf("urgent", "high") && it.status in setOf("new", "notified") }
    }

    BackHandler(enabled = overlay != null || tab != Tab.Home) {
        when {
            overlay == Overlay.Memory -> overlay = Overlay.Settings
            overlay != null -> overlay = null
            else -> tab = Tab.Home
        }
    }

    Scaffold(
        topBar = {
            val o = overlay
            if (o != null) {
                TopAppBar(title = { Text(o.title) }, navigationIcon = {
                    IconButton(onClick = { overlay = if (o == Overlay.Memory) Overlay.Settings else null }) { Icon(NavIcons.Back, "Back") }
                })
            } else {
                CenterAlignedTopAppBar(
                    title = { Text(tab.title, style = MaterialTheme.typography.titleLarge) },
                    actions = {
                        IconButton(onClick = { overlay = Overlay.Settings }) {
                            BadgedBox(badge = { if (missing > 0) Badge() }) { Icon(NavIcons.Settings, "Settings") }
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (overlay == null) NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t }, label = { Text(t.label, maxLines = 1) },
                        icon = {
                            if (t == Tab.Inbox && important > 0) BadgedBox(badge = { Badge { Text("$important") } }) { Icon(t.icon, t.label) }
                            else Icon(t.icon, t.label)
                        },
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize().imePadding()) {
            AnimatedContent(targetState = overlay?.name ?: tab.name, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { key ->
                when (key) {
                    Overlay.Settings.name -> SettingsScreen(onOpenMemory = { overlay = Overlay.Memory }, onOpenSetup = { onboarding = true })
                    Overlay.Memory.name -> MemoryScreen()
                    Tab.Inbox.name -> InboxScreen(resumeTick)
                    Tab.Automations.name -> AutomationsScreen()
                    Tab.Activity.name -> ActivityScreen(resumeTick)
                    else -> HomeScreen(listenRequest, missing, onOpenSetup = { onboarding = true })
                }
            }
        }
    }
    PromptSheet()
}
