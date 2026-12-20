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
        val command = LinuxRoot.hev("$perUser/bin/hev", "ab".repeat(32), "UP", "DOWN")
        assertEquals(listOf("/bin/sh", "-c", LinuxRoot.PROGRAM), command.take(3))
        // the program is the same text whatever the values are
        val other = LinuxRoot.hev("/elsewhere/hev", "cd".repeat(32), "U", "D")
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
        val execs = program.lines().map { it.trim() }.filter { it.startsWith("exec ") }
        assertTrue(execs.isNotEmpty())
        // everything it runs is a file in its own directory
        assertTrue(execs.all { it.startsWith("exec \"\$d/") }, "$execs")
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
    private fun testProgram(dir: Path): String {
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
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))
            .joinToString("") { "%02x".format(it) }
        return file to hash
    }

    @Test
    fun aCopyWithTheGivenHashIsRunFromRootsDirectoryWithItsScriptsAndConfig() {
        linux()
        val work = scratch()
        val dir = work.resolve("root")
        val (source, hash) = fakeHev(work)
        val ran = run(testProgram(dir), "config text\n", "hev", source.toString(), hash, "#!/bin/sh\necho up", "#!/bin/sh\necho down")
        assertEquals(0, ran.code, ran.out)
        assertEquals("hev ran with $dir/linux-tun.yml", ran.out.trim())
        assertEquals("config text\n", Files.readString(dir.resolve("linux-tun.yml")))
        assertEquals("#!/bin/sh\necho up\n", Files.readString(dir.resolve("linux-tun-up.sh")))
        assertEquals("#!/bin/sh\necho down\n", Files.readString(dir.resolve("linux-tun-down.sh")))
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir)))
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve("hev"))))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve("linux-tun.yml"))))
    }

    @Test
    fun aFileThatIsNotTheOneTheBuildCarriesIsNeverRun() {
        linux()
        val work = scratch()
        val dir = work.resolve("root")
        val (source, hash) = fakeHev(work)
        // the person's account swapped the file after the hash was taken from the bundled resource
        Files.writeString(source, "#!/bin/sh\necho owned\n")
        val ran = run(testProgram(dir), "config\n", "hev", source.toString(), hash, "UP", "DOWN")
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
        assertEquals("ended $dir/linux-tun-down.sh with 0", kept.out.trim())
        assertTrue(Files.isDirectory(dir))
        val removed = run(program, "", "cleanup", "REMOVE", "#!/bin/sh\nexit 3")
        assertEquals(3, removed.code, "the script's own answer is the cleanup's")
        assertFalse(Files.exists(dir))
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
