package com.jeffarese.rexmobile.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToLong

/** Minimum dead-zone radius in dp, so a resting thumb doesn't register a direction. */
private const val DEAD_ZONE_MIN_DP = 12
/** Distance in dp over which repeat speed ramps from slowest to fastest. */
private const val ACCELERATION_RANGE_DP = 36
/** Repeat interval at the edge of the dead zone, in milliseconds. */
private const val REPEAT_SLOWEST_MS = 240L
/** Repeat interval at full deflection, in milliseconds. */
private const val REPEAT_FASTEST_MS = 70L
/** Delay before the first auto-repeat fires after a direction is held, in milliseconds. */
private const val REPEAT_INITIAL_DELAY_MS = 500L

@Composable
internal fun ArrowJoystickCap(
    modifier: Modifier,
    controls: TerminalControls,
    enabled: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onStep: (String) -> Unit,
    onTick: () -> Unit,
    content: @Composable () -> Unit,
) {
    var pressed by remember(controls, enabled) { mutableStateOf(false) }
    var direction by remember(controls, enabled) { mutableStateOf<String?>(null) }
    val toggle by rememberUpdatedState(onToggle)
    val step by rememberUpdatedState(onStep)
    val tick by rememberUpdatedState(onTick)
    val touch = Modifier
        .semantics(mergeDescendants = true) {
            contentDescription = "Arrows"
            role = Role.Switch
            toggleableState = ToggleableState(expanded)
            onClick { toggle(); true }
        }
        .pointerInput(controls, enabled) {
            val slop = viewConfiguration.touchSlop
            val deadZone = maxOf(slop, DEAD_ZONE_MIN_DP.dp.toPx())
            val accelerationRange = ACCELERATION_RANGE_DP.dp.toPx()
            coroutineScope {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pressed = true
                    val send = step // Keep a held gesture bound to the pane where it started.
                    var dragging = false
                    var repeat: Job? = null
                    var repeatMs = REPEAT_SLOWEST_MS
                    val center = Offset(size.width / 2f, size.height / 2f)
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            if ((change.position - down.position).getDistance() >= slop) dragging = true
                            if (!change.pressed) {
                                if (!dragging && !change.isOutOfBounds(size, extendedTouchPadding)) toggle()
                                change.consume()
                                break
                            }
                            change.consume()
                            if (!enabled || !dragging) continue

                            val delta = change.position - center
                            val next = joystickDirection(delta, deadZone, direction)
                            if (next != null) {
                                val strength = ((delta.getDistance() - deadZone) / accelerationRange).coerceIn(0f, 1f)
                                repeatMs = (REPEAT_SLOWEST_MS - (REPEAT_SLOWEST_MS - REPEAT_FASTEST_MS) * strength).roundToLong()
                            }
                            // Update the next interval without restarting a held direction's repeat job.
                            if (next == direction) continue
                            repeat?.cancel()
                            direction = next
                            if (next != null) {
                                tick()
                                send(next)
                                repeat = launch {
                                    delay(REPEAT_INITIAL_DELAY_MS)
                                    while (isActive) {
                                        send(next)
                                        delay(repeatMs)
                                    }
                                }
                            }
                        }
                    } finally {
                        repeat?.cancel()
                        direction = null
                        pressed = false
                    }
                }
            }
        }
    KeyFace(modifier, touch, active = expanded, pressed = pressed) {
        val arrow = direction
        if (arrow == null) content()
        else Text(arrow, color = Rex.palette.readable(Rex.accent), fontSize = 19.sp)
    }
}

private fun joystickDirection(delta: Offset, deadZone: Float, previous: String?): String? {
    if (delta.getDistance() < deadZone) return null
    val x = abs(delta.x)
    val y = abs(delta.y)
    val horizontal = when (previous) {
        "←", "→" -> x >= y * .85f
        "↑", "↓" -> y < x * .85f
        else -> x > y
    }
    return if (horizontal) { if (delta.x < 0) "←" else "→" }
    else { if (delta.y < 0) "↑" else "↓" }
}
