package org.olcbox.app.ui.features.home

import org.olcbox.app.vpn.KILL_SWITCH_HOLDS_TRAFFIC
import org.olcbox.app.vpn.KILL_SWITCH_HOLDS_TRAFFIC_MAC
import org.olcbox.app.vpn.KILL_SWITCH_HOLDS_TRAFFIC_WINDOWS
import org.olcbox.app.vpn.OlcrtcFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which messages lead into the guide, and to what place of it. scripts/check-docs.py holds the guide's side. */
class NoticeGuideTest {
    @Test fun aMessageLeadsToThePlaceNamedAfterItsString() {
        assertEquals("line-carries-nothing", noticeAnchor(OlcrtcFailure.NOTHING_BACK))
        assertEquals("olcrtc-failure-not-the-server", noticeAnchor(OlcrtcFailure.NOT_THE_SERVER))
        assertEquals("failure-generic", noticeAnchor(OlcrtcFailure.GENERIC))
    }

    /** A page cannot come over the network such a message says is down. */
    @Test fun aMessageOfNoNetworkLeadsNowhere() {
        for (text in listOf(
            OlcrtcFailure.NO_NETWORK, KILL_SWITCH_HOLDS_TRAFFIC, KILL_SWITCH_HOLDS_TRAFFIC_MAC, KILL_SWITCH_HOLDS_TRAFFIC_WINDOWS
        )) assertNull(noticeAnchor(text), text)
    }

    @Test fun wordsTheAppDidNotWriteLeadNowhere() {
        assertNull(noticeAnchor("The driver said 0x1F."))
        assertNull(noticeAnchor(""))
    }
}
