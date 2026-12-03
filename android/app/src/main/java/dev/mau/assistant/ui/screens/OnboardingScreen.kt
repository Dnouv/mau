package dev.mau.assistant.ui.screens

import dev.mau.assistant.core.Brand

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mau.assistant.MauApp
import dev.mau.assistant.device.AgentA11yService
import dev.mau.assistant.ui.components.CALL_PERMS
import dev.mau.assistant.ui.components.MauIcons
import dev.mau.assistant.ui.components.granted
import dev.mau.assistant.ui.components.listenerOn

private const val LAST_STEP = 4

private data class PermItem(
    val title: String,
    val why: String,
    val icon: ImageVector,
    val tag: String?, // "Essential" / "Recommended" / null
    val ok: Boolean,
    val hint: String? = null,
    val onAllow: () -> Unit,
)

@Composable
fun OnboardingScreen(resumeTick: Int, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { MauApp.get(ctx).prefs }

    var step by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf(prefs.ownerName) }
    var botName by remember { mutableStateOf(prefs.assistantName) }
    var keyInput by remember { mutableStateOf("") }
    val existingKey = remember { prefs.openAiKey }
    var keySaved by remember { mutableStateOf(existingKey) }
    // Bumped by permission launchers so state re-checks right after a dialog closes.
    var bump by remember { mutableIntStateOf(0) }

    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { bump++ }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { bump++ }
    val callPerms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { bump++ }

    val perms = remember(resumeTick, bump) {
        val pm = ctx.getSystemService(PowerManager::class.java)
        listOf(
            PermItem(
                "Phone control", "Lets ${Brand.name} tap, type and scroll in other apps for you (Accessibility).",
                MauIcons.Touch, "Essential", AgentA11yService.instance != null,
                hint = "Sideloaded app? If Android says the setting is restricted: App info → ⋮ → Allow restricted settings, then try again.",
            ) { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            PermItem(
                "Notifications", "Shows approvals, results and the always-visible STOP control.",
                Icons.Filled.Notifications, "Essential", granted(ctx, Manifest.permission.POST_NOTIFICATIONS),
            ) { notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS) },
            PermItem(
                "Notification access", "Lets ${Brand.name} read the apps you choose to build a smart inbox and draft replies.",
                MauIcons.Inbox, null, listenerOn(ctx),
            ) { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
            PermItem(
                "Microphone", "Talk to ${Brand.name} instead of typing.",
                MauIcons.Mic, null, granted(ctx, Manifest.permission.RECORD_AUDIO),
            ) { micPerm.launch(Manifest.permission.RECORD_AUDIO) },
            PermItem(
                "Phone & contacts", "Lets ${Brand.name} find a contact and start a call you asked for. You do the talking.",
                Icons.Filled.Phone, null, CALL_PERMS.all { granted(ctx, it) },
            ) { callPerms.launch(CALL_PERMS) },
            PermItem(
                "Run in background", "Keeps ${Brand.name} alive so schedules and message watching keep working.",
                MauIcons.Bolt, "Recommended", pm.isIgnoringBatteryOptimizations(ctx.packageName),
                hint = "OnePlus/Xiaomi/Samsung: also allow background activity / auto-launch for ${Brand.name} in App info → Battery.",
            ) { ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))) },
        )
    }
    val essentialsMissing = perms.any { it.tag == "Essential" && !it.ok }

    fun saveStep(from: Int) {
        when (from) {
            1 -> { prefs.ownerName = name.trim(); prefs.assistantName = botName }
            2 -> if (keyInput.isNotBlank()) {
                prefs.openAiKey = keyInput.trim()
                keySaved = prefs.openAiKey
                keyInput = ""
            }
        }
    }

    fun next() {
        saveStep(step)
        if (step < LAST_STEP) step++
    }

    fun finish() {
        prefs.onboarded = true
        onDone()
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            Dots(step)

            AnimatedContent(
                targetState = step,
                modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(),
                transitionSpec = {
                    val fwd = targetState > initialState
                    (slideInHorizontally { if (fwd) it / 4 else -it / 4 } + fadeIn()) togetherWith
                        (slideOutHorizontally { if (fwd) -it / 4 else it / 4 } + fadeOut())
                },
                label = "onboarding-step",
            ) { s ->
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
                ) {
                    when (s) {
                        0 -> WelcomeStep()
                        1 -> AboutStep(name, { name = it }, botName, { botName = it })
                        2 -> KeyStep(keyInput, { keyInput = it }, keySaved)
                        3 -> PermissionsStep(perms, essentialsMissing)
                        else -> DoneStep(name.trim(), perms.count { it.ok }, perms.size, keySaved.isNotBlank())
                    }
                }
            }

            BottomBar(
                step = step,
                canSkip = step == 1 || (step == 2 && keyInput.isBlank()),
                nextLabel = when {
                    step == 0 -> "Get started"
                    step == 2 && keyInput.isBlank() && keySaved.isBlank() -> "Next"
                    else -> "Next"
                },
                onBack = { if (step > 0) step-- },
                onSkip = { if (step < LAST_STEP) step++ },
                onNext = { next() },
                onFinish = { finish() },
            )
        }
    }
}

