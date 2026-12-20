package org.olcbox.app.vpn.desktop

import java.security.MessageDigest

/**
 * What the Linux tunnel runs as root, and where from.
 *
 * Nothing that root executes, sources or loads is a file the person's own
 * account can write. The app does not hand root a path under its own
 * directory: it hands one fixed shell program, passed inline on the command
 * line, the hash of each program it wants run (taken from the build's own
 * bundled resource, never from the copy the app extracted), and the text of
 * the scripts. As root the program makes a directory only root can write,
 * copies each program there, compares the copy's SHA-256 with the hash it was
 * given and refuses on a mismatch, writes the scripts there, and runs
 * everything from there. hev's own pre-down and post-up scripts are those.
 */
internal object LinuxRoot {
    /** The directory only root can write, under `/run`: a fixed name, as the tun's name is. */
    const val RUN_DIR = "/run/ghostlane-tun"

    const val UP_SCRIPT = "$RUN_DIR/linux-tun-up.sh"
    const val DOWN_SCRIPT = "$RUN_DIR/linux-tun-down.sh"

    /** The rp_filter values the up script saved, for the down script to put back. Root's file. */
    const val RP_FILTER_STATE = "$RUN_DIR/linux-rp-filter.state"

    const val SHELL = "/bin/sh"

    /** What a mode of [PROGRAM] says of a directory or a copy it refuses. */
    const val REFUSED = "ghostlane: refused"

    /**
     * The program root runs. Fixed text: nothing of it is made from a value,
     * the values are its arguments. `$1` is the mode:
     *
     *  - `hev SRC SHA UP DOWN`: the tunnel's program, with the two scripts' text
     *    and, on standard input, hev's config; runs hev in place of itself.
     *  - `cleanup KEEP|REMOVE DOWN`: runs a script's text once and, for REMOVE,
     *    takes the directory away.
     *  - `engine SRC SHA ARGS...`: the olcRTC engine, run from the directory.
     */
    val PROGRAM: String = """
        set -eu
        umask 077
        PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/run/current-system/sw/bin
        export PATH
        d=$RUN_DIR
        refuse() { echo "$REFUSED: ${'$'}1" >&2; exit 1; }
        [ ! -L "${'$'}d" ] || refuse "${'$'}d is a link"
        mkdir -p -- "${'$'}d"
        chown 0:0 -- "${'$'}d"
        chmod 700 -- "${'$'}d"
        [ -d "${'$'}d" ] && [ "${'$'}(stat -c %u -- "${'$'}d")" = 0 ] || refuse "${'$'}d is not root's"
        stage() {
          rm -f -- "${'$'}d/${'$'}1"
          cat -- "${'$'}2" > "${'$'}d/${'$'}1"
          chmod 700 -- "${'$'}d/${'$'}1"
          got=${'$'}(sha256sum -- "${'$'}d/${'$'}1" | cut -d ' ' -f 1)
          [ "${'$'}got" = "${'$'}3" ] || { rm -f -- "${'$'}d/${'$'}1"; refuse "${'$'}1 is not the one this build carries"; }
        }
        mode=${'$'}1
        shift
        case "${'$'}mode" in
          hev)
            stage hev "${'$'}1" "${'$'}2"
            printf '%s\n' "${'$'}3" > "${'$'}d/linux-tun-up.sh"
            printf '%s\n' "${'$'}4" > "${'$'}d/linux-tun-down.sh"
            chmod 700 -- "${'$'}d/linux-tun-up.sh" "${'$'}d/linux-tun-down.sh"
            cat > "${'$'}d/linux-tun.yml"
            exec "${'$'}d/hev" "${'$'}d/linux-tun.yml"
            ;;
          cleanup)
            printf '%s\n' "${'$'}2" > "${'$'}d/linux-tun-down.sh"
            chmod 700 -- "${'$'}d/linux-tun-down.sh"
            rc=0
            "${'$'}d/linux-tun-down.sh" || rc=${'$'}?
            if [ "${'$'}1" = REMOVE ]; then
              cd /
              rm -rf -- "${'$'}d"
            fi
            exit "${'$'}rc"
            ;;
          engine)
            stage engine "${'$'}1" "${'$'}2"
            shift 2
            exec "${'$'}d/engine" "${'$'}@"
            ;;
          *) refuse "no such mode" ;;
        esac
    """.trimIndent()

    /** Whether [cleanup] takes the directory away once its script has run. */
    enum class Then(val word: String) { Keep("KEEP"), Remove("REMOVE") }

    /** hev, run from [RUN_DIR] after [hevSource]'s copy matched [hevSha256]; hev's config goes on standard input. */
    fun hev(hevSource: String, hevSha256: String, upScript: String, downScript: String): List<String> =
        listOf(SHELL, "-c", PROGRAM, "ghostlane-root", "hev", hevSource, hevSha256, upScript, downScript)

    /** One run of [script] as root, then [then] for the directory. */
    fun cleanup(script: String, then: Then): List<String> =
        listOf(SHELL, "-c", PROGRAM, "ghostlane-root", "cleanup", then.word, script)

    /** [args] (without the program) run by the engine copied from [source], once it matched [sha256]. */
    fun engine(source: String, sha256: String, args: List<String>): List<String> =
        listOf(SHELL, "-c", PROGRAM, "ghostlane-root", "engine", source, sha256) + args

    /**
     * The SHA-256 of a resource this build bundles, or null when it carries
     * none. Read from the class path and never from a staged copy: that is
     * the one thing the person's account cannot have changed.
     */
    fun bundledSha256(resource: String): String? {
        val stream = LinuxRoot::class.java.classLoader.getResourceAsStream(resource) ?: return null
        val digest = MessageDigest.getInstance("SHA-256")
        stream.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
