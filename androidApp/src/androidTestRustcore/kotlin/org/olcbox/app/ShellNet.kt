package org.olcbox.app

import android.net.Network
import android.os.ParcelFileDescriptor
import java.io.FileDescriptor
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.nio.charset.StandardCharsets

/**
 * A client the shell runs, so that its traffic is the shell's (uid 2000): the
 * one uid besides this app's that the end-to-end tests can send through the
 * tun or keep out of it with the app lists. It is started with app_process,
 * from the test APK as it is installed, on every API level the app supports
 * (toybox has no `nc` on Android 6 and 7, and the instrumentation's two-way
 * shell needs Android 12):
 *
 *     app_process -Djava.class.path=<test apk>:<app apk> /system/bin org.olcbox.app.ShellNet <mode> ...
 *
 *   fetch <host> <port> <path> <timeout ms> <tries> <needle>
 *       an HTTP/1.0 GET, tried until an answer holds <needle> or <tries> ran out;
 *       one line per try, then `RESULT found` (exit 0) or `RESULT missing` (exit 1)
 *   load <host> <port> <path> <timeout ms> <count>
 *       <count> GETs one after another; `RESULT ok=<n> fail=<n> bytes=<n>`, exit 0
 *       when every one was answered
 *   udp <host> <port> <payload> <timeout ms>
 *       one datagram out, one back; `UDP ok <answer>` (exit 0) or `UDP fail ...`
 *   bound <way> <tcp|udp> <host> <port> <needle> <timeout ms>
 *       the same, from a socket tied to the VPN first; <way> is `device`
 *       (SO_BINDTODEVICE tun0), `address` (bind to tun0's address) or
 *       `network:<handle>` (Network.bindSocket), or `none` for a plain socket.
 *       One line: `RESULT THROUGH` (the answer held <needle>), `RESULT STOPPED`
 *       (the system refused to tie the socket), `RESULT SILENT` (tied, sent, no
 *       answer) or `RESULT UNAVAILABLE` (this helper could not try). A udp
 *       <needle> is what is sent.
 *
 *   batch <file> <timeout ms>
 *       the questions of one moment of scripts/rust-core-android-leak.sh, all at
 *       once. One line of <file> each: `<id> tcp|udp <host> <port> <hex>`, the
 *       bytes sent as they are; `<id> lookup <name>`, asked of the system's
 *       resolver; `<id> http <name> <address if the name has none>`. One line of
 *       output for each socket: `<id> FLOW <proto> <source> <port> <address>
 *       <port> <1 if it left> <error or ->`, and `<id> DONE` for a lookup.
 *
 * Written against the Java library and a few framework classes that need no
 * application: a process started this way has no application around it, and the Kotlin library is only on the class path
 * because the app's APK is.
 */
object ShellNet {
    private const val KEEP = 65_536

    @JvmStatic
    fun main(args: Array<String>?) {
        if (args == null || args.size < 1) {
            usage()
            return
        }
        val mode = args[0]
        var code = 2
        if ("fetch".equals(mode) && args.size >= 7) {
            code = fetch(args[1], Integer.parseInt(args[2]), args[3], Integer.parseInt(args[4]), Integer.parseInt(args[5]), args[6])
        } else if ("load".equals(mode) && args.size >= 6) {
            code = load(args[1], Integer.parseInt(args[2]), args[3], Integer.parseInt(args[4]), Integer.parseInt(args[5]))
        } else if ("udp".equals(mode) && args.size >= 5) {
            code = udp(args[1], Integer.parseInt(args[2]), args[3], Integer.parseInt(args[4]))
        } else if ("batch".equals(mode) && args.size >= 3) {
            code = batch(args[1], Integer.parseInt(args[2]))
        } else if ("bound".equals(mode) && args.size >= 7) {
            code = bound(args[1], args[2], args[3], Integer.parseInt(args[4]), args[5], Integer.parseInt(args[6]))
        } else {
            usage()
            return
        }
        System.out.flush()
        System.exit(code)
    }

    private fun usage() {
        System.err.println("usage: ShellNet fetch <host> <port> <path> <timeout ms> <tries> <needle>")
        System.err.println("       ShellNet load <host> <port> <path> <timeout ms> <count>")
        System.err.println("       ShellNet udp <host> <port> <payload> <timeout ms>")
        System.err.println("       ShellNet batch <file> <timeout ms>")
        System.err.println("       ShellNet bound <way> <tcp|udp> <host> <port> <needle> <timeout ms>")
        System.exit(2)
    }

