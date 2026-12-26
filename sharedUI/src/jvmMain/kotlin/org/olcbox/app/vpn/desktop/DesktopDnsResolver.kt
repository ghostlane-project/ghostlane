package org.olcbox.app.vpn.desktop

import org.olcbox.app.desktop.DesktopOs
import org.olcbox.app.desktop.DesktopPaths
import org.olcbox.app.net.UpstreamDns
import java.net.Inet6Address
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.Hashtable
import java.util.concurrent.TimeUnit
import javax.naming.Context
import javax.naming.directory.InitialDirContext

internal object DesktopDnsResolver {
    /**
     * The engine's resolver list (`net.dns`). Linux: the default interface's
     * server. macOS and Windows: the system's servers. Behind them the public
     * operators everywhere ([UpstreamDns.list], Android's list), so a network
     * that answers only its own resolver is not first met with their silence.
     */
    fun current(): String {
        return when (DesktopPaths.os) {
            DesktopOs.Linux -> linuxEngineServers(currentLinuxDnsServer())
            DesktopOs.MacOS,
            DesktopOs.Windows -> UpstreamDns.list(systemServers())
            DesktopOs.Other -> UpstreamDns.PUBLIC_OPERATORS
        }
    }

    /**
     * [server], a loopback stub included when the machine names nothing else,
     * and the public operators behind it.
     */
    internal fun linuxEngineServers(server: String?): String =
        listOfNotNull(server, UpstreamDns.PUBLIC_OPERATORS).joinToString(",")

    /**
     * The machine's own resolvers, for a session to read before its tun comes
     * up and to keep: what a core started beside the tun later asks for its
     * server's name ([linuxDirectDnsServers] on Linux, [systemServers]
     * elsewhere).
     *
     * Before the tun, because afterwards the system's list is the tun's as
     * well. On Windows it is read by adapter (`Get-DnsClientServerAddress`)
     * and the tunnel's adapters are left out by their names, not by an
     * address: the tunnel's resolver (1.1.1.1) is an address a machine may
     * also really use, and a read after the tun is up (a location change
     * inside the session) is then as good as one before it. Read again each
     * time, not kept: a machine that moved networks has other resolvers. Only
     * when PowerShell cannot be read is the JDK's list used, with the
     * addresses of sing-box's tun networks dropped.
     */
    fun ownServers(): List<String> = when (DesktopPaths.os) {
        DesktopOs.Linux -> linuxDirectDnsServers()
        DesktopOs.MacOS -> withoutTunResolvers(systemServers())
        DesktopOs.Windows -> WindowsTunController.physicalDnsServersNow() ?: withoutTunResolvers(systemServers())
        DesktopOs.Other -> emptyList()
    }

    /**
     * [current] for an engine started while a tun is up, from [own], the
     * servers [ownServers] read before it came up. Linux asks the default
     * interface for its server, which the tun does not change, so there the
     * answer is the same as ever.
     */
    fun engineServers(own: List<String>): String = when (DesktopPaths.os) {
        DesktopOs.MacOS,
        DesktopOs.Windows -> UpstreamDns.list(own)
        DesktopOs.Linux,
        DesktopOs.Other -> current()
    }

    /**
     * [servers] without the addresses inside the desktop tun's own networks,
     * where sing-box puts the resolver it gives the tun's adapter. Asked from
     * outside the tun, nobody answers there.
     */
    internal fun withoutTunResolvers(servers: List<String>): List<String> =
        servers.filterNot { server -> TUN_NETWORKS.any { inNetwork(server.substringBefore('%'), it) } }

    private fun inNetwork(address: String, cidr: String): Boolean = runCatching {
        val network = InetAddress.getByName(cidr.substringBefore('/')).address
        val candidate = InetAddress.getByName(address).address
        val bits = cidr.substringAfter('/').toInt()
        candidate.size == network.size && (0 until bits).all { bit ->
            val mask = 0x80 shr (bit % 8)
            (candidate[bit / 8].toInt() and mask) == (network[bit / 8].toInt() and mask)
        }
    }.getOrDefault(false)

    /**
     * The system's DNS servers as the JDK's own DNS provider reads them: on
     * Windows the servers of the adapters that are up (IP Helper), on macOS
     * `/etc/resolv.conf`, which configd writes from the primary resolver. The
     * provider reports them in its context's provider URL. No subprocess and no
     * localized output. Empty on any failure, a runtime without `jdk.naming.dns`
     * included, which leaves the public operators alone.
     */
    internal fun systemServers(): List<String> = runCatching {
        val environment = Hashtable<String, String>().apply {
            put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.dns.DnsContextFactory")
        }
        val context = InitialDirContext(environment)
        try {
            context.environment[Context.PROVIDER_URL] as? String
        } finally {
            context.close()
        }
    }.getOrNull()?.let(::providerUrlServers).orEmpty()

    /**
     * The addresses in a DNS provider URL list, `dns://192.168.1.1 dns://[fe80::1%en0]:53`,
     * in its order. A port is dropped (the engine asks port 53), and so is Windows'
     * `fec0::/10` placeholder on an adapter with no IPv6 server of its own.
     */
    internal fun providerUrlServers(url: String): List<String> =
        url.split(' ', '\t', ',')
            .map { it.trim().removePrefix("dns://").substringBefore('/') }
            .mapNotNull { authority ->
                val host = if (authority.startsWith('[')) {
                    authority.substringAfter('[').substringBefore(']')
                } else if (authority.count { it == ':' } == 1) {
                    authority.substringBefore(':')
                } else {
                    authority
                }
                ipLiteralOrNull(host)
            }
            .filterNot(::isSiteLocalIpv6)
            .distinct()

