package org.olcbox.app

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.olcbox.app.RustE2eDevice.SHELL_PACKAGE
import org.olcbox.app.RustE2eDevice.UNREACHABLE
import org.olcbox.app.vpn.VpnStatus
import org.olcbox.app.vpn.service.OlcboxVpnState
import org.olcbox.app.vpn.service.RustCore

/**
 * An app left out of the VPN cannot use the tunnel, however it ties its socket
 * to it; an app the VPN carries still can, and its UDP too.
 *
 * The shell (uid 2000) is the app: [ShellNet]'s `bound` mode ties a socket to the
 * VPN in the three ways an app can, and asks for [UNREACHABLE], which only the
 * core can answer (to a server in this process, TCP and UDP alike). Android 9 and
 * older cannot tell the VPN whose connection it is: the ways are tried and
 * written down there, and nothing is asked of them.
 */
@RunWith(AndroidJUnit4::class)
class RustLeftOutE2ETest {
    private val d = RustE2eDevice
    private val login = d.newLogin()
    private lateinit var server: RustE2eDevice.RedirectServer
    private val echo = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
    private val datagrams = AtomicInteger()

    /** Where the core leads [UNREACHABLE]:443: it counts the TLS greetings of downloads. */
    private val download = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    private val downloads = AtomicInteger()

    @Before
    fun setUp() {
        d.consent()
        server = RustE2eDevice.RedirectServer()
        Thread {
            val buf = ByteArray(2048)
            while (!echo.isClosed) {
                runCatching {
                    val p = DatagramPacket(buf, buf.size)
                    echo.receive(p)
                    datagrams.incrementAndGet()
                    echo.send(DatagramPacket(p.data, p.length, p.address, p.port))
                }
            }
        }.also { it.isDaemon = true }.start()
        Thread {
            while (!download.isClosed) {
                runCatching {
                    download.accept().use {
                        it.soTimeout = 5_000
                        if (it.getInputStream().read() == TLS_HANDSHAKE) downloads.incrementAndGet()
                    }
                }
            }
        }.also { it.isDaemon = true }.start()
        RustCore.testConfig = { port, tunLogin ->
            val user = tunLogin ?: login
            """{"log":{"loglevel":"warning","access":"none"},
              "inbounds":[{"tag":"in","protocol":"socks","listen":"127.0.0.1","port":$port,
                "settings":{"auth":"password","accounts":[{"user":"${user.username}","pass":"${user.password}"}],"udp":true}}],
              "outbounds":[{"tag":"direct","protocol":"freedom"},
                {"tag":"tcp","protocol":"freedom","settings":{"redirect":"127.0.0.1:${server.port}"}},
                {"tag":"udp","protocol":"freedom","settings":{"redirect":"127.0.0.1:${echo.localPort}"}},
                {"tag":"download","protocol":"freedom","settings":{"redirect":"127.0.0.1:${download.localPort}"}}],
              "routing":{"domainStrategy":"AsIs","rules":[
                {"type":"field","ip":["$UNREACHABLE"],"network":"tcp","port":"443","outboundTag":"download"},
                {"type":"field","ip":["$UNREACHABLE"],"network":"tcp","outboundTag":"tcp"},
                {"type":"field","ip":["$UNREACHABLE"],"network":"udp","outboundTag":"udp"}]}}"""
        }
        d.saveProfile(RustE2eDevice.PLACEHOLDER_LINK)
    }

    @After
    fun tearDown() {
        try {
            if (d.serviceRunning() || OlcboxVpnState.status.value !is VpnStatus.Disconnected) d.stopVpnAndWait()
        } finally {
            RustCore.testConfig = null
            echo.close()
            server.close()
            download.close()
            d.asShell("content delete --uri $DOWNLOADS")
        }
    }

    private fun connect(split: String, proxy: List<String> = emptyList(), bypass: List<String> = emptyList()) {
        val applied = d.logCount("Split tunneling:")
        d.startVpn(d.startIntent(login, split, proxy, bypass))
        d.waitForConnected()
        d.waitFor("the app lists to be applied", 10_000) { d.logCount("Split tunneling:") > applied }
    }

    private fun vpnHandle(): Long {
        val cm = d.context.getSystemService(ConnectivityManager::class.java)
        var handle: Long? = null
        d.waitFor("Android to list the VPN network", 10_000) {
            @Suppress("DEPRECATION")
            handle = cm.allNetworks.firstOrNull {
                cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }?.networkHandle
            handle != null
        }
        return handle!!
    }

    /** What came of each way, TCP and UDP, as `<way>/<protocol>` to the helper's outcome. */
    private fun tryEveryWay(label: String): Map<String, String> =
        listOf("device", "address", "network:${vpnHandle()}").flatMap { way ->
            listOf("tcp", "udp").map { protocol ->
                val needle = if (protocol == "tcp") server.nonce else "UDP-${System.nanoTime()}"
                val hits = server.hits.get()
                val seen = datagrams.get()
                val out = d.shellNet("bound", way, protocol, UNREACHABLE, "80", needle, "4000")
                val line = out.lines().firstOrNull { it.startsWith("RESULT ") }.orEmpty()
                val name = "${way.substringBefore(':')}/$protocol"
                val atServer = if (protocol == "tcp") server.hits.get() - hits else datagrams.get() - seen
                d.say("RESULT $label $name: ${line.removePrefix("RESULT ")} (server +$atServer)")
                // What reached the server went through the tunnel, answered or not.
                name to if (atServer > 0) "THROUGH" else line.split(' ').getOrElse(1) { "UNAVAILABLE" }
            }
        }.toMap()