@Composable
private fun Dots(step: Int) {
    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0..LAST_STEP) {
            val w by animateDpAsState(if (i == step) 28.dp else 8.dp, label = "dot")
            Box(
                Modifier.padding(horizontal = 3.dp).height(8.dp).width(w).clip(CircleShape)
                    .background(if (i <= step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
            )
        }
    }
}

@Composable
private fun BottomBar(
    step: Int,
    canSkip: Boolean,
    nextLabel: String,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onNext: () -> Unit,
    onFinish: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (step) {
            0 -> Button(onClick = onNext, Modifier.fillMaxWidth().height(52.dp)) { Text(nextLabel, fontSize = 16.sp) }
            LAST_STEP -> {
                TextButton(onClick = onBack) { Text("Back") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onFinish, Modifier.weight(1f).height(52.dp)) { Text("Start using ${Brand.name}", fontSize = 16.sp) }
            }
            else -> {
                TextButton(onClick = onBack) { Text("Back") }
                Spacer(Modifier.weight(1f))
                if (canSkip) TextButton(onClick = onSkip) { Text("Skip for now") }
                Spacer(Modifier.width(4.dp))
                Button(onClick = onNext, Modifier.height(48.dp)) { Text(nextLabel) }
            }
        }
    }
}

// ------------------------------------------------------------------ steps

