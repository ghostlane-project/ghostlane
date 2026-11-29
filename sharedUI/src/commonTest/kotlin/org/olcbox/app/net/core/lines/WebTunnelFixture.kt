package org.olcbox.app.net.core.lines

import org.olcbox.app.net.IosCoreFixtures
import org.olcbox.app.net.IosCoreLine
import org.olcbox.app.net.core.CoreCase
import org.olcbox.app.net.core.CoreLine
import org.olcbox.app.net.core.CoreLineFixture

/**
 * WebTunnel's two shapes, each by the link the iPhone ships it with, and each
 * once more with its certificate checks waived (`allowInsecure=1`), which is
 * carried with the flag.
 */
object WebTunnelFixture : CoreLineFixture {
    override val line: CoreLine = WebTunnel

    /** The iPhone's link of [line] with `allowInsecure=1` before its tag. */
    private fun shippedWaiving(line: IosCoreLine, tag: String): String =
        IosCoreFixtures.links.getValue(line).substringBefore('#') + "&allowInsecure=1#$tag"

    override val cases: List<CoreCase> = listOf(
        CoreCase.shipped(IosCoreLine.WebTunnelWs),
        CoreCase.shipped(IosCoreLine.WebTunnelHttpUpgrade),
        CoreCase("webtunnel-ws-insecure", shippedWaiving(IosCoreLine.WebTunnelWs, "webtunnel-ws-insecure")),
        CoreCase("webtunnel-httpupgrade-insecure", shippedWaiving(IosCoreLine.WebTunnelHttpUpgrade, "webtunnel-httpupgrade-insecure")),
    )
}
