package org.olcbox.app.ios

import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import org.olcbox.app.vpn.NoticeAhead
import org.olcbox.app.vpn.NoticeBoard
import org.olcbox.app.vpn.NoticePermission

/** The notices the phone shows by itself, through Swift (SwiftPlatformBridge). On the main thread. */
internal class IosNoticeBoard(private val platformBridge: IosPlatformBridge) : NoticeBoard {
    override suspend fun permission(): NoticePermission = answerOf(platformBridge::noticePermission)

    override suspend fun ask() {
        answerOf(platformBridge::askForNotices)
    }

    override fun plan(notices: List<NoticeAhead>) = platformBridge.planNotices(notices)

    override fun hourOfDate(epochMs: Long, daysBefore: Int, hour: Int): Long =
        platformBridge.hourOfDate(epochMs, daysBefore, hour)

    private suspend fun answerOf(question: (IosNoticeCallback) -> Unit): NoticePermission =
        suspendCancellableCoroutine { continuation ->
            question(object : IosNoticeCallback {
                override fun onAnswer(permission: NoticePermission) {
                    if (continuation.isActive) continuation.resume(permission)
                }
            })
        }
}