@Composable
private fun StepHeader(title: String, subtitle: String) {
    Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(8.dp))
    Text(subtitle, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun IconBadge(icon: ImageVector, size: Int = 44) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size((size / 2).dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

@Composable
private fun WelcomeStep() {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(24.dp))
        Box(
            Modifier.size(96.dp).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(MauIcons.Sparkle, null, Modifier.size(52.dp), tint = MaterialTheme.colorScheme.onPrimary)
        }
        Spacer(Modifier.height(24.dp))
        Text("Meet ${Brand.name}", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Your AI assistant that actually operates your phone.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(32.dp))
    }
    ValueProp(MauIcons.Touch, "Uses your apps for you", "Order a cab, compare prices, set alarms, make calls.")
    Spacer(Modifier.height(16.dp))
    ValueProp(MauIcons.Inbox, "Watches your messages & replies", "Reads the apps you pick and drafts replies you approve.")
    Spacer(Modifier.height(16.dp))
    ValueProp(MauIcons.Clock, "Runs things on a schedule", "Set it once and ${Brand.name} handles it daily or weekly.")
    Spacer(Modifier.height(28.dp))
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
            Icon(MauIcons.Shield, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.width(12.dp))
            Text(
                "You stay in control: anything irreversible needs your OK, and a STOP button is always on screen.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun ValueProp(icon: ImageVector, title: String, body: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon)
        Spacer(Modifier.width(16.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AboutStep(name: String, onName: (String) -> Unit, botName: String, onBotName: (String) -> Unit) {
    Spacer(Modifier.height(24.dp))
    IconBadge(Icons.Filled.Person, 56)
    Spacer(Modifier.height(20.dp))
    StepHeader("What should ${Brand.name} call you?", "Used for greetings and when ${Brand.name} writes on your behalf. You can skip this.")
    OutlinedTextField(
        value = name, onValueChange = onName, modifier = Modifier.fillMaxWidth(),
        label = { Text("Your name") }, singleLine = true,
    )
    Spacer(Modifier.height(16.dp))
    OutlinedTextField(
        value = botName, onValueChange = { onBotName(it.take(24)) }, modifier = Modifier.fillMaxWidth(),
        label = { Text("Name your assistant") }, placeholder = { Text("Mau") }, singleLine = true,
        supportingText = { Text("It answers to this name in the app, its alerts and signed replies.") },
    )
}

@Composable
private fun KeyStep(input: String, onInput: (String) -> Unit, saved: String) {
    Spacer(Modifier.height(24.dp))
    IconBadge(MauIcons.Key, 56)
    Spacer(Modifier.height(20.dp))
    StepHeader(
        "Add your OpenAI key",
        "${Brand.name} uses your own OpenAI API key, so you pay OpenAI directly and nothing goes through our servers. It is stored encrypted on this phone.",
    )
    if (saved.isNotBlank()) {
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Check, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                Spacer(Modifier.width(10.dp))
                Text(
                    "Key saved (…${saved.takeLast(4)})",
                    color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Medium,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
    OutlinedTextField(
        value = input, onValueChange = onInput, modifier = Modifier.fillMaxWidth(),
        label = { Text(if (saved.isNotBlank()) "Replace key (optional)" else "OpenAI API key") },
        placeholder = { Text("sk-…") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        leadingIcon = { Icon(Icons.Filled.Lock, null) },
    )
    Spacer(Modifier.height(8.dp))
    Text(
        "Get one at platform.openai.com → API keys. Without a key ${Brand.name} can't run tasks, but you can add it later in Settings.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun PermissionsStep(perms: List<PermItem>, essentialsMissing: Boolean) {
    Spacer(Modifier.height(16.dp))
    StepHeader("Give ${Brand.name} access", "Each permission unlocks one ability. Grant what you're comfortable with; you can change any of them later.")
    if (essentialsMissing) {
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Filled.Info, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onErrorContainer)
                Spacer(Modifier.width(10.dp))
                Text(
                    "Phone control and Notifications are essential. ${Brand.name} won't be able to do much until they're on.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        perms.forEach { PermCard(it) }
    }
}

@Composable
private fun PermCard(p: PermItem) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(p.icon, 40)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    if (p.tag != null) Text(
                        p.tag.uppercase(), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, maxLines = 1, softWrap = false,
                        color = if (p.tag == "Essential") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                    )
                    Text(p.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(p.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(8.dp))
                if (p.ok) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Spacer(Modifier.width(4.dp))
                            Text("Granted", fontSize = 12.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                } else {
                    FilledTonalButton(onClick = p.onAllow) { Text("Allow") }
                }
            }
            if (p.hint != null && !p.ok) {
                Spacer(Modifier.height(10.dp))
                Text(p.hint, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DoneStep(name: String, grantedCount: Int, total: Int, hasKey: Boolean) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(24.dp))
        Box(
            Modifier.size(88.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Check, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onPrimary)
        }
        Spacer(Modifier.height(20.dp))
        Text(if (name.isNotEmpty()) "You're set, $name" else "You're set", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "$grantedCount of $total permissions granted" + if (hasKey) "" else " · no API key yet (add it in Settings)",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(32.dp))
    }
    Text("A few tips", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(12.dp))
    ValueProp(MauIcons.Mic, "Try voice", "Tap the mic on the home screen and just say what you need.")
    Spacer(Modifier.height(14.dp))
    ValueProp(MauIcons.Bolt, "Add the Quick Settings tile", "Swipe down, tap the pencil, and add \"Ask ${Brand.name}\" for one-swipe access.")
    Spacer(Modifier.height(14.dp))
    ValueProp(MauIcons.Sparkle, "Make ${Brand.name} your assistant", "Settings → Apps → Default apps → Digital assistant app, then pick ${Brand.name}.")
}
