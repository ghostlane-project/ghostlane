package org.olcbox.app.vpn.desktop

import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * What the Linux tunnel hands to root: one fixed program, passed inline, that
 * runs only files it has copied into a directory of root's own and checked
 * against a hash it was given.
 */
class LinuxRootTest {
    private val perUser = "/home/someone/.olcbox"

    @Test
    fun theCommandIsOneFixedShellProgramWithTheValuesAsArguments() {
        val command = LinuxRoot.hev("$perUser/bin/hev", "ab".repeat(32), "UP", "DOWN", "GONE", "STOP")
        assertEquals(listOf("/bin/sh", "-c", LinuxRoot.PROGRAM), command.take(3))
        // the program is the same text whatever the values are
        val other = LinuxRoot.hev("/elsewhere/hev", "cd".repeat(32), "U", "D", "G", "S")
        assertEquals(command[2], other[2])
        assertEquals(LinuxRoot.cleanup("S", LinuxRoot.Then.Keep)[2], command[2])
        assertEquals(LinuxRoot.engine("/x/engine", "ef".repeat(32), listOf("run"))[2], command[2])
        // and the person's paths are arguments, which the program only reads
        assertTrue(perUser in command.drop(3).joinToString(" "))
        assertFalse(perUser in command[2])
    }

    @Test
    fun theProgramExecutesNothingFromAPersonalDirectory() {
        val program = LinuxRoot.PROGRAM
        assertFalse("/home" in program || ".olcbox" in program || "\$HOME" in program || "~" in program)
        // (`exec 3<&0` only keeps a pipe aside and runs nothing)
        val execs = program.lines().map { it.trim() }.filter { it.startsWith("exec ") && it != "exec 3<&0" }
        assertTrue(execs.isNotEmpty())
        // everything it runs is a file in its own directory, hev included
        assertTrue(execs.all { it.startsWith("exec \"\$d/") }, "$execs")
        assertTrue("\"\$d/hev\" \"\$d/linux-tun.yml\" < /dev/null" in program)
        // nothing is sourced, and no script is read from where it was given
        assertTrue(program.lines().none { it.trim().startsWith(". ") || it.trim().startsWith("source ") })
        // the directory is root's, under /run, and nobody else's
        assertTrue(LinuxRoot.RUN_DIR.startsWith("/run/"))
        assertTrue("chmod 700" in program && "chown 0:0" in program)
    }

    @Test
    fun theProgramChecksTheCopyAgainstTheHashItWasGivenAndRefusesOtherwise() {
        val program = LinuxRoot.PROGRAM
        assertTrue("sha256sum" in program)
        // the hash is taken from the copy in root's directory, after the copy is made
        assertTrue(program.indexOf("cat -- \"\$2\" > \"\$d/\$1\"") in 0 until program.indexOf("sha256sum"))
        assertTrue("refuse" in program && "rm -f -- \"\$d/\$1\"; refuse" in program)
    }

    @Test
    fun hevsScriptsAreWhereRootPutsThemAndNotInTheUsersDirectory() {
        val config = LinuxTunController.configContent(
            postUpScript = LinuxRoot.UP_SCRIPT,
            preDownScript = LinuxRoot.DOWN_SCRIPT
        )
        assertTrue("post-up-script: ${LinuxRoot.UP_SCRIPT}" in config)
        assertTrue("pre-down-script: ${LinuxRoot.DOWN_SCRIPT}" in config)
        // hev keeps 63 bytes of a script's path
        assertTrue(LinuxRoot.UP_SCRIPT.length < 64 && LinuxRoot.DOWN_SCRIPT.length < 64)
        assertTrue(LinuxRoot.RP_FILTER_STATE.startsWith(LinuxRoot.RUN_DIR))
    }

