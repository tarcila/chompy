package com.jeffarese.rexmobile.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.jeffarese.rexmobile.FakeRex
import com.jeffarese.rexmobile.rex.WebDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TerminalWebRoutesTest {
    @get:Rule val rule = createComposeRule()

    @Test fun directLanLinkDoesNotContactRex() {
        val fake = FakeRex()
        val link = WebDestination.parse("http://10.0.4.1:8765/docs?q=a%2Fb")!!
        rule.setContent {
            RexTheme { TerminalWebRoutes(fake, TerminalWebRouteTarget("https://rex.test", "s1", "Workstation", link)) {} }
        }
        rule.onNodeWithText("Forward via Workstation", substring = true).assertExists()
        rule.onNodeWithText("Other apps on this phone", substring = true).assertExists()
        rule.onNodeWithText("Open directly").performClick()
        val context = ApplicationProvider.getApplicationContext<Application>()
        assertEquals(link.url, shadowOf(context).nextStartedActivity.dataString)
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun browserRewritePreservesSchemeAndEncodedComponents() {
        val link = WebDestination.parse("https://worker.local:8443/a%2Fb?x=q%20z#anchor%2B")!!
        assertEquals("https://127.0.0.1:12345/a%2Fb?x=q%20z#anchor%2B", link.phoneLoopback(12345).url)
    }
}
