package com.jeffarese.rexmobile.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.automirrored.outlined.KeyboardReturn
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.KeyboardCapslock
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.KeyboardHide
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What a key does besides send itself: hold a modifier for the next key, paste, or expand arrows. */
private enum class Special { SHIFT, CTRL, ALT, PASTE, ARROWS, QUESTIONS, MODE }

private data class BarKey(
    val label: String,
    val code: Int? = null,
    val text: String? = null,
    val repeat: Boolean = false,
    val shift: Boolean = false,
    val description: String? = null,
    val special: Special? = null,
    /** What Settings saves it as: the label, which hidden keys were always saved under. */
    val id: String = label,
)

/** Key ID for the single Arrows toggle button that expands ← ↑ ↓ → above the bar. */
const val KEY_ARROWS = "arrows"

private val SHIFT_TAB = BarKey("⇧⇥", KeyEvent.KEYCODE_TAB, shift = true, description = "Shift Tab")
private val ARROW_UP = BarKey("↑", KeyEvent.KEYCODE_DPAD_UP, repeat = true, description = "Up")
private val ARROW_DOWN = BarKey("↓", KeyEvent.KEYCODE_DPAD_DOWN, repeat = true, description = "Down")
private val ARROW_LEFT = BarKey("←", KeyEvent.KEYCODE_DPAD_LEFT, repeat = true, description = "Left")
private val ARROW_RIGHT = BarKey("→", KeyEvent.KEYCODE_DPAD_RIGHT, repeat = true, description = "Right")

/**
 * The stored order doubles as the shell layout. Keep these IDs stable across upgrades.
 */
private val ALL_KEYS = listOf(
    BarKey("esc", KeyEvent.KEYCODE_ESCAPE, description = "Escape"),
    BarKey("^C", text = "\u0003", description = "Control C"),
    BarKey(KEY_ARROWS, description = "Arrows", special = Special.ARROWS),
    BarKey("⏎", KeyEvent.KEYCODE_ENTER, description = "Enter"),
    BarKey("tab", KeyEvent.KEYCODE_TAB),
    SHIFT_TAB,
    BarKey("⌫", KeyEvent.KEYCODE_DEL, repeat = true, description = "Backspace"),
    BarKey("⇧", description = "Shift", special = Special.SHIFT),
    BarKey("ctrl", special = Special.CTRL),
    BarKey("alt", special = Special.ALT),
    BarKey("/", text = "/"),
    BarKey("|", text = "|"),
    BarKey("~", text = "~"),
    BarKey("-", text = "-"),
    BarKey("^D", text = "\u0004", description = "Control D"),
    BarKey("^R", text = "\u0012", description = "Control R"),
    BarKey("^Z", text = "\u001a", description = "Control Z"),
    BarKey("^L", text = "\u000c", description = "Control L"),
    BarKey("pgup", KeyEvent.KEYCODE_PAGE_UP, repeat = true),
    BarKey("pgdn", KeyEvent.KEYCODE_PAGE_DOWN, repeat = true),
    BarKey("home", KeyEvent.KEYCODE_MOVE_HOME),
    BarKey("end", KeyEvent.KEYCODE_MOVE_END),
    BarKey("paste", description = "Paste", special = Special.PASTE),
    ARROW_UP,
    ARROW_DOWN,
    ARROW_LEFT,
    ARROW_RIGHT,
)

private val KEYS_BY_ID = ALL_KEYS.associateBy { it.id } + mapOf(
    QUESTIONS to BarKey("Questions", special = Special.QUESTIONS, description = "Open Codex questions, Alt Up"),
    MODE to BarKey("Mode", special = Special.MODE, description = "Cycle Claude permission mode, Shift Tab"),
)

/** Every key the bar can show, in its own order, for Settings to arrange. */
val KEY_BAR_IDS: List<String> = ALL_KEYS.map { it.id }

/** Keys hidden by default because the single Arrows button stands in for them. */
val DEFAULT_HIDDEN_KEYS: Set<String> = setOf("↑", "↓", "←", "→")

/** Default keys shown on the bar, in order. */
val DEFAULT_KEY_BAR_IDS: List<String> = KEY_BAR_IDS.filterNot { it in DEFAULT_HIDDEN_KEYS }

/** What Settings shows for a key: its label, and what it is when that isn't plain. */
fun keyBarLabel(id: String): String = KEYS_BY_ID[id]?.let { k -> k.description?.takeIf { it != k.label }?.let { "${k.label}  ·  $it" } ?: k.label } ?: id

internal enum class Panel { ARROWS, MORE }