    @Test
    fun hevsPreDownTakesRootsDirectoryAwayAtTheEndOfAnOrderlyStop() {
        val withDir = LinuxTunController.downScriptContent(LinuxRoot.RP_FILTER_STATE, endsRunDir = LinuxRoot.RUN_DIR)
        assertTrue(withDir.endsWith("rm -rf -- '${LinuxRoot.RUN_DIR}'\nfi"), withDir.takeLast(120))
        // only when hev runs it (it is given arguments); the app's own cleanup runs it with none
        assertTrue("if [ \"\$#\" -gt 0 ]; then" in withDir)
        val withSwitch = LinuxTunController.downScriptContent(
            LinuxRoot.RP_FILTER_STATE, stopAskedPath = "/home/a/.olcbox/stop", endsRunDir = LinuxRoot.RUN_DIR
        )
        assertTrue(withSwitch.endsWith("rm -rf -- '${LinuxRoot.RUN_DIR}'\nfi"))
        // without it the script is what it was
        assertFalse("rm -rf" in LinuxTunController.downScriptContent(LinuxRoot.RP_FILTER_STATE))
    }

    @Test
    fun theBundledHashIsOfTheResourceAndNotOfAnyFile() {
        assertEquals(null, LinuxRoot.bundledSha256("native/no-such-resource-in-this-build"))
        val known = LinuxRoot.bundledSha256("org/olcbox/app/vpn/desktop/LinuxRootTest.class")
        assertTrue(known != null && Regex("[0-9a-f]{64}").matches(known), "$known")
    }

    // ---- the program, run ----------------------------------------------------------

    private fun linux() = assumeTrue(System.getProperty("os.name").lowercase().contains("linux"))

    /** The program with its directory in a temporary one, and root's ownership asked of the caller's uid. */
    internal fun testProgram(dir: Path): String {
        val changed = LinuxRoot.PROGRAM
            .replace("d=${LinuxRoot.RUN_DIR}", "d=$dir")
            .replace("chown 0:0 -- \"\$d\"", ":")
            .replace("= 0 ] ||", "= \"\$(id -u)\" ] ||")
        assertNotEquals(LinuxRoot.PROGRAM, changed)
        assertTrue("d=$dir" in changed && "chown" !in changed.replace("chown 0:0", "") && "\$(id -u)" in changed)
        return changed
    }

    private class Ran(val code: Int, val out: String)

    private fun run(program: String, stdin: String, vararg args: String): Ran {
        val process = ProcessBuilder(listOf("/bin/sh", "-c", program, "ghostlane-root") + args)
            .redirectErrorStream(true)
            .start()
        process.outputStream.use { it.write(stdin.toByteArray()) }
        val out = process.inputStream.bufferedReader().readText()
        assertTrue(process.waitFor(30, TimeUnit.SECONDS))
        return Ran(process.exitValue(), out)
    }

    private fun scratch(): Path = Files.createTempDirectory("linux-root-test")

    private fun fakeHev(parent: Path): Pair<Path, String> {
        val file = parent.resolve("hev")
        Files.writeString(file, "#!/bin/sh\necho \"hev ran with \$1\"\n")
        return file to sha256(file)
    }