    /** Nothing from a left-out app reaches the server behind the tunnel. */
    private fun assertKeptOut(outcomes: Map<String, String>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        assertEquals("ways a left-out app got through the tunnel", emptyList<String>(), outcomes.filterValues { it == "THROUGH" }.keys.toList())
        assertEquals("ways the helper could not try", emptyList<String>(), outcomes.filterValues { it == "UNAVAILABLE" }.keys.toList())
    }

    /** An app the VPN carries gets through every way Android lets it tie its socket. */
    private fun assertCarried(outcomes: Map<String, String>) {
        // The helper cannot ask Android 7 for a network by its handle: its process dies there.
        val lost = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) listOf("SILENT") else listOf("SILENT", "UNAVAILABLE")
        // A TCP socket tied to the interface by its name: Android names no owner for it, whoever
        // it belongs to, so it is refused to a carried app as to a left-out one. No app needs it:
        // a carried app's plain socket goes to the VPN by itself.
        val nobodys = "device/tcp"
        assertEquals("ways a carried app lost", emptyList<String>(), (outcomes - nobodys).filterValues { it in lost }.keys.toList())
        // A plain socket, the ordinary app: connected for TCP, unconnected for UDP.
        assertEquals(true, d.shellFetch(UNREACHABLE, 80, "/plain", server.nonce))
        val nonce = "UDP-plain-${System.nanoTime()}"
        val reply = d.shellUdp(UNREACHABLE, 80, nonce)
        d.say("RESULT carried plain udp: $reply")
        assertEquals("a carried app's UDP: $reply", true, reply.contains(nonce))
    }

    @Test
    fun aBypassedAppCannotUseTheTunnel() {
        connect("bypass_selected", bypass = listOf(SHELL_PACKAGE))
        assertKeptOut(tryEveryWay("bypassed"))
    }

    @Test
    fun anAppNotOnTheListCannotUseTheTunnel() {
        connect("proxy_selected", proxy = listOf(d.testPackage))
        assertKeptOut(tryEveryWay("not listed"))
    }

    /**
     * A download the shell asks of Android's DownloadManager, as any app does. The downloader
     * opens it on the shell's network but under its own uid. https: the downloader refuses
     * clear text to the shell, and the TLS greeting is proof enough of the way it came.
     */
    private fun askForADownload() {
        d.asShell("content delete --uri $DOWNLOADS")
        val out = d.asShell(
            "content insert --uri $DOWNLOADS" +
                " --bind uri:s:https://$UNREACHABLE/file --bind is_public_api:b:true" +
                " --bind destination:i:2 --bind visibility:i:0 --bind notificationpackage:s:$SHELL_PACKAGE" +
                " --bind allow_metered:b:true --bind allow_roaming:b:true --bind allowed_network_types:i:-1"
        )
        d.say("RESULT download asked: ${out.trim()} status ${downloadStatus()}")
    }

    /** The status column of the shell's one download; null when there is none. */
    private fun downloadStatus(): Int? =
        Regex("status=(\\d+)").find(d.asShell("content query --uri $DOWNLOADS --projection status"))
            ?.groupValues?.get(1)?.toInt()

    @Test
    fun aListedAppsDownloadGoesThroughTheTunnelAndNoOtherDoes() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        connect("proxy_selected", proxy = listOf(d.testPackage))
        askForADownload()
        // Past "pending", so the downloader did try: a job that never ran proves nothing.
        d.waitFor("the download of an app not listed to be tried", 60_000) {
            downloadStatus().let { it != null && it != STATUS_PENDING }
        }
        Thread.sleep(10_000)
        assertEquals("a download of an app not listed came through the tunnel", 0, downloads.get())
        d.asShell("content delete --uri $DOWNLOADS")
        d.stopVpnAndWait()

        connect("proxy_selected", proxy = listOf(SHELL_PACKAGE))
        askForADownload()
        d.waitFor("a listed app's download to come through the tunnel", 60_000) { downloads.get() > 0 }
    }

    @Test
    fun aCarriedAppStillGetsThroughWithAListOn() {
        connect("bypass_selected", bypass = listOf(d.testPackage))
        assertCarried(tryEveryWay("beside a bypass list"))
        d.stopVpnAndWait()

        connect("proxy_selected", proxy = listOf(SHELL_PACKAGE))
        assertCarried(tryEveryWay("listed"))
    }

    private companion object {
        const val DOWNLOADS = "content://downloads/my_downloads"

        /** Downloads.Impl.STATUS_PENDING. */
        const val STATUS_PENDING = 190
        const val TLS_HANDSHAKE = 0x16
    }
}
