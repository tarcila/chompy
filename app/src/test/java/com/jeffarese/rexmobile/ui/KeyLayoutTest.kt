package com.jeffarese.rexmobile.ui

import org.junit.Assert.*
import org.junit.Test

class KeyLayoutTest {
    @Test fun phoneDefaults() {
        fun front(profile: KeyProfile, shiftTab: Boolean = true, slots: Int = 5) =
            keyLayout(profile, DEFAULT_KEY_BAR_IDS, shiftTab, slots).front
        assertEquals(listOf("esc", QUESTIONS, KEY_ARROWS, "⏎", "tab"), front(KeyProfile.CODEX))
        assertEquals(listOf("esc", MODE, KEY_ARROWS, "⏎", "tab"), front(KeyProfile.CLAUDE))
        assertEquals(listOf("esc", "tab", KEY_ARROWS, "⏎", "^C"), front(KeyProfile.CLAUDE, false))
        assertEquals(front(KeyProfile.CLAUDE, false), front(KeyProfile.AGENT))
        assertEquals(listOf("esc", QUESTIONS, KEY_ARROWS), front(KeyProfile.CODEX, slots = 3))
        assertEquals(DEFAULT_KEY_BAR_IDS.take(5), front(KeyProfile.TERMINAL))
    }

    @Test fun preserveCustomPinsHiddenKeysAndOrder() {
        val custom = listOf("paste", "^R", "alt", "⏎", "ctrl")
        val codex = keyLayout(KeyProfile.CODEX, custom, true, 4)
        assertEquals(listOf("paste", "^R", QUESTIONS, "⏎"), codex.front)
        assertEquals(listOf("alt", "ctrl"), codex.extra)
        assertFalse(MODE in keyLayout(KeyProfile.CLAUDE, custom, true, 5).front)
        val plain = keyLayout(KeyProfile.TERMINAL, custom, true, 3)
        assertEquals(custom, plain.front + plain.extra)
    }

    @Test fun customArrowChoicesStayExplicit() {
        val withArrows = keyLayout(KeyProfile.CLAUDE, listOf("paste", "ctrl", KEY_ARROWS, "⏎"), true, 3)
        assertEquals(listOf("paste", "ctrl", KEY_ARROWS), withArrows.front)
        assertEquals(listOf("⏎"), withArrows.extra)

        val individual = keyLayout(KeyProfile.AGENT, listOf("↑", "↓", "tab", "←", "→"), true, 4)
        assertEquals(listOf("↑", "↓", "tab"), individual.front)
        assertEquals(listOf("←", "→"), individual.extra)
    }

    @Test fun everyDefaultKeyRemainsReachableExactlyOnceAcrossWidths() {
        for (profile in KeyProfile.entries) for (slots in 3..10) for (cols in 3..8) {
            val layout = keyLayout(profile, DEFAULT_KEY_BAR_IDS, true, slots)
            val rows = keyRows(layout.extra, true, cols)
            assertTrue(rows.all { it.size in 1..cols })
            val all = layout.front + rows.flatten()
            assertEquals(all.distinct(), all)
            val expected = DEFAULT_KEY_BAR_IDS.toMutableSet()
            if (profile == KeyProfile.CODEX) expected.add(QUESTIONS)
            if (profile == KeyProfile.CLAUDE) {
                expected.remove(BACK_TAB)
                expected.add(MODE)
            }
            assertEquals(expected, all.toSet())
        }
    }
}