class KeypadState {
    internal var panel by mutableStateOf<Panel?>(null)
    fun close() { panel = null }
}

/** A stable row of keys above the composer. The grid floats so opening it never resizes the PTY. */
@Composable
internal fun KeyBar(
    controls: TerminalControls,
    directTyping: Boolean,
    onPaste: () -> Unit,
    onToggleTyping: () -> Unit,
    shiftTab: Boolean = true,
    keys: List<String> = DEFAULT_KEY_BAR_IDS,
    stripShown: Boolean = false,
    onToggleStrip: (() -> Unit)? = null,
    enabled: Boolean = true,
    profile: KeyProfile = KeyProfile.TERMINAL,
    menuOpen: Boolean = false,
    keypad: KeypadState = remember { KeypadState() },
    overlay: CommandsOverlay? = null,
    onExpand: () -> Unit = {},
    agentActions: (@Composable () -> Unit)? = null,
    showActions: Boolean = false,
) {
    val haptics = rememberViewHaptics()
    val mods = controls.modifiers
    BackHandler(keypad.panel != null) { keypad.close() }
    LaunchedEffect(keys, profile) { keypad.close() }
    fun toggle(panel: Panel) {
        haptics.keyTap()
        keypad.panel = panel.takeUnless { keypad.panel == it }
        if (keypad.panel != null) onExpand()
    }
    fun press(k: BarKey, tick: Boolean = true) {
        if (tick && k.special != Special.ARROWS) haptics.keyTap()
        when (k.special) {
            Special.SHIFT -> mods.shift = !mods.shift
            Special.CTRL -> mods.ctrl = !mods.ctrl
            Special.ALT -> mods.alt = !mods.alt
            Special.PASTE -> { keypad.close(); onPaste() }
            Special.QUESTIONS -> { keypad.close(); controls.openCodexQuestions() }
            Special.MODE -> { keypad.close(); controls.cycleMode() }
            Special.ARROWS -> toggle(Panel.ARROWS)
            null -> {
                if (k.code == KeyEvent.KEYCODE_ESCAPE || k.code == KeyEvent.KEYCODE_ENTER) keypad.close()
                if (k.code != null) controls.key(k.code, shift = k.shift) else controls.type(k.text.orEmpty())
            }
        }
    }
    @Composable
    fun arrowsCap(modifier: Modifier) {
        val expanded = keypad.panel == Panel.ARROWS
        ArrowJoystickCap(
            modifier, controls, enabled, expanded,
            onToggle = { press(KEYS_BY_ID.getValue(KEY_ARROWS)) },
            onStep = { press(KEYS_BY_ID.getValue(it), tick = false) },
            onTick = haptics::keyTap,
        ) {
            Icon(Icons.Outlined.OpenWith, null,
                tint = if (expanded) Rex.palette.readable(Rex.accent) else Rex.text,
                modifier = Modifier.size(19.dp))
        }
    }

    @Composable
    fun standardCap(id: String, modifier: Modifier, wide: Boolean) {
        val k = KEYS_BY_ID.getValue(id)
        val active = when (k.special) {
            Special.SHIFT -> mods.shift
            Special.CTRL -> mods.ctrl
            Special.ALT -> mods.alt
            else -> false
        }
        val action = k.special == Special.QUESTIONS || k.special == Special.MODE
        KeyCap(
            active = active, sticky = k.special in STICKY,
            repeat = k.repeat, description = k.description,
            enabled = enabled && !(menuOpen && k.special == Special.MODE),
            onPress = { press(k) }, onRefused = haptics::reject, modifier = modifier, accent = action,
        ) {
            val tint = if (active || action) Rex.palette.readable(Rex.accent) else Rex.text
            val icon = when (id) {
                "paste" -> Icons.Outlined.ContentPaste
                "⏎" -> Icons.AutoMirrored.Outlined.KeyboardReturn
                "⌫" -> Icons.AutoMirrored.Outlined.Backspace
                "↑" -> Icons.Outlined.ArrowUpward
                "↓" -> Icons.Outlined.ArrowDownward
                "←" -> Icons.AutoMirrored.Outlined.ArrowBack
                "→" -> Icons.AutoMirrored.Outlined.ArrowForward
                "⇧" -> Icons.Outlined.KeyboardCapslock
                else -> null
            }
            if (icon != null) Icon(icon, null, tint = tint, modifier = Modifier.size(19.dp))
            else {
                val label = if (id == QUESTIONS && !wide) "Alt↑" else k.label
                // Keep a full chord visible when system fonts are enlarged.
                val size = minOf(13f, (if (label.length >= 4 && !action) 15f else 17f) / LocalDensity.current.fontScale)
                Text(
                    label, color = tint, fontFamily = if (action) null else Rex.mono,
                    fontWeight = if (action) FontWeight.SemiBold else FontWeight.Medium,
                    fontSize = size.sp, maxLines = 1, softWrap = false,
                )
            }
        }
    }

    @Composable
    fun cap(id: String, modifier: Modifier, wide: Boolean = false) = key(id) {
        if (id == KEY_ARROWS) arrowsCap(modifier) else standardCap(id, modifier, wide)
    }

    @Composable
    fun keyboard() {
        IconButton(onClick = { keypad.close(); onToggleTyping() }) {
            Icon(
                if (directTyping) Icons.Outlined.KeyboardHide else Icons.Outlined.Keyboard,
                if (directTyping) "Use the message box" else "Type straight into the terminal",
                tint = if (directTyping) Rex.accent else Rex.textDim,
            )
        }
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 344.dp
        val fontScale = LocalDensity.current.fontScale
        val room = maxWidth - if (compact) 56.dp else 104.dp
        // Reserve enough room for Questions before adding less frequent keys.
        val reserve = if (profile == KeyProfile.CODEX && room >= 288.dp) 40.dp else 0.dp
        val slots = ((room - reserve).value / 48).toInt().coerceIn(3, 10)
        val layout = remember(profile, keys, shiftTab, slots) { keyLayout(profile, keys, shiftTab, slots) }
        val hasMore = agentActions != null || layout.extra.isNotEmpty() || onToggleStrip != null || compact
        val panel: (@Composable () -> Unit)? = when {
            keypad.panel == Panel.ARROWS -> ({
                val arrows = listOf("←", "↑", "↓", "→")
                val held = listOf("⇧", "ctrl", "alt").filter { it in layout.extra }
                FloatingKeys { columns ->
                    val split = held.size + arrows.size > columns
                    if (split && held.isNotEmpty()) KeyRow(held) { id, m -> cap(id, m) }
                    KeyRow(if (split) arrows else held + arrows) { id, m -> cap(id, m) }
                }
            })
            keypad.panel == Panel.MORE && hasMore -> ({
                ExtraKeys(
                    profile, stripShown, agentActions = if (showActions) null else agentActions,
                    onToggleStrip = onToggleStrip?.let { toggle -> { keypad.close(); toggle() } },
                    ids = layout.extra, grouped = keys == DEFAULT_KEY_BAR_IDS,
                    keyboard = if (compact) ({ keyboard() }) else null,
                ) { id, m -> cap(id, m) }
            })
            else -> null
        }
        if (overlay != null) {
            SideEffect { overlay.keypad = panel }
            DisposableEffect(overlay) { onDispose { overlay.keypad = null } }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (overlay == null) panel?.invoke()
            if (showActions) agentActions?.invoke()
            Row(
                Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val spare = room - 48.dp * layout.front.size
                val wide = QUESTIONS in layout.front && spare >= (78 * fontScale - 42).dp
                layout.front.forEach { id ->
                    val width = when {
                        id == QUESTIONS && wide -> Modifier.width((78 * fontScale + 6).dp)
                        id == MODE && spare >= 12.dp -> Modifier.width(60.dp)
                        else -> Modifier.weight(1f)
                    }
                    cap(id, width.padding(horizontal = 3.dp), wide)
                }
                if (layout.front.isEmpty()) Spacer(Modifier.weight(1f))
                if (hasMore) {
                    KeyCap(
                        active = keypad.panel == Panel.MORE, sticky = true, description = "More keys",
                        onPress = { toggle(Panel.MORE) }, modifier = Modifier.width(48.dp).padding(horizontal = 3.dp),
                    ) {
                        Icon(
                            if (keypad.panel == Panel.MORE) Icons.Outlined.ExpandMore else Icons.Outlined.GridView,
                            null, tint = if (keypad.panel == Panel.MORE || mods.armed) Rex.accent else Rex.textDim,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (!compact) keyboard()
            }
        }
    }
}

@Composable
private fun ExtraKeys(
    profile: KeyProfile,
    stripShown: Boolean,
    agentActions: (@Composable () -> Unit)?,
    onToggleStrip: (() -> Unit)?,
    ids: List<String>,
    grouped: Boolean,
    keyboard: (@Composable () -> Unit)?,
    cap: @Composable (String, Modifier) -> Unit,
) {
    FloatingKeys { columns ->
        Row(
            Modifier.fillMaxWidth().height(48.dp).padding(start = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val title = when (profile) {
                KeyProfile.CODEX -> "Codex"
                KeyProfile.CLAUDE -> "Claude"
                KeyProfile.AGENT -> "Agent keys"
                KeyProfile.TERMINAL -> "Terminal keys"
            }
            ProgramIcon(title.lowercase(), size = 22.dp)
            Text(title, color = Rex.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Spacer(Modifier.weight(1f))
            if (profile == KeyProfile.CODEX && keyboard == null) {
                Text("Questions   Alt + ↑", color = Rex.textDim, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(end = 8.dp))
            }
            if (onToggleStrip != null) TextButton(onClick = onToggleStrip) {
                Icon(Icons.Outlined.Tune, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (stripShown) "Hide controls" else "Show controls", fontSize = 12.sp, maxLines = 1)
            }
            keyboard?.invoke()
        }
        agentActions?.invoke()
        keyRows(ids, grouped, columns).forEach { row -> KeyRow(row, cap) }
    }
}

@Composable
private fun FloatingKeys(content: @Composable (Int) -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    BoxWithConstraints(
        Modifier.padding(horizontal = 6.dp, vertical = 4.dp).widthIn(max = 600.dp).fillMaxWidth()
            .shadow(10.dp, shape).clip(shape).background(Rex.surface)
            .border(1.dp, Rex.divider, shape).padding(horizontal = 6.dp),
    ) {
        val cols = (maxWidth.value / (48 * LocalDensity.current.fontScale.coerceIn(1f, 1.4f))).toInt().coerceIn(3, 8)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
            content(cols)
        }
    }
}

@Composable
private fun KeyRow(ids: List<String>, cap: @Composable (String, Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        ids.forEach { cap(it, Modifier.weight(1f).padding(horizontal = 3.dp)) }
    }
}

/** The keys held for the next key, which say whether they are on. */
private val STICKY = setOf(Special.SHIFT, Special.CTRL, Special.ALT)

@Composable
private fun KeyCap(
    modifier: Modifier = Modifier,
    active: Boolean = false,
    sticky: Boolean = false,
    repeat: Boolean = false,
    description: String? = null,
    enabled: Boolean = true,
    onPress: () -> Unit,
    onRefused: () -> Unit = {},
    accent: Boolean = false,
    content: @Composable () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val press by rememberUpdatedState(onPress)
    val refused by rememberUpdatedState(onRefused)
    val touch = Modifier
        // One key to a screen reader, its label and state together.
        .semantics(mergeDescendants = true) {
            description?.let { contentDescription = it }
            // A held modifier is a switch, on until the next key uses it.
            if (sticky) {
                role = Role.Switch
                toggleableState = ToggleableState(active)
            } else role = Role.Button
            if (!enabled) disabled()
            onClick { if (enabled) press(); enabled }
        }
        .pointerInput(repeat, enabled) {
            // A dimmed key sends nothing, and says so.
            if (!enabled) return@pointerInput detectTapGestures(onTap = { refused() })
            // Whether this touch's hold has started repeating, so its release doesn't press once more.
            var repeated = false
            // A key fires on tap, not on touch, so scrolling the bar types nothing.
            // Holding a repeating key still keeps it going until release.
            detectTapGestures(
                onPress = {
                    pressed = true
                    repeated = false
                    val job = if (repeat) scope.launch {
                        delay(400)
                        repeated = true
                        while (true) {
                            press()
                            delay(55)
                        }
                    } else null
                    // Also when the key is disabled mid-hold, which cancels this gesture.
                    try {
                        tryAwaitRelease()
                    } finally {
                        job?.cancel()
                        pressed = false
                    }
                },
                onTap = { if (!repeated) press() },
            )
        }
    KeyFace(modifier, touch, active, pressed, enabled, accent, content)
}

/** Drawn to fit the bar, with a touch target that reaches over the gaps beside it. */
@Composable
internal fun KeyFace(
    modifier: Modifier,
    touch: Modifier,
    active: Boolean,
    pressed: Boolean,
    enabled: Boolean = true,
    accent: Boolean = false,
    content: @Composable () -> Unit,
) {
    Box(
        modifier.reaching(touch)
            .height(40.dp).alpha(if (enabled) 1f else 0.4f).clip(RoundedCornerShape(9.dp))
            .background(if (active || pressed) Rex.keyActive else if (accent) Rex.accentSoft else Rex.keyBg)
            .border(0.5.dp, if (active) Rex.accent else Color.Transparent, RoundedCornerShape(9.dp))
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) { content() }
}
