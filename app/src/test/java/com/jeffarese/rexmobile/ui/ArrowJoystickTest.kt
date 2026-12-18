package com.jeffarese.rexmobile.ui

import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.jeffarese.rexmobile.terminal.PromptOption
import com.jeffarese.rexmobile.terminal.ScreenPrompt
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class ArrowJoystickTest {
    @get:Rule val rule = createComposeRule()

    private val sink = RecordingSink()
    private var controls by mutableStateOf(TerminalControls(sink, StickyModifiers()))
    private var ready by mutableStateOf(true)

    private fun show(profile: KeyProfile = KeyProfile.TERMINAL) = rule.setContent {
        RexTheme {
            val keys = if (profile == KeyProfile.TERMINAL) listOf(KEY_ARROWS) else DEFAULT_KEY_BAR_IDS
            KeyBar(controls, directTyping = false, onPaste = {}, onToggleTyping = {},
                keys = keys, enabled = ready, profile = profile)
        }
    }

    private fun arrows() = rule.onNodeWithContentDescription("Arrows")
    private fun right() = rule.onNodeWithContentDescription("Right")

    @Test fun touchTapTogglesTheExistingArrowRowWithoutSending() {
        show()
        arrows().performTouchInput { click(center + Offset(width * .35f, 0f)) }
        right().assertExists()
        arrows().performTouchInput { click() }
        right().assertDoesNotExist()
        rule.runOnIdle { assertEquals(emptyList<SentKey>(), sink.keys) }
    }

    @Test fun slideSendsOneArrowAndDoesNotToggleTheRow() {
        show()
        arrows().performTouchInput {
            down(center)
            moveTo(center + Offset(90f, 0f))
            up()
        }
        right().assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf(SentKey(KeyEvent.KEYCODE_DPAD_RIGHT)), sink.keys) }
    }

    @Test fun semanticClickStillOpensTheArrowRowWithoutInput() {
        ready = false
        show()
        arrows().performClick()
        right().assertExists()
        rule.runOnIdle { assertEquals(emptyList<SentKey>(), sink.keys) }
    }

    @Test fun centersAndChangesDirectionWithoutTogglingOrReusingAlt() {
        controls.modifiers.alt = true
        show()
        arrows().performTouchInput {
            down(center)
            moveTo(center + Offset(90f, 0f))
            moveTo(center + Offset(80f, -90f)) // Near the diagonal, stay right.
            moveTo(center + Offset(15f, -90f))
            moveTo(center)
            up()
        }
        right().assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(listOf(SentKey(KeyEvent.KEYCODE_DPAD_RIGHT, alt = true), SentKey(KeyEvent.KEYCODE_DPAD_UP)), sink.keys)
        }
    }

    @Test fun holdingRepeatsUntilReturningToCenter() {
        show()
        arrows().performTouchInput { down(center); moveTo(center + Offset(90f, 0f)) }
        rule.mainClock.advanceTimeBy(400)
        assertRightCount(1)
        rule.mainClock.advanceTimeBy(150)
        assertRightCount(2)
        rule.mainClock.advanceTimeBy(170)
        assertRightCount(3)
        arrows().performTouchInput { moveTo(center) }
        rule.mainClock.advanceTimeBy(700)
        assertRightCount(3)
        arrows().performTouchInput { up() }
        right().assertDoesNotExist()
    }

    @Test fun movingFartherOutSpeedsUpRepeatsAndMovingBackSlowsThemDown() {
        show()
        val near = rule.density.run { Offset(20.dp.toPx(), 0f) }
        val far = rule.density.run { Offset(60.dp.toPx(), 0f) }
        arrows().performTouchInput { down(center); moveTo(center + near) }
        rule.mainClock.advanceTimeBy(400)
        assertRightCount(1)
        rule.mainClock.advanceTimeBy(280)
        assertRightCount(2) // Close to the dead zone, the second repeat hasn't fired.

        arrows().performTouchInput { moveTo(center + far) }
        assertRightCount(2) // Changing speed is not a direction change.
        rule.mainClock.advanceTimeBy(220)
        assertRightCount(5)

        arrows().performTouchInput { moveTo(center + near) }
        val count = rule.runOnIdle { sink.keys.size }
        rule.mainClock.advanceTimeBy(150)
        assertRightCount(count + 1) // Only the already-scheduled fast repeat.
        arrows().performTouchInput { up() }
    }

    @Test fun cancellationDoesNotDispatchLateRepeatsOrToggle() {
        show()
        arrows().performTouchInput { down(center); moveTo(center + Offset(90f, 0f)); cancel() }
        rule.mainClock.advanceTimeBy(700)
        assertRightCount(1)
        right().assertDoesNotExist()
    }

    @Test fun losingReadinessStopsRepeating() {
        show()
        arrows().performTouchInput { down(center); moveTo(center + Offset(90f, 0f)) }
        rule.runOnIdle { ready = false }
        rule.waitForIdle() // Apply the readiness change before advancing the repeat clock.
        rule.mainClock.advanceTimeBy(700)
        assertRightCount(1)
        arrows().performTouchInput { up() }
        right().assertDoesNotExist()
    }

    @Test fun replacingControlsCancelsTheOldGesture() {
        val next = RecordingSink()
        show()
        arrows().performTouchInput { down(center); moveTo(center + Offset(90f, 0f)) }
        rule.runOnIdle { controls = TerminalControls(next, StickyModifiers()) }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(700)
        arrows().performTouchInput { moveTo(center + Offset(0f, -90f)); up() }
        assertRightCount(1)
        right().assertDoesNotExist()
        rule.runOnIdle { assertEquals(emptyList<SentKey>(), next.keys) }
    }

    @Test fun agentShortcutsUseTheSameArrowRowAndJoystick() {
        show(KeyProfile.CODEX)
        val directions = listOf("Up", "Down", "Left", "Right").map { rule.onNodeWithContentDescription(it) }
        val more = rule.onNodeWithContentDescription("More keys")
        more.performClick()
        directions.forEach { it.assertDoesNotExist() }
        more.performClick()
        arrows().performTouchInput { click() }
        directions.forEach { it.assertExists() }
        arrows().performTouchInput { click() }
        arrows().performTouchInput { down(center); moveTo(center + Offset(90f, 0f)); up() }
        directions.forEach { it.assertDoesNotExist() }
        assertRightCount(1)
    }

    private fun assertRightCount(count: Int) = rule.runOnIdle {
        assertEquals(List(count) { SentKey(KeyEvent.KEYCODE_DPAD_RIGHT) }, sink.keys)
    }

    private data class SentKey(val code: Int, val alt: Boolean = false)

    private class RecordingSink : TerminalSink {
        val keys = mutableListOf<SentKey>()
        override fun key(code: Int, ctrl: Boolean, alt: Boolean, shift: Boolean) {
            keys += SentKey(code, alt)
        }
        override fun bytes(bytes: ByteArray) = error("unexpected bytes")
        override fun paste(text: String) = error("unexpected paste")
        override fun choose(prompt: ScreenPrompt, option: PromptOption) = error("unexpected prompt answer")
    }
}