    private fun sha256(file: Path): String {
        return java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))
            .joinToString("") { "%02x".format(it) }
    }

    private fun config(text: String) = "$text\n${LinuxRoot.CONFIG_END}\n"

    private fun said(out: String) = out.lines().filter { it.isNotBlank() && it != LinuxRoot.ROOT && it != LinuxRoot.READY }

    @Test
    fun aCopyWithTheGivenHashIsRunFromRootsDirectoryWithItsScriptsAndConfig() {
        linux()
        val work = scratch()
        val dir = work.resolve("root")
        val seen = work.resolve("seen")
        val hev = work.resolve("hev")
        // What it finds beside it, taken while it runs: the directory goes afterwards.
        Files.writeString(
            hev,
            "#!/bin/sh\necho \"hev ran with \$1\"\nmkdir $seen\ncp -p $dir/* $seen/\nstat -c '%a' $dir > $seen/mode\n"
        )
        val ran = run(
            testProgram(dir), config("tunnel:\n  name: x"),
            "hev", hev.toString(), sha256(hev), "#!/bin/sh\necho up", "#!/bin/sh\necho down", "echo gone", "echo stop"
        )
        assertEquals(0, ran.code, ran.out)
        assertTrue("hev ran with $dir/linux-tun.yml" in ran.out, ran.out)
        // root says who it is first, and that the wait is over before hev starts
        assertEquals(LinuxRoot.ROOT, ran.out.lines().first())
        assertTrue(ran.out.indexOf(LinuxRoot.READY) in 0 until ran.out.indexOf("hev ran"), ran.out)
        assertEquals("tunnel:\n  name: x\n", Files.readString(seen.resolve("linux-tun.yml")))
        assertEquals("#!/bin/sh\necho up\n", Files.readString(seen.resolve("linux-tun-up.sh")))
        assertEquals("#!/bin/sh\necho down\n", Files.readString(seen.resolve("linux-tun-down.sh")))
        assertEquals("700", Files.readString(seen.resolve("mode")).trim())
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(seen.resolve("hev"))))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(seen.resolve("linux-tun.yml"))))
    }

    /** A hev that stops as the real one does, on SIGINT, and says so; python, for a shell cannot catch what it was started ignoring. */
    private fun waitingHev(work: Path): Path {
        val hev = work.resolve("waiting-hev")
        Files.writeString(
            hev,
            "#!/usr/bin/env python3\nimport os, signal, time\n" +
                // not print: the signal can come while the line below is still being printed, which Python refuses
                "def stop(*a):\n    os.write(1, b'hev stopped on SIGINT\\n')\n    os._exit(0)\n" +
                "signal.signal(signal.SIGINT, stop)\nprint('hev up', flush=True)\n" +
                "while True:\n    time.sleep(0.05)\n"
        )
        return hev
    }

    private fun supervised(work: Path, dir: Path, hev: Path): Process {
        val process = ProcessBuilder(
            "/bin/sh", "-c", testProgram(dir), "ghostlane-root", "hev", hev.toString(), sha256(hev),
            "UP", "DOWN", "echo ran gone", "echo ran stop"
        ).redirectErrorStream(true).start()
        process.outputStream.write(config("c").toByteArray())
        process.outputStream.flush()
        return process
    }

    private fun upAndSaid(process: Process): java.io.BufferedReader {
        val reader = process.inputStream.bufferedReader()
        while (true) if (reader.readLine().also { assertTrue(it != null, "hev never started") } == "hev up") return reader
    }

    private fun finish(process: Process, reader: java.io.BufferedReader): List<String> {
        val rest = reader.readText()
        assertTrue(process.waitFor(30, TimeUnit.SECONDS))
        return said(rest)
    }

    @Test
    fun toldToStopItEndsHevAndRunsTheStopScriptWithNoSecondStart() {
        linux()
        val work = scratch()
        val dir = work.resolve("root")
        val process = supervised(work, dir, waitingHev(work))
        val reader = upAndSaid(process)
        process.outputStream.write("${LinuxRoot.STOP_WORD}\n".toByteArray())
        process.outputStream.close()
        assertEquals(listOf("hev stopped on SIGINT", "ran stop"), finish(process, reader))
        assertFalse(Files.exists(dir))
    }

    // The app is gone: nothing was said, the pipe just closed.
    @Test
    fun itsInputClosingTakesTheTunnelDownByTheScriptThatRespectsTheBlock() {
        linux()
        val work = scratch()
        val dir = work.resolve("root")
        val process = supervised(work, dir, waitingHev(work))
        val reader = upAndSaid(process)
        process.outputStream.close()
        assertEquals(listOf("hev stopped on SIGINT", "ran gone"), finish(process, reader))
    }

    @Test
    fun aHevThatEndsByItselfIsFollowedByTheSameAndTheAppNeedNotAsk() {
        linux()
        val work = scratch()
        val dir = work.resolve("root")
        val hev = work.resolve("dying-hev")
        Files.writeString(hev, "#!/bin/sh\necho 'hev up'\nexit 7\n")
        val process = supervised(work, dir, hev)
        val reader = upAndSaid(process)
        assertEquals(listOf("ran gone"), finish(process, reader))
        assertEquals(7, process.exitValue(), "hev's own answer is the program's")
    }

    // A block that is kept has the machine's own rp_filter values to put back later.
    @Test
    fun theDirectoryStaysWhileItHoldsWhatABlockWillNeed() {
        linux()
        val work = scratch()
        val dir = work.resolve("root")
        val hev = work.resolve("dying-hev")
        Files.writeString(hev, "#!/bin/sh\necho x=1 > $dir/linux-rp-filter.state\n")
        val ran = run(testProgram(dir), config("c"), "hev", hev.toString(), sha256(hev), "UP", "DOWN", "true", "true")
        assertEquals(0, ran.code, ran.out)
        assertTrue(Files.exists(dir.resolve("linux-rp-filter.state")))
    }

    // A start given up while the password was asked for: the pipe closed before the config was whole.
    @Test
    fun aConfigThatDidNotArriveWholeStartsNothing() {
        linux()
        val work = scratch()
        val dir = work.resolve("root")
        val (source, hash) = fakeHev(work)
        val ran = run(testProgram(dir), "half a config\n", "hev", source.toString(), hash, "UP", "DOWN", "G", "S")
        assertNotEquals(0, ran.code)
        assertTrue("hev ran" !in ran.out && LinuxRoot.READY !in ran.out, ran.out)
        // Left behind, it would make the stop ask for the password once more.
        assertFalse(Files.exists(dir))
        // One that was there before is another program's, or a kept block's.
        Files.createDirectories(dir)
        assertNotEquals(0, run(testProgram(dir), "half\n", "hev", source.toString(), hash, "UP", "DOWN", "G", "S").code)
        assertTrue(Files.isDirectory(dir))
    }

    @Test
    fun aFileThatIsNotTheOneTheBuildCarriesIsNeverRun() {
        linux()
        val work = scratch()
        val dir = work.resolve("root")
        val (source, hash) = fakeHev(work)
        // the person's account swapped the file after the hash was taken from the bundled resource
        Files.writeString(source, "#!/bin/sh\necho owned\n")
        val ran = run(testProgram(dir), config("config"), "hev", source.toString(), hash, "UP", "DOWN", "G", "S")
        assertNotEquals(0, ran.code)
        assertTrue(LinuxRoot.REFUSED in ran.out && "owned" !in ran.out, ran.out)
        assertFalse(Files.exists(dir.resolve("hev")), "a refused copy is not left to be run")
        assertFalse(Files.exists(dir.resolve("linux-tun.yml")))
    }

    @Test
    fun theCleanupRunsItsScriptFromRootsDirectoryAndTakesTheDirectoryAwayOnlyWhenAsked() {
        linux()
        val work = scratch()
        val dir = work.resolve("root")
        val program = testProgram(dir)
        val kept = run(program, "", "cleanup", "KEEP", "#!/bin/sh\necho ended \$0 with \$#")
        assertEquals(0, kept.code, kept.out)
        assertEquals(listOf("ended $dir/linux-tun-down.sh with 0"), said(kept.out))
        assertTrue(Files.isDirectory(dir))
        val removed = run(program, "", "cleanup", "REMOVE", "#!/bin/sh\nexit 3")
        assertEquals(3, removed.code, "the script's own answer is the cleanup's")
        assertFalse(Files.exists(dir))
    }

    // ---- a directory that runs nothing, and one that is a mount ----------------------

    /**
     * How this machine gives a test mounts of its own, seen by nobody else:
     * as root, through a user namespace, or through a `sudo` that asks
     * nothing. A network namespace goes with it, for the down script's `ip`.
     * Null where there is none of the three.
     */
    private fun ownMounts(at: Path): List<String>? = listOf(
        listOf("unshare", "--mount", "--net", "--propagation", "private"),
        listOf("unshare", "--user", "--map-root-user", "--mount", "--net"),
        listOf("sudo", "-n", "unshare", "--mount", "--net", "--propagation", "private")
    ).firstOrNull { prefix ->
        runCatching {
            val probe = ProcessBuilder(prefix + listOf("/bin/sh", "-c", "mount -t tmpfs none \"\$1\"", "probe", "$at"))
                .redirectErrorStream(true).start()
            probe.inputStream.readBytes()
            probe.waitFor(30, TimeUnit.SECONDS) && probe.exitValue() == 0
        }.getOrDefault(false)
    }

    /**
     * [scenario] as root over mounts of its own. `$1` is a tmpfs that runs
     * nothing, as `/run` is on many systems; the rest are [args], from `$2`.
     * `mounts` says how many mounts are on a path or below it.
     */
    private fun onNoExec(base: Path, scenario: String, vararg args: String): Ran {
        linux()
        val prefix = ownMounts(base)
        assumeTrue("no root, user namespace or passwordless sudo to mount with", prefix != null)
        val script = "mount -t tmpfs -o noexec,mode=755 none \"\$1\" || exit 96\n" +
            "mounts() { grep -c \" \$1[ /]\" /proc/self/mounts || true; }\n" + scenario
        val process = ProcessBuilder(prefix!! + listOf("/bin/sh", "-c", script, "scenario", "$base") + args)
            .redirectErrorStream(true)
            .start()
        process.outputStream.close()
        val out = process.inputStream.bufferedReader().readText()
        assertTrue(process.waitFor(60, TimeUnit.SECONDS))
        return Ran(process.exitValue(), out)
    }

    @Test
    fun whereItsDirectoryRunsNothingHevRunsFromATmpfsOfTheProgramsOwnWhichGoesAfterwards() {
        val work = scratch()
        val base = Files.createDirectory(work.resolve("run"))
        val dir = base.resolve("root")
        val hev = work.resolve("hev")
        Files.writeString(
            hev,
            "#!/bin/sh\necho hev ran\necho \"mode \$(stat -c %a $dir)\"\ngrep \" $dir \" /proc/self/mounts\n"
        )
        val ran = onNoExec(
            base,
            "printf 'c\\n${LinuxRoot.CONFIG_END}\\n' | /bin/sh -c \"\$2\" ghostlane-root hev \"\$3\" \"\$4\" U D true true\n" +
                "echo \"exit \$?\"\necho \"left \$(ls -A \"\$1\") \$(mounts \"\$1/root\")\"",
            testProgram(dir), hev.toString(), sha256(hev)
        )
        assertTrue("hev ran" in ran.out && "exit 0" in ran.out, ran.out)
        assertTrue("mode 700" in ran.out, ran.out)
        val mounted = ran.out.lines().single { " $dir tmpfs " in it }.split(' ')[3].split(',')
        assertTrue("nosuid" in mounted && "nodev" in mounted && "noexec" !in mounted, ran.out)
        assertTrue("left  0" in ran.out, ran.out)
    }

    // A run that was killed leaves its mount: the next one uses it, and a removal takes it.
    @Test
    fun aMountThatWasLeftIsUsedAgainAndNotStackedAndTheCleanupTakesIt() {
        val work = scratch()
        val base = Files.createDirectory(work.resolve("run"))
        val dir = base.resolve("root")
        val ran = onNoExec(
            base,
            "clean() { /bin/sh -c \"\$2\" ghostlane-root cleanup \"\$1\" \"\$3\" || echo \"failed \$?\"; }\n" +
                "p=\$2\n" +
                "run() { clean \"\$1\" \"\$p\" '#!/bin/sh\necho script ran'; echo \"\$1 \$(mounts $dir)\"; }\n" +
                "run KEEP\necho x=1 > $dir/linux-rp-filter.state\nrun KEEP\n" +
                "echo \"state \$(cat $dir/linux-rp-filter.state)\"\nrun REMOVE\n" +
                "echo \"left \$(ls -A \"\$1\")\"",
            testProgram(dir)
        )
        assertEquals(
            listOf("script ran", "KEEP 1", "script ran", "KEEP 1", "state x=1", "script ran", "REMOVE 0", "left "),
            said(ran.out), ran.out
        )
    }

    // hev runs its pre-down from inside the directory, which is busy for as long as it does.
    @Test
    fun hevsPreDownTakesAMountedDirectoryAwayFromInsideIt() {
        val work = scratch()
        val base = Files.createDirectory(work.resolve("run"))
        val dir = base.resolve("root")
        val down = LinuxTunController.downScriptContent("$dir/state", endsRunDir = "$dir")
        val stubs = Files.createDirectory(work.resolve("stubs"))
        for (name in listOf("ip", "resolvectl")) {
            Files.writeString(stubs.resolve(name), "#!/bin/sh\n")
            Files.setPosixFilePermissions(stubs.resolve(name), PosixFilePermissions.fromString("rwxr-xr-x"))
        }
        val ran = onNoExec(
            base,
            "mkdir \"\$1/root\"\nmount -t tmpfs -o mode=700 none \"\$1/root\"\n" +
                "printf '%s\\n' \"\$2\" > \"\$1/root/down.sh\"\nchmod 700 \"\$1/root/down.sh\"\n" +
                "PATH=\$3:\$PATH \"\$1/root/down.sh\" tun 5\necho \"exit \$?\"\n" +
                "echo \"left \$(ls -A \"\$1\") \$(mounts \"\$1/root\")\"",
            down, stubs.toString()
        )
        assertEquals(listOf("exit 0", "left  0"), said(ran.out), ran.out)
    }

    @Test
    fun aDirectoryThatRunsNothingAndTakesNoMountIsRefusedByName() {
        val work = scratch()
        val base = Files.createDirectory(work.resolve("run"))
        val dir = base.resolve("root")
        val stubs = Files.createDirectory(work.resolve("stubs"))
        Files.writeString(stubs.resolve("mount"), "#!/bin/sh\nexit 32\n")
        Files.setPosixFilePermissions(stubs.resolve("mount"), PosixFilePermissions.fromString("rwxr-xr-x"))
        val program = testProgram(dir).replace("PATH=/usr/local/sbin", "PATH=$stubs:/usr/local/sbin")
        val ran = onNoExec(
            base,
            "/bin/sh -c \"\$2\" ghostlane-root cleanup KEEP true\necho \"exit \$?\"\necho \"left \$(ls -A \"\$1\")\"",
            program
        )
        assertEquals(
            listOf("${LinuxRoot.REFUSED}: no program can be run from $dir", "exit 1", "left "),
            said(ran.out), ran.out
        )
    }

    // ---- the interface for the engine -------------------------------------------------

    /** `ip` that writes down what it is asked and keeps whether the interface is there; [fail] names a word it fails on. */
    private fun stubIp(work: Path, fail: String = "no-such-word"): Path {
        val stubs = Files.createDirectory(work.resolve("stubs"))
        Files.writeString(
            stubs.resolve("ip"),
            "#!/bin/sh\necho \"ip \$*\" >> $work/asked\ncase \"\$*\" in\n" +
                "  'link show dev ghostlane-app0') [ -e $work/there ] ;;\n" +
                "  *$fail*) exit 1 ;;\n" +
                "  'tuntap add '*) : > $work/there ;;\n" +
                "  'link del '*) rm -f $work/there ;;\n" +
                "esac\n"
        )
        Files.setPosixFilePermissions(stubs.resolve("ip"), PosixFilePermissions.fromString("rwxr-xr-x"))
        return stubs
    }

    private fun tunProgram(dir: Path, stubs: Path): String =
        testProgram(dir).replace("PATH=/usr/local/sbin", "PATH=$stubs:/usr/local/sbin")

    private fun tunMode(work: Path, program: String, uid: String = "1000"): Process {
        val script = { word: String -> "echo ran $word; echo script $word >> $work/asked" }
        return ProcessBuilder(
            "/bin/sh", "-c", program, "ghostlane-root", "tun", uid,
            script("clear"), script("up"), script("gone"), script("stop")
        ).redirectErrorStream(true).start()
    }

    private fun tell(process: Process, text: String) {
        process.outputStream.write(text.toByteArray())
        process.outputStream.flush()
    }

    private fun untilReady(process: Process): java.io.BufferedReader {
        val reader = process.inputStream.bufferedReader()
        while (true) if (reader.readLine().also { assertTrue(it != null, "never ready") } == LinuxRoot.READY) return reader
    }

    private fun asked(work: Path): List<String> = Files.readAllLines(work.resolve("asked"))

    private val made = listOf(
        "ip link show dev ghostlane-app0",
        "ip tuntap add dev ghostlane-app0 mode tun user 1000",
        "ip addr add 10.0.88.88/32 dev ghostlane-app0",
        "ip link set dev ghostlane-app0 mtu 1500 up",
        "script up",
    )

    @Test
    fun theInterfaceIsMadeForTheUserAndDeletedOnlyAfterTheStopScript() {
        linux()
        val work = scratch()
        val dir = work.resolve("root")
        val process = tunMode(work, tunProgram(dir, stubIp(work)))
        tell(process, "${LinuxRoot.CONFIG_END}\n")
        val reader = untilReady(process)
        assertEquals(made, asked(work), "the interface stands and the up script has run before ready")
        tell(process, "${LinuxRoot.STOP_WORD}\n")
        assertEquals(listOf("ran stop"), said(reader.readText()))
        assertTrue(process.waitFor(30, TimeUnit.SECONDS))
        assertEquals(made + listOf("script stop", "ip link del dev ghostlane-app0"), asked(work))
        assertFalse(Files.exists(dir))
    }

    @Test
    fun anInputThatClosesEndsTheTunnelByTheScriptThatRespectsTheBlock() {
        linux()
        val work = scratch()
        val process = tunMode(work, tunProgram(work.resolve("root"), stubIp(work)))
        tell(process, "${LinuxRoot.CONFIG_END}\n")
        val reader = untilReady(process)
        process.outputStream.close()
        assertEquals(listOf("ran gone"), said(reader.readText()))
        assertTrue(process.waitFor(30, TimeUnit.SECONDS))
        assertEquals(made + listOf("script gone", "ip link del dev ghostlane-app0"), asked(work))
    }

    @Test
    fun anInterfaceLeftFromBeforeIsClearedAndTakenAwayFirst() {
        linux()
        val work = scratch()
        val stubs = stubIp(work)
        Files.createFile(work.resolve("there"))
        val process = tunMode(work, tunProgram(work.resolve("root"), stubs))
        tell(process, "${LinuxRoot.CONFIG_END}\n")
        untilReady(process)
        process.outputStream.close()
        process.inputStream.readBytes()
        assertEquals(
            listOf("ip link show dev ghostlane-app0", "script clear", "ip link del dev ghostlane-app0") + made.drop(1),
            asked(work).take(made.size + 2)
        )
    }

    @Test
    fun anInterfaceThatCannotBeMadeOrSetUpEndsTheProgramWithNothingLeft() {
        linux()
        for (failing in listOf("tuntap", "mtu")) {
            val work = scratch()
            val dir = work.resolve("root")
            val process = tunMode(work, tunProgram(dir, stubIp(work, fail = failing)))
            tell(process, "${LinuxRoot.CONFIG_END}\n")
            val out = process.inputStream.bufferedReader().readText()
            assertTrue(process.waitFor(30, TimeUnit.SECONDS))
            assertNotEquals(0, process.exitValue(), failing)
            assertTrue(LinuxRoot.REFUSED in out && LinuxRoot.READY !in out, out)
            assertFalse("script up" in asked(work), "no route is laid to an interface that is not there")
            assertFalse(Files.exists(work.resolve("there")))
            assertFalse(Files.exists(dir))
        }
    }

    @Test
    fun aStartGivenUpOrAUserThatIsNoNumberMakesNothing() {
        linux()
        for ((uid, input) in listOf("1000" to "", "0; reboot" to "${LinuxRoot.CONFIG_END}\n", "" to "${LinuxRoot.CONFIG_END}\n")) {
            val work = scratch()
            val dir = work.resolve("root")
            val process = tunMode(work, tunProgram(dir, stubIp(work)), uid)
            process.outputStream.use { it.write(input.toByteArray()) }
            val out = process.inputStream.bufferedReader().readText()
            assertTrue(process.waitFor(30, TimeUnit.SECONDS))
            assertNotEquals(0, process.exitValue(), "$uid: $out")
            assertTrue(LinuxRoot.REFUSED in out, out)
            assertFalse(Files.exists(work.resolve("asked")), "nothing was asked of ip")
        }
    }

    @Test
    fun theProgramIsValidShell() {
        linux()
        val syntax = ProcessBuilder("/bin/sh", "-n", "-c", LinuxRoot.PROGRAM).redirectErrorStream(true).start()
        val said = syntax.inputStream.bufferedReader().readText()
        assertTrue(syntax.waitFor(30, TimeUnit.SECONDS))
        assertEquals(0, syntax.exitValue(), said)
    }
}
