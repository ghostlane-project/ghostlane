package org.olcbox.app.vpn

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotificationAskTest {
    @Test
    fun askedOnceOnAPhoneThatHasThePermissionToGive() {
        assertTrue(NotificationAsk.due(sdk = 33, granted = false, television = false, asked = false))
        assertFalse(NotificationAsk.due(sdk = 33, granted = false, television = false, asked = true))
        assertFalse(NotificationAsk.due(sdk = 33, granted = true, television = false, asked = false))
        assertFalse(NotificationAsk.due(sdk = 33, granted = false, television = true, asked = false))
        assertFalse(NotificationAsk.due(sdk = 32, granted = false, television = false, asked = false))
    }

    @Test
    fun theLinkOfALaunchIsNewOnlyTheFirstTime() {
        assertTrue(LaunchLink.isFresh(restored = false, fromRecents = false))
        assertFalse(LaunchLink.isFresh(restored = true, fromRecents = false))
        assertFalse(LaunchLink.isFresh(restored = false, fromRecents = true))
    }
}
