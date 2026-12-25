package org.olcbox.app.vpn

import org.olcbox.app.desktop.DesktopOs
import org.olcbox.app.desktop.DesktopPaths
import org.olcbox.app.ui.components.ComputerConnect

/** Which note this computer shows before its first connect, by the mode in force. */
fun computerConnect(mode: DesktopConnectionMode?): ComputerConnect = computerConnectFor(DesktopPaths.os, mode)

internal fun computerConnectFor(os: DesktopOs, mode: DesktopConnectionMode?): ComputerConnect = when {
    mode == DesktopConnectionMode.Proxy -> ComputerConnect.Proxy
    os == DesktopOs.Windows -> ComputerConnect.WholeWindows
    os == DesktopOs.MacOS -> ComputerConnect.WholeMac
    else -> ComputerConnect.WholeLinux
}
