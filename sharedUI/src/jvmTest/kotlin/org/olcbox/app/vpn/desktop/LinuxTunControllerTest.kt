package org.olcbox.app.vpn.desktop

import org.junit.Assume
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The file hev reads in the Linux tunnel, for each engine the tunnel can
 * stand in front of. The Go engines take UDP ASSOCIATE and nothing else;
 * ghostlane-engine's SOCKS inbound with a login refuses an association that
 * names no port, which is what hev sends, and takes hev's own FWD UDP lane.
 * scripts/desktop-checks/linux-tun.sh runs both with the real hev.
 */
class LinuxTunControllerTest {
    // The app was closed under a standing block and started again: the rules let out the group of the run
    // before. The script that puts this run in its place touches the guard on names and nothing else.
    @Test
    fun aRunAfterABlockWasLeftIsLetOutToAskAndNothingIsOpened() {
        val script = LinuxTunController.markScriptContent(appPid = 4321)
        assertTrue("todo=4321" in script, script)
        assertTrue("table inet ${LinuxTunController.NFT_TABLE}" in script)
        assertTrue(Regex("^\\s*(ip|iptables|sysctl) ", RegexOption.MULTILINE).find(script) == null, script)
        assertTrue("drop" in script, "the guard stands for everybody else")
        Assume.assumeTrue(File("/bin/sh").exists())
        val check = ProcessBuilder("/bin/sh", "-n").redirectErrorStream(true).start()
        check.outputStream.use { it.write(script.toByteArray()) }
        val said = check.inputStream.bufferedReader().readText()
        assertEquals(0, check.waitFor(), said)
    }

    @Test
    fun theInterfaceIsMadeForTheUserTheAppRunsAs() {
        assertEquals("1000", LinuxTunController.userOf("Name:\tjava\nUid:\t1000\t0\t0\t0\nGid:\t5\t5\t5\t5\n"))
        assertEquals(null, LinuxTunController.userOf("Name:\tjava\n"))
        assertEquals(null, LinuxTunController.userOf("Uid:\t1000;reboot\n"))
    }

    // An engine takes a leftover interface as soon as it sees it: ending what holds the tun must not end that.
    @Test
    fun endingWhatHoldsTheTunSparesTheEngine() {
        assertTrue("(ghostlane-engin*) ;;" in LinuxTunController.tunnelEndLines())
        // and before hev is started over an engine's interface, it goes only from behind a standing block
        val drop = LinuxTunController.dropUnderBlockLine()
        assertTrue(drop.indexOf("dev ${LinuxTunController.KILL_SWITCH_DEVICE}") in 0 until drop.indexOf("ip link del"), drop)
    }

    // What hev was given before the Rust engine, to the byte: the Go engines'
    // tunnel is not changed by it.
    @Test
    fun theGoEnginesTunnelIsWhatItWas() {
        val config = LinuxTunController.configContent(
            socksPort = 10810,
            postUpScript = "/home/a/.olcbox/linux-tun-up.sh",
            preDownScript = "/home/a/.olcbox/linux-tun-down.sh",
            username = "ghost",
            password = "it's"
        )

        assertEquals(
            """
            tunnel:
              name: ghostlane-app0
              mtu: 1500
              multi-queue: false
              ipv4: 10.0.88.88
              post-up-script: /home/a/.olcbox/linux-tun-up.sh
              pre-down-script: /home/a/.olcbox/linux-tun-down.sh

            socks5:
              address: 127.0.0.1
              port: 10810
              username: 'ghost'
              password: 'it''s'
              udp: 'udp'
              pipeline: false

            mapdns:
              address: 1.1.1.1
              port: 53
              network: 100.64.0.0
              netmask: 255.192.0.0
              cache-size: 10000

            misc:
              task-stack-size: 24576
              tcp-buffer-size: 4096
              max-session-count: 1200
              connect-timeout: 10000
              tcp-read-write-timeout: 300000
              udp-read-write-timeout: 60000
              log-file: stderr
              log-level: warn
            """.trimIndent(),
            config
        )
        assertEquals(config, LinuxTunController.configContent(
            socksPort = 10810,
            postUpScript = "/home/a/.olcbox/linux-tun-up.sh",
            preDownScript = "/home/a/.olcbox/linux-tun-down.sh",
            username = "ghost",
            password = "it's",
            udp = LinuxTunController.Udp.Associate
        ))
    }

    // In front of ghostlane-engine the datagrams ride hev's FWD UDP lane, and
    // nothing else of the file differs.
    @Test
    fun beforeGhostlaneEngineTheDatagramsRideTheForwardLane() {
        val associate = LinuxTunController.configContent(socksPort = 10810, username = "u", password = "p")
        val inTcp = LinuxTunController.configContent(
            socksPort = 10810,
            username = "u",
            password = "p",
            udp = LinuxTunController.Udp.InTcp
        )

        assertTrue("\n  udp: 'tcp'\n" in inTcp, inTcp)
        assertEquals(associate.replace("\n  udp: 'udp'\n", "\n  udp: 'tcp'\n"), inTcp)
        // The port is still what a leftover tunnel is asked by.
        assertEquals(10810, LinuxTunController.socksPortOf(inTcp))
    }

    // The words hev reads, one per lane: anything but 'udp' is its FWD UDP.
    @Test
    fun eachLaneIsTheWordHevReads() {
        assertEquals("udp", LinuxTunController.Udp.Associate.word)
        assertEquals("tcp", LinuxTunController.Udp.InTcp.word)
    }

    @Test
    fun anOldLinuxCannotMarkTheAppsOwnPackets() {
        val mounts = "cgroup2 /sys/fs/cgroup cgroup2 rw 0 0\n"
        val group = "0::/user.slice/app.scope\n"
        fun can(release: String, of: String = mounts, own: String = group) =
            LinuxTunController.canMarkOwnPackets(release, of, own)
        assertEquals(true, can("5.13.0-52-generic"))
        assertEquals(true, can("6.12.0-116.el10.x86_64"))
        assertEquals(false, can("5.12.19"))
        assertEquals(false, can("4.19.0"))
        assertEquals(false, can("6.1.0", of = "cgroup /sys/fs/cgroup/memory cgroup rw 0 0\n"))
        assertEquals(false, can("6.1.0", own = "4:memory:/user.slice\n"))
    }
}
