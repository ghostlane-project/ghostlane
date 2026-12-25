package org.olcbox.app.ui.components

/** How a computer is about to connect, which is what it has to say before the first time. */
enum class ComputerConnect { WholeWindows, WholeLinux, WholeMac, Proxy }

/**
 * A computer's note before its first connect, in place of the phone's disclosure:
 * that one promises a system VPN, a system dialog and system settings, and a
 * computer has none of the three.
 */
class ComputerFirstConnect(
    val connect: ComputerConnect,
    /** Takes the proxy mode instead. Null where there is no such choice to make. */
    val onUseProxy: (() -> Unit)? = null
)
