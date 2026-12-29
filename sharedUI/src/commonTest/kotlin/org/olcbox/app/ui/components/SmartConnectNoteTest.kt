package org.olcbox.app.ui.components

import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.sub_smart_connect_session_note
import multiplatform_app.sharedui.generated.resources.sub_smart_connect_session_note_ios
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SmartConnectNoteTest {
    @Test fun aTunnelSaysThatItMovesAndALocalProxyDoesNot() {
        for (os in listOf("android", "windows", "macos", "linux")) {
            assertEquals(Res.string.sub_smart_connect_session_note, smartConnectSessionNote(os, localProxyOnly = false), os)
            assertNull(smartConnectSessionNote(os, localProxyOnly = true), os)
        }
        assertEquals(Res.string.sub_smart_connect_session_note_ios, smartConnectSessionNote("ios", localProxyOnly = false))
    }
}