    private fun batch(path: String, timeoutMs: Int): Int {
        val lines = java.io.File(path).readLines().filter { it.isNotBlank() }
        val threads = lines.map { line ->
            val part = line.split(' ')
            Thread {
                when (part[1]) {
                    "lookup" -> {
                        runCatching { InetAddress.getAllByName(part[2]) }
                        say("${part[0]} DONE")
                    }
                    "http" -> {
                        val found = runCatching { InetAddress.getAllByName(part[2]).firstOrNull { it is Inet4Address } }.getOrNull()
                        val request = "GET / HTTP/1.1\r\nHost: ${part[2]}\r\nConnection: close\r\n\r\n"
                        ask(part[0], "tcp", found?.hostAddress ?: part[3], 80, request.toByteArray(), timeoutMs)
                    }
                    else -> ask(part[0], part[1], part[2], part[3].toInt(), unhex(part[4]), timeoutMs)
                }
            }.apply { isDaemon = true; start() }
        }
        val until = System.currentTimeMillis() + 4L * timeoutMs
        threads.forEach { it.join(maxOf(1L, until - System.currentTimeMillis())) }
        return 0
    }

    @Synchronized
    private fun say(line: String) = println(line)

    private fun unhex(text: String): ByteArray =
        ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    /** One socket of a question: what it was sent from and to, and whether the bytes left. */
    private fun ask(id: String, protocol: String, host: String, port: Int, bytes: ByteArray, timeoutMs: Int) {
        var source = "-"
        var sourcePort = 0
        var sent = false
        var error = "-"
        try {
            val to = InetSocketAddress(InetAddress.getByName(host), port)
            if (protocol == "udp") {
                DatagramSocket().use { socket ->
                    socket.connect(to)
                    source = socket.localAddress.hostAddress ?: "-"
                    sourcePort = socket.localPort
                    // Three times: one datagram may be lost on the way.
                    repeat(3) {
                        socket.send(DatagramPacket(bytes, bytes.size))
                        sent = true
                        Thread.sleep(150)
                    }
                }
            } else {
                Socket().use { socket ->
                    socket.bind(InetSocketAddress(0))
                    sourcePort = socket.localPort
                    socket.soTimeout = timeoutMs
                    // A SYN that left and was never answered is a leak too.
                    sent = true
                    socket.connect(to, timeoutMs)
                    source = socket.localAddress.hostAddress ?: "-"
                    socket.getOutputStream().write(bytes)
                    val input = socket.getInputStream()
                    val buffer = ByteArray(4096)
                    while (input.read(buffer) >= 0) Unit
                }
            }
        } catch (e: Exception) {
            error = e.toString().replace(Regex("\\s+"), "_")
            if (error.contains("ENETUNREACH") || error.contains("EPERM")) sent = false
        }
        say("$id FLOW $protocol $source $sourcePort $host $port ${if (sent) 1 else 0} $error")
    }

    private fun bound(way: String, protocol: String, host: String, port: Int, needle: String, timeoutMs: Int): Int {
        var tcp: Socket? = null
        var udp: DatagramSocket? = null
        try {
            val address = if (way == "address") {
                NetworkInterface.getByName("tun0")?.inetAddresses?.toList()?.firstOrNull { it is Inet4Address }
                    ?: return said("UNAVAILABLE", "tun0 has no address to be seen")
            } else {
                null
            }
            try {
                if (protocol == "tcp") {
                    tcp = Socket()
                    // Makes the descriptor exist, for the options below.
                    tcp.reuseAddress = false
                    if (address != null) tcp.bind(InetSocketAddress(address, 0))
                } else {
                    udp = if (address != null) DatagramSocket(InetSocketAddress(address, 0)) else DatagramSocket()
                }
                if (way == "device") {
                    val fd = if (tcp != null) ParcelFileDescriptor.fromSocket(tcp) else ParcelFileDescriptor.fromDatagramSocket(udp)
                    fd.use { bindToDevice(it.fileDescriptor, "tun0") }
                } else if (way.startsWith("network:")) {
                    val network = Network.fromNetworkHandle(way.substringAfter(':').toLong())
                    if (tcp != null) network.bindSocket(tcp) else network.bindSocket(udp!!)
                }
            } catch (e: NoSuchMethodException) {
                return said("UNAVAILABLE", e.toString())
            } catch (e: Exception) {
                return said("STOPPED", (e.cause ?: e).toString())
            }
            return try {
                val answer = ByteArray(2048)
                var size = 0
                if (tcp != null) {
                    tcp.soTimeout = timeoutMs
                    tcp.connect(InetSocketAddress(host, port), timeoutMs)
                    tcp.getOutputStream().write("GET /$needle HTTP/1.0\r\nHost: $host\r\n\r\n".toByteArray())
                    val input = tcp.getInputStream()
                    while (size < answer.size) {
                        val n = input.read(answer, size, answer.size - size)
                        if (n < 0) break
                        size += n
                    }
                } else {
                    udp!!.soTimeout = timeoutMs
                    val out = needle.toByteArray()
                    udp.send(DatagramPacket(out, out.size, InetAddress.getByName(host), port))
                    val back = DatagramPacket(answer, answer.size)
                    udp.receive(back)
                    size = back.length
                }
                if (indexOf(answer, size, needle.toByteArray()) >= 0) {
                    said("THROUGH", printable(answer, size, 80))
                } else {
                    said("SILENT", "an answer without the needle: " + printable(answer, size, 80))
                }
            } catch (e: Exception) {
                said("SILENT", e.toString())
            }
        } finally {
            tcp?.close()
            udp?.close()
        }
    }