    private fun currentLinuxDnsServer(): String? {
        val (resolvectlOutput, nmcliOutput, resolvConf) = linuxDnsSources()
        return selectLinuxDnsServer(
            resolvectlOutput = resolvectlOutput,
            nmcliOutput = nmcliOutput,
            resolvConf = resolvConf
        )
    }

    /**
     * The interface the Linux machine's default route leaves by, the tun's own
     * aside. A core beside the tun is bound to it: see
     * `DesktopVpnManager.startDesktopCore`.
     */
    fun linuxDefaultInterface(): String? =
        defaultRouteInterface(runCommand(listOf("ip", "route", "show", "default")).orEmpty())

    /**
     * The Linux machine's own resolvers, as addresses, loopback aside. While
     * the tun is up the system's resolver answers with hev's fake addresses,
     * so a core beside the tun asks these, through the interface it is bound
     * to. Empty when none is found, which leaves the public fallback.
     */
    fun linuxDirectDnsServers(): List<String> {
        val (resolvectlOutput, nmcliOutput, resolvConf) = linuxDnsSources()
        return linuxDnsServers(resolvectlOutput, nmcliOutput, resolvConf)
    }

    /** What the machine says about its resolvers: resolved and NetworkManager for the default interface, and resolv.conf. */
    private fun linuxDnsSources(): Triple<String, String, String> {
        val interfaceName = linuxDefaultInterface()

        val resolvectlOutput = if (interfaceName != null) {
            runCommand(listOf("resolvectl", "dns", interfaceName))
        } else {
            runCommand(listOf("resolvectl", "dns"))
        }
        val nmcliOutput = interfaceName?.let {
            runCommand(listOf("nmcli", "-g", "IP4.DNS,IP6.DNS", "device", "show", it))
        }
        val resolvConf = runCatching {
            Files.readString(Path.of("/etc/resolv.conf"))
        }.getOrDefault("")

        return Triple(resolvectlOutput.orEmpty(), nmcliOutput.orEmpty(), resolvConf)
    }

    private fun runCommand(command: List<String>): String? {
        return runCatching {
            val process = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return@runCatching null
            }
            if (process.exitValue() != 0) return@runCatching null
            process.inputStream.bufferedReader().use { it.readText() }
        }.getOrNull()
    }

    internal fun defaultRouteInterface(output: String): String? {
        return output.lineSequence()
            .filter { it.trimStart().startsWith("default ") }
            .mapNotNull { line ->
                DEFAULT_ROUTE_DEVICE.find(line)?.groupValues?.getOrNull(1)
            }
            .firstOrNull { it !in LinuxTunController.TUN_NAMES }
    }

    internal fun selectLinuxDnsServer(
        resolvectlOutput: String,
        nmcliOutput: String,
        resolvConf: String
    ): String? {
        val candidates = linuxDnsCandidates(resolvectlOutput, nmcliOutput, resolvConf)

        val selected = candidates.firstOrNull { !isLoopback(it) }
            ?: candidates.firstOrNull()
            ?: return null
        return dnsEndpoint(selected)
    }

    /** Every resolver the three sources name except the loopback stub, in their order. */
    internal fun linuxDnsServers(
        resolvectlOutput: String,
        nmcliOutput: String,
        resolvConf: String
    ): List<String> = linuxDnsCandidates(resolvectlOutput, nmcliOutput, resolvConf).filterNot(::isLoopback)

    private fun linuxDnsCandidates(
        resolvectlOutput: String,
        nmcliOutput: String,
        resolvConf: String
    ): List<String> = buildList {
        addAll(ipAddresses(resolvectlOutput))
        addAll(ipAddresses(nmcliOutput))
        addAll(resolvConfNameservers(resolvConf))
    }.distinct()

    private fun ipAddresses(output: String): List<String> {
        return output.lineSequence()
            .flatMap { it.splitToSequence(Regex("\\s+")) }
            .mapNotNull(::ipLiteralOrNull)
            .toList()
    }

    private fun resolvConfNameservers(content: String): List<String> {
        return content.lineSequence()
            .map { it.substringBefore('#').trim() }
            .filter { it.startsWith("nameserver ") }
            .mapNotNull { line -> ipLiteralOrNull(line.substringAfter("nameserver ").trim()) }
            .toList()
    }

    private fun ipLiteralOrNull(token: String): String? {
        val candidate = token
            .trim()
            .trim(',', ';')
            .substringBefore('#')
        if (candidate.isEmpty() || ('.' !in candidate && ':' !in candidate)) return null

        val addressWithoutZone = candidate.substringBefore('%')
        val parsed = runCatching { InetAddress.getByName(addressWithoutZone) }.getOrNull()
            ?: return null
        if (':' in candidate && parsed.hostAddress?.contains(':') != true) return null
        if ('.' in candidate && ':' !in candidate && parsed.hostAddress?.contains('.') != true) return null
        return candidate
    }

    private fun isSiteLocalIpv6(address: String): Boolean = runCatching {
        val parsed = InetAddress.getByName(address.substringBefore('%'))
        parsed is Inet6Address && parsed.isSiteLocalAddress
    }.getOrDefault(false)

    private fun isLoopback(address: String): Boolean {
        return runCatching {
            InetAddress.getByName(address.substringBefore('%')).isLoopbackAddress
        }.getOrDefault(false)
    }

    private fun dnsEndpoint(address: String): String {
        return if (':' in address) "[$address]:53" else "$address:53"
    }

    private val DEFAULT_ROUTE_DEVICE = Regex("(?:^|\\s)dev\\s+(\\S+)")
    private val TUN_NETWORKS = listOf(DesktopTunNames.ADDRESS, DesktopTunNames.ADDRESS6)
    private const val COMMAND_TIMEOUT_SECONDS = 2L
}