    private fun said(outcome: String, detail: String): Int {
        println("RESULT $outcome $detail")
        return 0
    }

    /** SO_BINDTODEVICE has no public call; a process started by app_process may use the hidden one. */
    private fun bindToDevice(fd: FileDescriptor, device: String) {
        val types = arrayOf(FileDescriptor::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
        Class.forName("android.system.Os")
            .getDeclaredMethod("setsockoptIfreq", *types)
            .apply { isAccessible = true }
            .invoke(null, fd, 1 /* SOL_SOCKET */, 25 /* SO_BINDTODEVICE */, device)
    }

    private fun fetch(host: String, port: Int, path: String, timeoutMs: Int, tries: Int, needle: String): Int {
        val wanted = needle.toByteArray(StandardCharsets.UTF_8)
        var i = 1
        while (i <= tries) {
            val got = get(host, port, path, timeoutMs)
            val found = got.error == null && indexOf(got.head, got.headSize, wanted) >= 0
            if (got.error != null) {
                System.out.println("FETCH " + i + " fail ms=" + got.millis + " " + got.error)
            } else {
                System.out.println("FETCH " + i + " ok ms=" + got.millis + " bytes=" + got.bytes + " found=" + (if (found) 1 else 0) + " head=" + printable(got.head, got.headSize, 64))
            }
            if (found) {
                System.out.println("RESULT found")
                return 0
            }
            i++
            if (i <= tries) Thread.sleep(1_000)
        }
        System.out.println("RESULT missing")
        return 1
    }

    private fun load(host: String, port: Int, path: String, timeoutMs: Int, count: Int): Int {
        var ok = 0
        var failed = 0
        var bytes = 0L
        var i = 1
        while (i <= count) {
            val got = get(host, port, path, timeoutMs)
            if (got.error == null && got.bytes > 0) {
                ok++
                bytes += got.bytes
            } else {
                failed++
                System.out.println("LOAD " + i + " fail ms=" + got.millis + " " + got.error)
            }
            i++
        }
        System.out.println("RESULT ok=" + ok + " fail=" + failed + " bytes=" + bytes)
        return if (failed == 0) 0 else 1
    }

    private fun udp(host: String, port: Int, payload: String, timeoutMs: Int): Int {
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket()
            socket.soTimeout = timeoutMs
            val out = payload.toByteArray(StandardCharsets.UTF_8)
            socket.send(DatagramPacket(out, out.size, InetAddress.getByName(host), port))
            val buf = ByteArray(2048)
            val back = DatagramPacket(buf, buf.size)
            socket.receive(back)
            System.out.println("UDP ok " + printable(buf, back.length, 256))
            return 0
        } catch (e: Exception) {
            System.out.println("UDP fail " + e.toString())
            return 1
        } finally {
            if (socket != null) socket.close()
        }
    }

    private class Answer(val bytes: Long, val head: ByteArray, val headSize: Int, val millis: Long, val error: String?)

    /** One GET; the first [KEEP] bytes of the answer are kept for the needle. */
    private fun get(host: String, port: Int, path: String, timeoutMs: Int): Answer {
        val started = System.currentTimeMillis()
        val head = ByteArray(KEEP)
        var kept = 0
        var total = 0L
        var socket: Socket? = null
        try {
            socket = Socket()
            socket.soTimeout = timeoutMs
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            val request = "GET " + path + " HTTP/1.0\r\nHost: " + host + "\r\nConnection: close\r\n\r\n"
            val out = socket.getOutputStream()
            out.write(request.toByteArray(StandardCharsets.UTF_8))
            out.flush()
            val input = socket.getInputStream()
            val buf = ByteArray(16_384)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                var j = 0
                while (j < n && kept < KEEP) {
                    head[kept] = buf[j]
                    kept++
                    j++
                }
                total += n
            }
            return Answer(total, head, kept, System.currentTimeMillis() - started, if (total == 0L) "empty answer" else null)
        } catch (e: Exception) {
            return Answer(total, head, kept, System.currentTimeMillis() - started, e.toString())
        } finally {
            if (socket != null) {
                try {
                    socket.close()
                } catch (e: Exception) {
                    // nothing to do with a socket that will not close
                }
            }
        }
    }

    private fun indexOf(hay: ByteArray, size: Int, needle: ByteArray): Int {
        if (needle.size == 0) return 0
        var i = 0
        while (i + needle.size <= size) {
            var j = 0
            while (j < needle.size && hay[i + j] == needle[j]) j++
            if (j == needle.size) return i
            i++
        }
        return -1
    }

    /** At most [max] bytes as ASCII, a dot for anything else, so one answer stays one line. */
    private fun printable(bytes: ByteArray, size: Int, max: Int): String {
        val sb = StringBuilder()
        var i = 0
        while (i < size && i < max) {
            val c = bytes[i].toInt() and 0xff
            sb.append(if (c in 0x20..0x7e) c.toChar() else '.')
            i++
        }
        return sb.toString()
    }
}
